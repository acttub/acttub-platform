package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ChallengeModeration;
import com.acttub.actingapi.platform.schema.ChallengeRankingState;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code challenges} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface ChallengeJpaRepository extends Repository<ChallengeEntity, UUID>, PublicChallengeLines {

    /** 운영 개설을 줄 세우는 권고 잠금. 트랜잭션이 끝나면 풀린다. */
    @Query("select pg_advisory_xact_lock(hashtext('challenge_team_create'))")
    Object lockTeamCreation();

    /** 마감이 지났고 아직 집계 전이며 그 회원의 지우지 않은 참여작이 있는 챌린지. 잠그는 순서가 되므로 id 순이다. */
    @Query("""
            select distinct c.id from ChallengeEntity c join ChallengeEntryEntity e on e.challengeId = c.id
            where e.userId = :userId and e.status <> DELETED and c.rankingState is null and c.endsAt <= :now
            order by c.id
            """)
    List<UUID> dueWithEntryOf(UUID userId, Instant now);

    /** 마감과 순위 상태. */
    record Deadline(Instant endsAt, ChallengeRankingState rankingState) { }

    /** 챌린지 행을 잡는다. 방언 덕에 {@code for update} 로 나간다(§5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeJpaRepository$Deadline(c.endsAt, c.rankingState)
            from ChallengeEntity c where c.id = :id
            """)
    Optional<Deadline> lockDeadline(UUID id);

    /** 마감이 지났고 아직 집계 전이면 한 행. 잠그지 않는다. */
    @Query("select 1 from ChallengeEntity c where c.id = :id and c.rankingState is null and c.endsAt <= :now")
    Optional<Integer> dueForAggregation(UUID id, Instant now);

    /** 집계가 밀렸거나 확정을 기다리는 챌린지, 마감 순. */
    @Query("""
            select c.id from ChallengeEntity c
            where (c.rankingState is null and c.endsAt <= :now) or c.rankingState = PENDING
            order by c.endsAt
            """)
    List<UUID> waitingForSettlement(Instant now, Limit limit);

    /**
     * 순위 확정을 미루는가 — 챌린지가 review 이거나, 마감 당시 자격이 있었고 지금 신고로 숨겨져 처리되지 않은 신고가 남은
     * 참여작이 있다. 숨김 유지(kept_hidden)로 끝난 것은 미루지 않는다.
     */
    @Query("""
            select 1 from ChallengeEntity c
            where c.id = :id and (c.moderation = REVIEW or exists (
                select 1 from ChallengeEntryEntity e
                where e.challengeId = c.id and e.status = HIDDEN_BY_REPORT and e.finalEligible = true and exists (
                    select 1 from EntryReportEntity r
                    where r.targetType = ENTRY and r.targetId = e.id and r.status = RECEIVED)))
            """)
    Optional<Integer> confirmationBlocked(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntity c set c.rankingState = PENDING where c.id = :id")
    int markAggregated(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntity c set c.rankingState = FINAL, c.finalizedAt = :now where c.id = :id")
    int markFinal(UUID id, Instant now);

    // ---- 신고 ----

    record Reportable(UUID hostUserId, String line) { }

    /** 지금 보이는(지우지 않았고 visible 이며 시작한) 챌린지 행을 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeJpaRepository$Reportable(c.hostUserId, c.line)
            from ChallengeEntity c
            where c.id = :id and c.deletedAt is null and c.moderation = VISIBLE and c.startsAt <= :now
            """)
    Optional<Reportable> lockReportable(UUID id, Instant now);

    /** 챌린지 행을 쓰기로 잡기만 한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c.id from ChallengeEntity c where c.id = :id")
    Optional<UUID> lockRow(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntity c set c.moderation = REVIEW where c.id = :id")
    int sendToReview(UUID id);

    /** 운영이 신고를 풀었다 — 검토로 올라간 챌린지만 다시 보인다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntity c set c.moderation = VISIBLE where c.id = :id and c.moderation = REVIEW")
    int releaseFromReview(UUID id);

    // ---- 참여작 올리기·고치기 ----

    /** 참여작을 받을 수 있는지 정하는 값. */
    record Window(ChallengeModeration moderation, Instant deletedAt, Instant startsAt, Instant endsAt) { }

    /** 챌린지 행을 잡고 참여 조건을 읽는다 — 올리기가 정산·운영자 조치·지우기와 여기서 줄을 선다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeJpaRepository$Window(c.moderation, c.deletedAt, c.startsAt, c.endsAt)
            from ChallengeEntity c where c.id = :id
            """)
    Optional<Window> lockWindow(UUID id);

    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeJpaRepository$Window(c.moderation, c.deletedAt, c.startsAt, c.endsAt)
            from ChallengeEntity c where c.id = :id
            """)
    Optional<Window> findWindow(UUID id);

    // ---- 참여작 목록 ----

    record Listed(UUID id, ChallengeRankingState rankingState) { }

    /** 지금 보이는(지우지 않았고 visible 이며 시작한) 챌린지의 순위 상태. */
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeJpaRepository$Listed(c.id, c.rankingState)
            from ChallengeEntity c
            where c.id = :id and c.deletedAt is null and c.moderation = VISIBLE and c.startsAt <= :now
            """)
    Optional<Listed> findListed(UUID id, Instant now);

    ChallengeEntity save(ChallengeEntity entity);
    void flush();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ChallengeEntity c where c.id = :id")
    ChallengeEntity lock(UUID id);

    @Query("select c from ChallengeEntity c where c.hostUserId = :owner and c.requestId = :request")
    List<ChallengeEntity> memberRequest(UUID owner, UUID request);

    @Query("select c from ChallengeEntity c where c.origin = TEAM and c.requestId = :request")
    List<ChallengeEntity> teamRequest(UUID request);

    @Query("""
            select count(c) from ChallengeEntity c
            where c.hostUserId = :owner and c.line = :line and c.deletedAt is null and c.endsAt > :now
            """)
    long duplicates(UUID owner, String line, Instant now);

    @Query("select count(c) from ChallengeEntity c where c.hostUserId = :owner and c.startsAt >= :since")
    long startedSince(UUID owner, Instant since);

    @Query("select count(c) from ChallengeEntity c where c.featuredOn = :day")
    long featuredOn(LocalDate day);

    @Query("select count(e) from ChallengeEntryEntity e where e.challengeId = :id")
    long entryCount(UUID id);

    /** 현재 공개 집계와 보는 사람에게 보이는 참여자는 저장하지 않고 다시 센다. */
    String CARD = """
            SELECT c.*,hp.name AS host_name,stats.entry_count,stats.like_sum
            FROM challenges c
            LEFT JOIN users hu ON hu.id=c.host_user_id
            LEFT JOIN user_profiles hp ON hp.user_id=hu.id AND hu.status='active'
            LEFT JOIN LATERAL (
              SELECT count(*) AS entry_count,
                     coalesce(sum((SELECT count(*) FROM entry_likes l WHERE l.entry_id=e.id)),0) AS like_sum
            """ + ChallengeVisibility.ENTRY_FROM + " WHERE e.challenge_id=c.id AND " + ChallengeVisibility.PUBLIC_ENTRY + """
            ) stats ON true
            """;
    String VISIBLE = "c.deleted_at IS NULL AND c.moderation='visible' AND c.starts_at<=:now ";

    @NativeQuery(CARD + " WHERE c.id=:id")
    List<Tuple> card(UUID id);

    @NativeQuery(CARD + " WHERE c.id=:id AND c.deleted_at IS NULL AND c.moderation='visible'")
    List<Tuple> visibleCard(UUID id);

    @NativeQuery(CARD + " WHERE " + VISIBLE
            + "AND c.ends_at>:now AND (c.featured_on IS NULL OR c.featured_on<=:today) "
            + "ORDER BY c.featured_on DESC NULLS LAST,stats.entry_count DESC,c.starts_at DESC,c.id DESC LIMIT 1")
    List<Tuple> featured(OffsetDateTime now, LocalDate today);

    @NativeQuery("""
                SELECT challenge_id,user_id,actor_name,actor_photo_key,actor_count FROM (
                  SELECT e.challenge_id,e.user_id,coalesce(ep.name,'배우') AS actor_name,
                         CASE WHEN bool_or(e.face_mosaic) THEN NULL ELSE ep.photo_key END AS actor_photo_key,
                         count(*) OVER(PARTITION BY e.challenge_id) AS actor_count,
                         row_number() OVER(PARTITION BY e.challenge_id ORDER BY max(e.published_at) DESC,e.user_id) AS position
            """ + ChallengeVisibility.ENTRY_FROM + " WHERE e.challenge_id IN (:ids) AND "
            + ChallengeVisibility.PUBLIC_ENTRY + " AND " + ChallengeVisibility.UNBLOCKED + """
                  GROUP BY e.challenge_id,e.user_id,ep.name,ep.photo_key
                ) people WHERE position<=3 ORDER BY challenge_id,position
                """)
    List<Tuple> participants(List<UUID> ids, UUID viewer);

    @Query("""
            select new com.acttub.actingapi.community.challenge.PublicChallengeLines$Line(c.id, c.line, c.work, c.character)
            from ChallengeEntity c where c.id in :ids and c.moderation = VISIBLE and c.deletedAt is null
            """)
    List<Line> visibleLines(Collection<UUID> ids);

    @Override
    default Map<UUID, Line> publicLines(Collection<UUID> challengeIds) {
        if (challengeIds.isEmpty()) return Map.of();
        Map<UUID, Line> lines = new HashMap<>();
        for (Line line : visibleLines(challengeIds)) lines.put(line.id(), line);
        return lines;
    }

    // 탈퇴. 계정의 트랜잭션에서 아래 순서대로 처리한다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntity c set c.hostUserId = null where c.hostUserId = :userId")
    void clearHost(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserBlockEntity b where b.blockerId = :userId or b.blockedId = :userId")
    void deleteBlocks(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from EntrySaveEntity s where s.userId = :userId")
    void deleteSaves(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from NotificationEntity n where n.userId = :userId")
    void deleteNotifications(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.visibility = PRIVATE, e.updatedAt = :now
            where e.userId = :userId and e.status <> DELETED
            """)
    void hideEntries(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update EntryAiReportEntity r set r.result = null, r.purgedAt = coalesce(r.purgedAt, :now)
            where r.userId = :userId
            """)
    void purgeReports(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE challenge_entries e
            SET final_like_count=(SELECT count(*) FROM entry_likes l WHERE l.entry_id=e.id),
                final_eligible=(e.visibility='public' AND e.status IN ('visible','hidden_by_report')
                    AND (NOT e.face_mosaic OR e.mosaic_status='ready')
                    AND EXISTS(SELECT 1 FROM users u WHERE u.id=e.user_id AND u.status='active')
                    AND EXISTS(SELECT 1 FROM videos v WHERE v.id=e.video_id AND v.purged_at IS NULL)),
                updated_at=:now
            WHERE e.challenge_id=:id AND e.status<>'deleted'
            """, nativeQuery = true)
    void aggregate(UUID id, OffsetDateTime now);

    @NativeQuery("""
            SELECT DISTINCT e.user_id FROM challenge_entries e JOIN users u ON u.id=e.user_id
            WHERE e.challenge_id=:id AND e.status<>'deleted' AND u.status='active'
            """)
    List<UUID> activeParticipants(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE challenge_entries e SET final_rank=ranked.position,updated_at=:now
            FROM (SELECT id,rank() OVER (ORDER BY final_like_count DESC) AS position
                  FROM challenge_entries WHERE challenge_id=:id AND final_eligible AND status='visible') ranked
            WHERE e.id=ranked.id
            """, nativeQuery = true)
    void rankEntries(UUID id, OffsetDateTime now);
}
