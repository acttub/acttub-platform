package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.integration.storage.StoredVideos;
import com.acttub.actingapi.platform.schema.ChallengeEntryStatus;
import com.acttub.actingapi.platform.schema.ChallengeEntryVisibility;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.Repository;

/**
 * {@code challenge_entries} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 엔티티가 아니라 값으로 읽는다 — 같은 트랜잭션에
 * 이 표를 고치는 네이티브 SQL 이 남아 있어, 영속성 컨텍스트에 둔 엔티티는 낡은 값을 돌려준다(§5-4).
 */
interface ChallengeEntryJpaRepository extends Repository<ChallengeEntryEntity, UUID>, StoredVideos {

    record Parent(UUID userId, UUID challengeId) { }

    record Content(int contentVersion, String caption) { }

    /** 지우지 않은 참여작의 작성자와 챌린지. */
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Parent(e.userId, e.challengeId)
            from ChallengeEntryEntity e where e.id = :id and e.status <> DELETED
            """)
    Optional<Parent> findLive(UUID id);

    /** 참여작 행을 쓰기로 잡는다. 방언 덕에 {@code for update} 로 나간다(§5-2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Content(e.contentVersion, e.caption)
            from ChallengeEntryEntity e where e.id = :id
            """)
    Optional<Content> lockForWrite(UUID id);

    /** 참여작 행을 읽기로 잡는다({@code for share}). 읽기끼리는 함께 쥐고, 고치려는 쪽은 기다린다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Content(e.contentVersion, e.caption)
            from ChallengeEntryEntity e where e.id = :id
            """)
    Optional<Content> lockForRead(UUID id);

    /** 참여작 행을 쓰기로 잡기만 한다. 상태는 보지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e.id from ChallengeEntryEntity e where e.id = :id")
    Optional<UUID> lockRow(UUID id);

    /** 그 회원의 지우지 않은 참여작이면 그 id. */
    @Query("select e.id from ChallengeEntryEntity e where e.id = :id and e.userId = :userId and e.status <> DELETED")
    Optional<UUID> findLiveOwnedBy(UUID id, UUID userId);

    @Query("select e.challengeId from ChallengeEntryEntity e where e.id = :id")
    Optional<UUID> findChallengeId(UUID id);

    /** 그 회원의 지우지 않은 참여작 수(비공개 포함). */
    @Query("select count(*) from ChallengeEntryEntity e where e.userId = :userId and e.status <> DELETED")
    long countLiveOwnedBy(UUID userId);

    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Content(e.contentVersion, e.caption)
            from ChallengeEntryEntity e where e.id = :id
            """)
    Optional<Content> findContent(UUID id);

    /** 신고·AI 판정이 보이던 참여작을 숨긴다. 이미 숨겨졌거나 지운 것은 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.status = HIDDEN_BY_REPORT, e.updatedAt = :now where e.id = :id and e.status = VISIBLE")
    int hideByReport(UUID id, Instant now);

    // ---- 공개 참여작 AI 검사 ----

    record ModerationState(String moderationStatus, int moderationAttempts, int contentVersion, String caption,
            ChallengeEntryStatus status) { }

    /**
     * 검사 시도 수가 상한에 닿은 채 차례에 남은 참여작을 만든 순으로 잡는다. 다른 트랜잭션이 잡은 행은 기다리지 않고
     * 건너뛴다({@code for update … skip locked} — {@code lock.timeout=-2}).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            select e.id from ChallengeEntryEntity e
            where e.moderationStatus = 'pending' and e.moderationAttempts >= :maxAttempts and e.status <> DELETED
            order by e.createdAt, e.id
            """)
    List<UUID> lockExhaustedModeration(int maxAttempts, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$ModerationState(
                e.moderationStatus, e.moderationAttempts, e.contentVersion, e.caption, e.status)
            from ChallengeEntryEntity e where e.id = :id
            """)
    Optional<ModerationState> lockModeration(UUID id);

    /** 판정을 붙인다. 얼굴 여부는 {@code face} 가 null 이면 이미 아는 값을 그대로 둔다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.moderationStatus = :status, e.moderationModel = :model, e.moderatedAt = :now,
                e.faceVisible = coalesce(:face, e.faceVisible)
            where e.id = :id
            """)
    int judge(UUID id, String status, String model, Instant now, Boolean face);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.moderationStatus = 'failed', e.moderatedAt = :now where e.id = :id")
    int failModeration(UUID id, Instant now);

    /** 얼굴 여부를 모를 때만 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.faceVisible = :face where e.id = :id and e.faceVisible is null")
    int fillFace(UUID id, boolean face);

    // ---- 신고 ----

    /** AI 검사 상태. 검사 전이면 값이 없다. */
    @Query("select e.moderationStatus from ChallengeEntryEntity e where e.id = :id")
    Optional<String> findModerationStatus(UUID id);

    /**
     * 운영이 신고를 풀었다 — 신고 숨김을 풀고, 사람이 본 것이니 AI 판정(숨김·확인 필요·실패)을 통과로 바꾼다. 작성자의 비공개와
     * 지운 참여작은 그대로다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.status = case when e.status = HIDDEN_BY_REPORT then :visible else e.status end,
                e.moderationStatus = case when e.moderationStatus in ('flagged', 'review', 'failed') then 'passed'
                                          else e.moderationStatus end
            where e.id = :id and e.status <> DELETED
            """)
    int releaseFromReports(UUID id, ChallengeEntryStatus visible);

    // ---- 올리기 ----

    record Replay(UUID id, String requestFingerprint) { }

    /** 그 회원이 같은 요청 id 로 이미 만든 참여작(지운 것 포함). */
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Replay(e.id, e.requestFingerprint)
            from ChallengeEntryEntity e where e.userId = :userId and e.requestId = :requestId
            """)
    Optional<Replay> findReplay(UUID userId, UUID requestId);

    /** 그 챌린지에 그 영상으로 낸 지우지 않은 참여작 수. */
    @Query("""
            select count(*) from ChallengeEntryEntity e
            where e.challengeId = :challengeId and e.videoId = :videoId and e.status <> DELETED
            """)
    long countLiveWithVideo(UUID challengeId, UUID videoId);

    /** 그 회원이 그 시각부터 올린 참여작 수. 시도는 지운 것을 포함하고, 살아 있는 것은 아직 지우지 않은 것이다(하루 한도). */
    interface CreatedSince {
        long getAttempts();

        long getLive();
    }

    @Query("""
            select count(*) as attempts, count(*) filter (where e.deletedAt is null) as live
            from ChallengeEntryEntity e
            where e.userId = :userId and e.createdAt >= :since
            """)
    CreatedSince countCreatedSince(UUID userId, Instant since);

    /** 내용 버전·조회수·시도 수는 표의 기본값에 맡긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ChallengeEntryEntity (id, challengeId, userId, videoId, caption, visibility, publishedAt, status, requestId,
                                              requestFingerprint, createdAt, updatedAt, faceMosaic, mosaicStatus, mosaicNextAt,
                                              moderationStatus, moderationNextAt)
            values (:id, :challengeId, :userId, :videoId, :caption, :visibility, :publishedAt, :status, :requestId,
                    :requestFingerprint, :now, :now, :faceMosaic, :mosaicStatus, :mosaicNextAt, :moderationStatus,
                    :moderationNextAt)
            """)
    int insert(UUID id, UUID challengeId, UUID userId, UUID videoId, String caption, ChallengeEntryVisibility visibility,
            Instant publishedAt, ChallengeEntryStatus status, UUID requestId, String requestFingerprint, Instant now,
            boolean faceMosaic, String mosaicStatus, Instant mosaicNextAt, String moderationStatus, Instant moderationNextAt);

    // ---- 고치기·지우기 ----

    record Own(UUID challengeId, UUID videoId, String caption, ChallengeEntryVisibility visibility, ChallengeEntryStatus status,
            Instant publishedAt) { }

    record Found(UUID challengeId, ChallengeEntryStatus status) { }

    /** 그 회원의 지우지 않은 참여작이면 그 챌린지. */
    @Query("select e.challengeId from ChallengeEntryEntity e where e.id = :id and e.userId = :userId and e.status <> DELETED")
    Optional<UUID> findLiveChallengeOf(UUID id, UUID userId);

    /** 그 회원의 지우지 않은 참여작 행을 쓰기로 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Own(e.challengeId, e.videoId, e.caption, e.visibility, e.status,
                e.publishedAt)
            from ChallengeEntryEntity e where e.id = :id and e.userId = :userId and e.status <> DELETED
            """)
    Optional<Own> lockOwned(UUID id, UUID userId);

    /** 그 회원의 참여작(지운 것 포함). */
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$Found(e.challengeId, e.status)
            from ChallengeEntryEntity e where e.id = :id and e.userId = :userId
            """)
    Optional<Found> findOwned(UUID id, UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.caption = :caption, e.contentVersion = e.contentVersion + 1, e.updatedAt = :now where e.id = :id
            """)
    int changeCaption(UUID id, String caption, Instant now);

    /** 공개로 바꾼다. 공개 시각은 처음 공개할 때만 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.visibility = PUBLIC, e.publishedAt = coalesce(e.publishedAt, :now), e.updatedAt = :now where e.id = :id
            """)
    int publish(UUID id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.visibility = PRIVATE, e.updatedAt = :now where e.id = :id")
    int unpublish(UUID id, Instant now);

    /**
     * 공개 중인 참여작을 AI 검사 차례로 둔다 — 아직 검사한 적이 없거나 캡션이 바뀌었을 때만. 줄에 든 시각은 지금이고, 아직
     * 집히지 않은 채 줄에 있던 것은 처음 든 시각을 지킨다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.moderationStatus = 'pending', e.moderationAttempts = 0,
                e.moderationNextAt = case when e.moderationStatus = 'pending' and e.moderationAttempts = 0
                                          then coalesce(e.moderationNextAt, :now) else :now end
            where e.id = :id and e.visibility = PUBLIC and e.status = VISIBLE and (e.moderationStatus is null or :changed = true)
            """)
    int queueModeration(UUID id, boolean changed, Instant now);

    /** 비공개인 참여작의 검사 결과를 지운다 — 캡션이 바뀌었으니 다음에 공개할 때 다시 검사 차례로 간다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.moderationStatus = null, e.moderationAttempts = 0, e.moderationNextAt = null
            where e.id = :id and e.visibility = PRIVATE and e.status = VISIBLE
            """)
    int forgetModeration(UUID id);

    /** 지운 표시만 남기고 캡션과 영상 참조를 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.status = DELETED, e.caption = null, e.videoId = null, e.deletedAt = :now, e.updatedAt = :now where e.id = :id
            """)
    int markDeleted(UUID id, Instant now);

    // ---- 얼굴 모자이크 ----

    record MosaicState(String mosaicStatus, ChallengeEntryStatus status, UUID videoId) { }

    /** 켠다. 이미 만드는 중이거나 준비됐으면 0행이고, 실패했거나 얼굴을 못 찾은 것은 시도 수를 비워 지금 줄에 세운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.faceMosaic = true, e.mosaicStatus = 'pending', e.mosaicAttempts = 0, e.mosaicNextAt = :now, e.updatedAt = :now
            where e.id = :id and (e.faceMosaic = false or e.mosaicStatus in ('failed', 'no_face'))
            """)
    int requestMosaic(UUID id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.faceMosaic = false, e.mosaicStatus = null, e.updatedAt = :now
            where e.id = :id and e.faceMosaic = true
            """)
    int turnMosaicOff(UUID id, Instant now);

    /** 만든 모자이크본의 키. 없으면 값이 없다. */
    @Query("select e.mosaicKey from ChallengeEntryEntity e where e.id = :id and e.mosaicKey is not null")
    Optional<String> findMosaicKey(UUID id);

    /** 모자이크본 참조를 푼다. 켜 둔 채면 실패로 둔다(다른 사람에게 보이지 않는다). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e
            set e.mosaicKey = null, e.mosaicStatus = case when e.faceMosaic = true then 'failed' end, e.updatedAt = :now
            where e.id = :id
            """)
    int dropMosaic(UUID id, Instant now);

    /** 시도 수가 상한에 닿은 채 만드는 중으로 남은 것을 실패로 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.mosaicStatus = 'failed', e.updatedAt = :now
            where e.mosaicStatus = 'pending' and e.mosaicAttempts >= :maxAttempts
            """)
    int failExhaustedMosaics(int maxAttempts, Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$MosaicState(e.mosaicStatus, e.status, e.videoId)
            from ChallengeEntryEntity e where e.id = :id and e.userId = :userId
            """)
    Optional<MosaicState> lockMosaic(UUID id, UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.mosaicStatus = 'ready', e.mosaicKey = :key, e.updatedAt = :now where e.id = :id")
    int attachMosaic(UUID id, String key, Instant now);

    /** 공유 프레임 키를 목록 끝에 적는다. 이미 적은 키면 고치지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.shareFrameKeys = array_append(e.shareFrameKeys, :key)
            where e.id = :id and array_position(e.shareFrameKeys, :key) = 0
            """)
    int appendShareFrameKey(UUID id, String key);

    /** 집은 그 시도일 때만 실패로 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.mosaicStatus = 'failed', e.updatedAt = :now
            where e.id = :id and e.mosaicStatus = 'pending' and e.mosaicAttempts = :attempts
            """)
    int failMosaic(UUID id, int attempts, Instant now);

    /** 집은 그 시도일 때만 얼굴을 못 찾은 상태로 둔다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.mosaicStatus = 'no_face', e.updatedAt = :now
            where e.id = :id and e.mosaicStatus = 'pending' and e.mosaicAttempts = :attempts
            """)
    int missFace(UUID id, int attempts, Instant now);

    /**
     * 얼굴을 못 찾은 참여작을 AI 검사도 얼굴이 없다고 봤으면 모자이크를 끈다(원본 공개). 검사가 얼굴을 봤거나 아직 모르면 0행이다.
     * 두 판정은 순서 없이 오므로 어느 쪽이든 적은 뒤에 부른다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ChallengeEntryEntity e set e.faceMosaic = false, e.mosaicStatus = null, e.updatedAt = :now
            where e.id = :id and e.mosaicStatus = 'no_face' and e.faceVisible = false
            """)
    int openFaceless(UUID id, Instant now);

    // ---- 조회수 ----

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChallengeEntryEntity e set e.viewCount = e.viewCount + 1 where e.id = :id")
    int countView(UUID id);

    record MediaKeys(String mosaicKey, String[] shareFrameKeys) {}

    @Query("""
            select new com.acttub.actingapi.community.challenge.ChallengeEntryJpaRepository$MediaKeys(
                e.mosaicKey, e.shareFrameKeys)
            from ChallengeEntryEntity e where e.userId = :userId
            """)
    List<MediaKeys> mediaKeys(UUID userId);

    @Query("select e.shareFrameKeys from ChallengeEntryEntity e order by e.id")
    List<String[]> shareFrameKeys();

    /** 원본의 촬영 위치가 옮겨 온 공유 영상만 검사한다. 서버가 만든 미리보기 그림은 뺀다. */
    @Override
    default List<String> videoKeys() {
        return shareFrameKeys().stream().flatMap(Arrays::stream).filter(key -> key.endsWith(".mp4")).toList();
    }

    /** 시도 횟수와 다음 시각을 선점할 때 적는다. 처리 중 프로세스가 멈춰도 다음 차례까지 중복으로 집지 않는다. */
    @NativeQuery("""
            WITH next AS (
                SELECT e.id FROM challenge_entries e
                JOIN users u ON u.id=e.user_id
                JOIN videos v ON v.id=e.video_id
                WHERE e.moderation_status='pending' AND e.moderation_attempts<:max AND e.status<>'deleted'
                  AND (e.moderation_next_at IS NULL OR e.moderation_next_at<=:now)
                  AND u.status='active' AND v.purged_at IS NULL
                ORDER BY e.moderation_next_at NULLS FIRST,e.created_at,e.id
                LIMIT 1
                FOR UPDATE OF e SKIP LOCKED
            ), claimed AS (
                UPDATE challenge_entries SET moderation_attempts=moderation_attempts+1,
                       moderation_next_at=CASE WHEN moderation_attempts=0 THEN CAST(:soon AS timestamptz) ELSE CAST(:later AS timestamptz) END
                FROM next WHERE challenge_entries.id=next.id
                RETURNING challenge_entries.id,challenge_entries.challenge_id,challenge_entries.video_id,
                          challenge_entries.moderation_attempts,challenge_entries.content_version,challenge_entries.caption
            )
            SELECT c.id,c.moderation_attempts,c.content_version,c.caption,ch.line,
                   v.object_key,v.content_type,v.duration_ms
            FROM claimed c JOIN videos v ON v.id=c.video_id JOIN challenges ch ON ch.id=c.challenge_id
            """)
    List<Tuple> claimModeration(int max, OffsetDateTime now, OffsetDateTime soon, OffsetDateTime later);

    @NativeQuery("""
            WITH next AS (
                SELECT e.id
            """ + ChallengeVisibility.ENTRY_FROM + " WHERE " + ChallengeVisibility.PUBLIC_ENTRY + """
                AND e.face_visible IS NULL AND e.face_attempts<:max
                  AND e.moderation_status IS NOT NULL AND e.moderation_status<>'pending'
                ORDER BY e.created_at,e.id
                LIMIT :limit
                FOR UPDATE OF e SKIP LOCKED
            ), claimed AS (
                UPDATE challenge_entries SET face_attempts=face_attempts+1
                FROM next WHERE challenge_entries.id=next.id
                RETURNING challenge_entries.id,challenge_entries.video_id,challenge_entries.created_at
            )
            SELECT c.id,v.object_key,v.content_type,v.duration_ms
            FROM claimed c JOIN videos v ON v.id=c.video_id
            ORDER BY c.created_at,c.id
            """)
    List<Tuple> claimFaces(int max, int limit);

    String CARD = """
            e.id,e.challenge_id,e.user_id,coalesce(ep.name,'배우') AS author_name,ep.photo_key AS author_photo_key,e.caption,e.content_version,
                   (SELECT count(*) FROM entry_likes l WHERE l.entry_id=e.id) AS like_count,
                   (SELECT count(*) FROM entry_comments cm WHERE cm.entry_id=e.id AND cm.status='visible'
                      AND cm.deleted_at IS NULL AND
            """ + ChallengeVisibility.COMMENT_UNBLOCKED + """
                   ) AS comment_count,
                   e.view_count,e.final_like_count,e.final_rank,e.published_at,e.visibility,e.status,e.created_at,
                   v.object_key,v.poster_key,v.purged_at,e.face_mosaic,e.mosaic_status,e.mosaic_key,
                   EXISTS(SELECT 1 FROM entry_likes l WHERE l.entry_id=e.id AND l.user_id=:viewer) AS liked,
                   EXISTS(SELECT 1 FROM entry_saves s WHERE s.entry_id=e.id AND s.user_id=:viewer) AS saved,
                   c.line,c.work,c.character,c.ends_at,c.moderation,c.ranking_state
            FROM challenge_entries e
            JOIN challenges c ON c.id=e.challenge_id
            LEFT JOIN videos v ON v.id=e.video_id
            LEFT JOIN user_profiles ep ON ep.user_id=e.user_id
            """;
    /** P03 분류 — 확인 중(신고 숨김 또는 부모 review·hidden) → 비공개 → 공개. */
    String CATEGORY = """
            CASE WHEN e.status='hidden_by_report' OR c.moderation<>'visible' THEN 'under_review'
                 WHEN e.visibility='private' THEN 'private' ELSE 'public' END
            """;

    @NativeQuery("SELECT " + CARD + " WHERE e.id IN (:ids)")
    List<Tuple> cards(List<UUID> ids, UUID viewer);

    @NativeQuery("SELECT " + CATEGORY + " AS category," + CARD + " WHERE e.id IN (:ids) AND e.user_id=:viewer")
    List<Tuple> mine(List<UUID> ids, UUID viewer);

    @NativeQuery("""
            SELECT count(*) AS all_count,
                   count(*) FILTER (WHERE category='public') AS public_count,
                   count(*) FILTER (WHERE category='private') AS private_count,
                   count(*) FILTER (WHERE category='under_review') AS review_count
            FROM (SELECT
            """ + CATEGORY + """
                   AS category FROM challenge_entries e JOIN challenges c ON c.id=e.challenge_id
                  WHERE e.user_id=:owner AND e.status<>'deleted') mine
            """)
    Tuple categoryCounts(UUID owner);

    @NativeQuery("""
            SELECT e.id,e.user_id,e.face_mosaic,e.mosaic_status,e.mosaic_key,e.created_at,
                   array_to_string(e.share_frame_keys,',') AS frame_keys,v.object_key,v.purged_at,c.line,c.origin,
                   coalesce(ep.name,'배우') AS author_name,
                   (SELECT count(*) FROM challenges o
                    WHERE o.origin=c.origin AND (o.starts_at,o.id)<=(c.starts_at,c.id)) AS challenge_number
            FROM challenge_entries e
            JOIN challenges c ON c.id=e.challenge_id
            LEFT JOIN videos v ON v.id=e.video_id
            LEFT JOIN user_profiles ep ON ep.user_id=e.user_id
            WHERE e.id=:id AND e.user_id=:owner AND e.status<>'deleted'
            """)
    List<Tuple> shareFrameSource(UUID id, UUID owner);

    @NativeQuery("SELECT id,object_key,duration_ms,purged_at FROM videos WHERE id=:id AND user_id=:owner")
    List<Tuple> video(UUID id, UUID owner);

    @NativeQuery("SELECT purged_at FROM videos WHERE id=:id AND user_id=:owner FOR UPDATE")
    List<Tuple> lockOwnedVideo(UUID id, UUID owner);

    @NativeQuery("SELECT purged_at FROM videos WHERE id=:id FOR UPDATE")
    List<Tuple> lockVideo(UUID id);

    @NativeQuery("SELECT object_key,purged_at FROM videos WHERE id=:id FOR SHARE")
    List<Tuple> shareVideo(UUID id);

    @NativeQuery("""
            WITH old AS (
                SELECT id,share_frame_keys AS frame_keys FROM challenge_entries WHERE id=:id AND cardinality(share_frame_keys)>0
            ), cleared AS (
                UPDATE challenge_entries e SET share_frame_keys=CAST('{}' AS text[]) FROM old WHERE e.id=old.id
                RETURNING old.frame_keys
            )
            SELECT unnest(frame_keys) AS object_key FROM cleared
            """)
    List<String> clearShareFrames(UUID id);

    @NativeQuery("""
            SELECT e.status,e.face_mosaic,e.mosaic_status,e.mosaic_key,v.object_key,v.purged_at
            FROM challenge_entries e JOIN videos v ON v.id=e.video_id
            WHERE e.id=:id AND e.user_id=:user
            FOR UPDATE OF e FOR SHARE OF v
            """)
    List<Tuple> lockShareSource(UUID id, UUID user);

    @NativeQuery("""
            WITH next AS (
                SELECT e.id FROM challenge_entries e
                JOIN users u ON u.id=e.user_id
                JOIN videos v ON v.id=e.video_id
                WHERE e.mosaic_status='pending' AND e.mosaic_attempts<:max AND e.status<>'deleted'
                  AND (e.mosaic_next_at IS NULL OR e.mosaic_next_at<=:now)
                  AND u.status='active' AND v.purged_at IS NULL
                ORDER BY e.mosaic_next_at NULLS FIRST,e.created_at,e.id
                LIMIT 1
                FOR UPDATE OF e SKIP LOCKED
            ), claimed AS (
                UPDATE challenge_entries SET mosaic_attempts=mosaic_attempts+1,
                       mosaic_next_at=CASE WHEN mosaic_attempts=0 THEN CAST(:soon AS timestamptz) ELSE CAST(:later AS timestamptz) END
                FROM next WHERE challenge_entries.id=next.id
                RETURNING challenge_entries.id,challenge_entries.user_id,challenge_entries.video_id,
                          challenge_entries.mosaic_attempts
            )
            SELECT c.id,c.user_id,c.mosaic_attempts,v.object_key FROM claimed c JOIN videos v ON v.id=c.video_id
            """)
    List<Tuple> claimMosaic(int max, OffsetDateTime now, OffsetDateTime soon, OffsetDateTime later);

    String VISIBLE_TO_VIEWER = ChallengeVisibility.PUBLIC_ENTRY + " AND " + ChallengeVisibility.UNBLOCKED;
    String VISIBLE_IN_CHALLENGE = ChallengeVisibility.ENTRY_FROM + " WHERE e.challenge_id=:challenge AND "
            + VISIBLE_TO_VIEWER;

    @NativeQuery("SELECT e.user_id " + ChallengeVisibility.ENTRY_FROM
            + " WHERE e.id=:id AND (e.user_id=:viewer OR (" + VISIBLE_TO_VIEWER + "))")
    UUID visibleAuthor(UUID id, UUID viewer);

    @NativeQuery("SELECT e.id " + ChallengeVisibility.ENTRY_FROM + " WHERE e.id=:id AND " + VISIBLE_TO_VIEWER)
    Optional<UUID> visibleId(UUID id, UUID viewer);

    @NativeQuery("SELECT ec.work,ec.line,ec.character " + ChallengeVisibility.ENTRY_FROM
            + " WHERE e.id=:id AND " + ChallengeVisibility.PUBLIC_ENTRY)
    PublicEntry publicEntry(UUID id);

    @NativeQuery("SELECT e.id " + ChallengeVisibility.ENTRY_FROM + " WHERE e.id IN (:ids) AND " + VISIBLE_TO_VIEWER)
    List<UUID> visibleAmong(List<UUID> ids, UUID viewer);

    @NativeQuery("SELECT e.published_at " + VISIBLE_IN_CHALLENGE + " AND e.id=:from")
    List<Tuple> publishedAt(UUID challenge, UUID viewer, UUID from);

    @NativeQuery("SELECT e.id " + VISIBLE_IN_CHALLENGE + " ORDER BY e.published_at DESC,e.id DESC LIMIT 1")
    UUID newestVisible(UUID challenge, UUID viewer);

    @NativeQuery("SELECT e.id " + ChallengeVisibility.ENTRY_FROM
            + " WHERE e.id IN (:ids) AND e.user_id<>:viewer AND e.view_count<:maxViews AND "
            + ChallengeVisibility.UNBLOCKED
            + " AND NOT EXISTS (SELECT 1 FROM entry_view_events seen WHERE seen.entry_id=e.id AND seen.user_id=:viewer)"
            + " ORDER BY e.face_visible IS TRUE DESC,e.published_at DESC,e.id DESC LIMIT :slots")
    List<UUID> unseen(List<UUID> ids, UUID viewer, int maxViews, int slots);
}
