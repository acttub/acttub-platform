package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.notification.push.PushTarget;
import com.acttub.actingapi.platform.schema.NotificationKind;
import com.acttub.actingapi.platform.schema.NotificationPushStatus;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code notifications} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface NotificationJpaRepository extends Repository<NotificationEntity, UUID> {

    /** 그 수신자의 그 묶음에 앞선 사건이 있으면 한 행. {@code Limit.of(1)} 로 부른다. */
    @Query("select 1 from NotificationEntity n where n.userId = :userId and n.groupKey = :groupKey")
    List<Integer> anyInGroup(UUID userId, String groupKey, Limit limit);

    /** 같은 원인(수신자·event_key)이 이미 있으면 0행이다. 함께 적는 다른 트랜잭션이 있으면 그 커밋을 기다렸다가 판정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into NotificationEntity (id, userId, kind, actorUserId, challengeId, entryId, commentId, eventKey, groupKey,
                                            createdAt, expiresAt, pushAfter, pushStatus)
            values (:id, :userId, :kind, :actorUserId, :challengeId, :entryId, :commentId, :eventKey, :groupKey,
                    :createdAt, :expiresAt, :pushAfter, :pushStatus)
            on conflict (userId, eventKey) do nothing
            """)
    int insertUnlessRecorded(UUID id, UUID userId, NotificationKind kind, UUID actorUserId, UUID challengeId, UUID entryId,
            UUID commentId, String eventKey, String groupKey, Instant createdAt, Instant expiresAt, Instant pushAfter,
            NotificationPushStatus pushStatus);

    /** 게시판 댓글·답글 알림. 챌린지 칸은 비고 글·댓글을 가리킨다. 같은 원인이 이미 있으면 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into NotificationEntity (id, userId, kind, actorUserId, postId, communityCommentId, eventKey, groupKey,
                                            createdAt, expiresAt, pushAfter, pushStatus)
            values (:id, :userId, :kind, :actorUserId, :postId, :communityCommentId, :eventKey, :groupKey,
                    :createdAt, :expiresAt, :pushAfter, :pushStatus)
            on conflict (userId, eventKey) do nothing
            """)
    int insertCommunityUnlessRecorded(UUID id, UUID userId, NotificationKind kind, UUID actorUserId, UUID postId,
            UUID communityCommentId, String eventKey, String groupKey, Instant createdAt, Instant expiresAt, Instant pushAfter,
            NotificationPushStatus pushStatus);

    // ---- 알림함 ----

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update NotificationEntity n set n.readAt = :now
            where n.userId = :userId and n.groupKey in :groupKeys and n.readAt is null and n.createdAt <= :now
            """)
    int readGroups(UUID userId, Collection<String> groupKeys, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NotificationEntity n set n.readAt = :now where n.userId = :userId and n.readAt is null and n.createdAt <= :before")
    int readUpTo(UUID userId, Instant before, Instant now);

    /** (만든 시각, id) 순서로 그 사건까지. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update NotificationEntity n set n.readAt = :now
            where n.userId = :userId and n.readAt is null and (n.createdAt, n.id) <= (:before, :beforeId)
            """)
    int readUpToEvent(UUID userId, Instant before, UUID beforeId, Instant now);

    /**
     * 안 읽은 묶음 수. 사건이 지금도 유효한 것만 센다 — 좋아요가 남아 있고(event_key 의 "like:" 뒤가 좋아요 행 id 다), 댓글이
     * 지워지거나 숨겨지지 않았고, 행동자와 수신자 사이에 어느 쪽으로도 차단이 없다. 알림함·발송의 네이티브 조건(VALID)과 같다.
     */
    @Query("""
            select count(distinct n.groupKey) from NotificationEntity n
            where n.userId = :userId and n.expiresAt > :now and n.readAt is null
              and ((n.kind = ENTRY_LIKED and exists (select 1 from EntryLikeEntity l
                        where l.id = case when n.kind = ENTRY_LIKED then cast(substring(n.eventKey, 6) as java.util.UUID) end))
                or (n.kind = ENTRY_COMMENTED and exists (select 1 from EntryCommentEntity c
                        where c.id = n.commentId and c.deletedAt is null and c.status = VISIBLE))
                or n.kind = CHALLENGE_ENDED)
              and (n.actorUserId is null or not exists (select 1 from UserBlockEntity b
                        where (b.blockerId = n.userId and b.blockedId = n.actorUserId)
                           or (b.blockerId = n.actorUserId and b.blockedId = n.userId)))
            """)
    long countUnreadGroups(UUID userId, Instant now);

    // ---- 발송 ----

    record Due(UUID userId, String groupKey) { }

    /** 보낼 때가 된 사건이 있는 (수신자, 묶음). */
    @Query("""
            select distinct new com.acttub.actingapi.community.challenge.NotificationJpaRepository$Due(n.userId, n.groupKey)
            from NotificationEntity n where n.pushStatus = PENDING and n.pushAfter <= :now
            """)
    List<Due> dueGroups(Instant now, Limit limit);

    /** 발송 결과를 적는다. 보낸 것만 시도 시각이 있다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NotificationEntity n set n.pushStatus = :status, n.pushAttemptedAt = :attemptedAt where n.id in :ids")
    int markPush(Collection<UUID> ids, NotificationPushStatus status, Instant attemptedAt);

    /** 지운 참여작에 관한 알림을 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from NotificationEntity n where n.entryId = :entryId")
    int deleteOfEntry(UUID entryId);

    /** 보관 기간(90일)이 지난 알림을 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from NotificationEntity n where n.expiresAt <= :now")
    int deleteExpired(Instant now);

    @NativeQuery("""
            SELECT 1 AS blocked WHERE EXISTS(SELECT 1 FROM user_blocks b
                   WHERE (b.blocker_id=:recipient AND b.blocked_id=:actor) OR (b.blocker_id=:actor AND b.blocked_id=:recipient))
               OR EXISTS(SELECT 1 FROM community_blocks l WHERE l.blocker_id=:recipient AND l.blocked_id=:actor)
            """)
    Optional<Integer> blocked(UUID recipient, UUID actor);

    @NativeQuery("""
            SELECT 1 AS deliverable FROM user_profiles p
            WHERE p.user_id=:user AND p.notify_challenge AND EXISTS(SELECT 1 FROM push_tokens t WHERE t.user_id=p.user_id)
            """)
    Optional<Integer> deliverable(UUID user);

    /** 사건이 지금도 유효한가 — 알림함의 인원·수와 발송이 같은 조건을 쓴다. */
    String VALID = """
            ((n.kind='entry_liked' AND EXISTS(SELECT 1 FROM entry_likes l
                   WHERE l.id=CASE WHEN n.kind='entry_liked' THEN CAST(substring(n.event_key FROM 6) AS uuid) END))
             OR (n.kind='entry_commented' AND EXISTS(SELECT 1 FROM entry_comments c
                   WHERE c.id=n.comment_id AND c.deleted_at IS NULL AND c.status='visible'))
             OR n.kind='challenge_ended'
             OR (n.kind IN ('post_commented','comment_replied') AND EXISTS(SELECT 1 FROM community_comments cc
                   JOIN community_posts cp ON cp.id=cc.post_id
                   WHERE cc.id=n.community_comment_id AND cc.status='visible' AND cp.status='visible')))
            AND (n.actor_user_id IS NULL OR NOT EXISTS(SELECT 1 FROM user_blocks b
                   WHERE (b.blocker_id=n.user_id AND b.blocked_id=n.actor_user_id)
                      OR (b.blocker_id=n.actor_user_id AND b.blocked_id=n.user_id)))
            """;
    /**
     * 게시판 알림의 대상을 지금 열 수 있는가 — 댓글·글이 보이고, 글이 글쓴이와의 차단으로 가려지지 않았다. 사람 차단은 게시판의
     * 글 노출 조건과 같게 본다: 익명 글은 차단과 무관하게 열린다.
     */
    String COMMUNITY_TARGET = """
            EXISTS(SELECT 1 FROM community_comments tc JOIN community_posts tp ON tp.id=tc.post_id
                   WHERE tc.id=n.community_comment_id AND tc.status='visible' AND tp.status='visible'
                     AND NOT EXISTS(SELECT 1 FROM user_blocks tb
                            WHERE ((tb.blocker_id=n.user_id AND tb.blocked_id=tp.author_id)
                                OR (tb.blocker_id=tp.author_id AND tb.blocked_id=n.user_id))
                              AND NOT tp.anonymous))
            """;
    /** 대상을 지금 열 수 있는가. 반응 알림은 공개 조건의 참여작, 종료는 보이는 챌린지. */
    String AVAILABLE = """
            CASE n.kind
              WHEN 'challenge_ended' THEN EXISTS(SELECT 1 FROM challenges c
                   WHERE c.id=n.challenge_id AND c.moderation='visible' AND c.deleted_at IS NULL)
              WHEN 'post_commented' THEN
            """ + COMMUNITY_TARGET + " WHEN 'comment_replied' THEN " + COMMUNITY_TARGET
            + " ELSE EXISTS(SELECT 1 " + ChallengeVisibility.ENTRY_FROM
            + " WHERE e.id=n.entry_id AND " + ChallengeVisibility.PUBLIC_ENTRY + ") END";
    /** 받는 사람 본인의 참여작이 신고·AI 검사로 운영 확인 중이라 숨겨졌는가 — 알림을 눌렀을 때 이유를 말해 주려고 쓴다. */
    String OWN_HIDDEN = """
            EXISTS(SELECT 1 FROM challenge_entries e
                   WHERE e.id=n.entry_id AND e.user_id=n.user_id AND e.status='hidden_by_report')
            """;

    String INBOX = """
            WITH valid AS MATERIALIZED (
              SELECT n.* FROM notifications n
              WHERE n.user_id=:user AND n.expires_at>:now AND %s %s
            ), page AS MATERIALIZED (
              SELECT * FROM (
                SELECT n.group_key,max(n.kind) AS kind,max(n.created_at) AS latest_at,
                       count(DISTINCT n.actor_user_id) AS actor_count,count(*) AS event_count,
                       count(*) FILTER (WHERE n.read_at IS NULL) AS unread,
                       (array_agg(n.challenge_id ORDER BY n.created_at DESC,n.id DESC))[1] AS challenge_id,
                       (array_agg(n.entry_id ORDER BY n.created_at DESC,n.id DESC))[1] AS entry_id,
                       (array_agg(n.comment_id ORDER BY n.created_at DESC,n.id DESC))[1] AS comment_id,
                       (array_agg(n.post_id ORDER BY n.created_at DESC,n.id DESC))[1] AS post_id,
                       (array_agg(n.community_comment_id ORDER BY n.created_at DESC,n.id DESC))[1] AS community_comment_id,
                       (array_agg(n.actor_user_id ORDER BY n.created_at DESC,n.id DESC))[1] AS actor_id
                FROM valid n GROUP BY n.group_key
              ) g %s
              ORDER BY g.latest_at DESC,g.group_key DESC LIMIT :size
            ), judged AS (
              SELECT n.group_key,bool_or(%s) AS available,bool_or(%s) AS hidden
              FROM valid n WHERE n.group_key IN (SELECT p.group_key FROM page p) GROUP BY n.group_key
            )
            SELECT p.*,j.available,j.hidden,
                   CASE WHEN u.status='active' THEN coalesce(up.name,'배우') END AS actor_name,
                   CASE WHEN p.community_comment_id IS NULL THEN left(ec.body,40) ELSE left(cc.body,60) END AS excerpt
            FROM page p
            JOIN judged j ON j.group_key=p.group_key
            LEFT JOIN users u ON u.id=p.actor_id
            LEFT JOIN user_profiles up ON up.user_id=u.id
            LEFT JOIN entry_comments ec ON ec.id=p.comment_id AND ec.deleted_at IS NULL AND ec.status='visible'
            LEFT JOIN community_comments cc ON cc.id=p.community_comment_id AND cc.status='visible'
            ORDER BY p.latest_at DESC,p.group_key DESC
            """;

    @NativeQuery("""
            SELECT count(DISTINCT n.group_key) FROM notifications n
            WHERE n.user_id=:user AND n.expires_at>:now AND n.read_at IS NULL
              AND n.kind IN ('post_commented','comment_replied') AND
            """ + VALID)
    long unreadPosts(UUID user, OffsetDateTime now);

    @NativeQuery("""
            SELECT n.id,n.kind,n.challenge_id,n.entry_id,n.post_id,n.community_comment_id,n.actor_user_id,
            """ + "(" + VALID + ") AND (" + AVAILABLE + ")" + """
              AS deliverable FROM notifications n
            WHERE n.user_id=:user AND n.group_key=:group AND n.push_status='pending' AND n.push_after<=:now
            ORDER BY n.created_at,n.id
            FOR UPDATE OF n SKIP LOCKED
            """)
    List<Tuple> lockDue(UUID user, String group, OffsetDateTime now);

    @NativeQuery("""
            SELECT t.token,t.locale FROM push_tokens t JOIN users u ON u.id=t.user_id JOIN user_profiles p ON p.user_id=t.user_id
            WHERE t.user_id=:user AND u.status='active' AND p.notify_challenge
            ORDER BY t.token
            """)
    List<PushTarget> activeTokens(UUID user);

    @NativeQuery("""
            WITH team AS (
                SELECT id FROM users WHERE lower(COALESCE(email,'')) = ANY(string_to_array(:team, ','))
            ), seen AS (
                SELECT e.user_id AS owner,e.id AS entry,e.published_at,v.user_id AS viewer
                FROM entry_view_events v JOIN challenge_entries e ON e.id=v.entry_id
                WHERE v.created_at>:since AND v.created_at<=:now AND v.user_id<>e.user_id
                  AND e.visibility='public' AND e.status='visible'
                  AND v.user_id NOT IN (SELECT id FROM team) AND e.user_id NOT IN (SELECT id FROM team)
            ), top AS (
                SELECT DISTINCT ON (owner) owner,entry FROM (
                    SELECT owner,entry,max(published_at) AS published_at,count(DISTINCT viewer) AS viewers FROM seen GROUP BY owner,entry
                ) per_entry ORDER BY owner,viewers DESC,published_at DESC,entry
            )
            SELECT seen.owner,count(DISTINCT seen.viewer) AS viewers,top.entry AS entry
            FROM seen JOIN top ON top.owner=seen.owner
            GROUP BY seen.owner,top.entry ORDER BY seen.owner LIMIT :limit
            """)
    List<Tuple> viewed(OffsetDateTime since, OffsetDateTime now, String team, int limit);

    @NativeQuery("""
            SELECT u.status,coalesce(p.name,'배우') AS name FROM users u LEFT JOIN user_profiles p ON p.user_id=u.id WHERE u.id=:id
            """)
    List<Tuple> actor(UUID id);
}
