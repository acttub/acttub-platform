package com.acttub.actingapi.community.challenge.adapter.db;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.app.NotificationRepository;
import com.acttub.actingapi.community.challenge.domain.NotificationRules;
import com.acttub.actingapi.notification.push.app.PushTarget;
import com.acttub.actingapi.notification.push.app.PushTokenRepository;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.NotificationPushStage;
import com.acttub.actingapi.platform.schema.NotificationPushStatus;
import com.acttub.actingapi.platform.web.ApiValidationException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림함·발송 (challenge.notification). 사건이 지금도 유효한지(좋아요가 남았는지, 댓글이 지워지거나 숨겨지지 않았는지,
 * 행동자와 수신자 사이에 차단이 없는지)는 저장해 두지 않고 조회·발송 때마다 원본으로 본다.
 */
@Repository
class PostgresNotificationRepository implements NotificationRepository {
    private static final String WITHDRAWN = NotificationRules.WITHDRAWN_NAME;
    /** 사건이 지금도 유효한가 — 알림함의 인원·수와 발송이 같은 조건을 쓴다. */
    private static final String VALID = """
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
     * {@code CommunityVisibilitySpecification} 과 같게 본다: 익명 글은 차단과 무관하게 열린다.
     */
    private static final String COMMUNITY_TARGET = """
            EXISTS(SELECT 1 FROM community_comments tc JOIN community_posts tp ON tp.id=tc.post_id
                   WHERE tc.id=n.community_comment_id AND tc.status='visible' AND tp.status='visible'
                     AND NOT EXISTS(SELECT 1 FROM user_blocks tb
                            WHERE ((tb.blocker_id=n.user_id AND tb.blocked_id=tp.author_id)
                                OR (tb.blocker_id=tp.author_id AND tb.blocked_id=n.user_id))
                              AND NOT tp.anonymous))
            """;
    /** 대상을 지금 열 수 있는가. 반응 알림은 공개 조건의 참여작, 종료는 보이는 챌린지. */
    private static final String AVAILABLE = """
            CASE n.kind
              WHEN 'challenge_ended' THEN EXISTS(SELECT 1 FROM challenges c
                   WHERE c.id=n.challenge_id AND c.moderation='visible' AND c.deleted_at IS NULL)
              WHEN 'post_commented' THEN %s
              WHEN 'comment_replied' THEN %s
              ELSE EXISTS(SELECT 1 %s WHERE e.id=n.entry_id AND %s)
            END
            """.formatted(COMMUNITY_TARGET, COMMUNITY_TARGET, ChallengeVisibility.ENTRY_FROM, ChallengeVisibility.PUBLIC_ENTRY);
    /** 받는 사람 본인의 참여작이 신고·AI 검사로 운영 확인 중이라 숨겨졌는가 — 알림을 눌렀을 때 이유를 말해 주려고 쓴다. */
    private static final String OWN_HIDDEN = """
            EXISTS(SELECT 1 FROM challenge_entries e
                   WHERE e.id=n.entry_id AND e.user_id=n.user_id AND e.status='hidden_by_report')
            """;
    private final EntityManager em;
    private final NotificationJpaRepository notifications;
    private final NotificationPushJpaRepository pushes;
    private final PushTokenRepository pushTokens;

    /** 팀 계정 메일(소문자, 쉼표로 이음) — ops 와 같은 ADMIN_OPS_EXCLUDE_EMAILS. 조회 요약에서 팀을 뺀다(SOMA-958). */
    private final String teamEmails;

    PostgresNotificationRepository(EntityManager em, NotificationJpaRepository notifications, NotificationPushJpaRepository pushes,
                                   PushTokenRepository pushTokens,
                                   @Value("${ADMIN_OPS_EXCLUDE_EMAILS:}") String teamEmails) {
        this.em = em; this.notifications = notifications; this.pushes = pushes;
        this.pushTokens = pushTokens;
        this.teamEmails = java.util.Arrays.stream(teamEmails.split(",")).map(String::trim).map(String::toLowerCase)
                .filter(email -> !email.isEmpty()).collect(java.util.stream.Collectors.joining(","));
    }

    @Override @Transactional(readOnly = true)
    public Inbox inbox(UUID user, String cursor, Instant now, boolean community) {
        Instant at = null;
        String after = null;
        if (cursor != null && !cursor.isBlank()) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 4);
                if (parts.length != 4 || !"N".equals(parts[0]) || !parts[1].equals(user.toString())) throw new IllegalArgumentException();
                at = Instant.parse(parts[2]);
                after = parts[3];
            } catch (RuntimeException invalid) {
                throw ApiValidationException.valueError(List.of("query", "cursor"), "Value error, invalid cursor", cursor);
            }
        }
        // 한 쪽을 먼저 고르고, 그 묶음에만 열 수 있는지·이름·댓글 앞부분을 한 번에 붙인다.
        var query = em.createNativeQuery("""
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
                """.formatted(VALID, community ? "" : "AND n.kind NOT IN ('post_commented','comment_replied')",
                at == null ? "" : "WHERE (g.latest_at,g.group_key)<(:at,:after)", AVAILABLE, OWN_HIDDEN), Tuple.class)
                .setParameter("user", user).setParameter("now", now.atOffset(ZoneOffset.UTC))
                .setParameter("size", NotificationRules.PAGE + 1);
        if (at != null) query.setParameter("at", at.atOffset(ZoneOffset.UTC)).setParameter("after", after);
        var rows = NativeTuples.list(query);
        boolean more = rows.size() > NotificationRules.PAGE;
        var groups = new ArrayList<Group>();
        for (Tuple row : rows.subList(0, Math.min(rows.size(), NotificationRules.PAGE))) {
            boolean available = Boolean.TRUE.equals(row.get("available", Boolean.class));
            String actorName = row.get("actor_name", String.class);
            groups.add(new Group(row.get("group_key", String.class), row.get("kind", String.class),
                    ((Number) row.get("actor_count")).longValue(), ((Number) row.get("event_count")).longValue(),
                    row.get("actor_id") == null ? null : actorName == null ? WITHDRAWN : actorName,
                    row.get("challenge_id", UUID.class), row.get("entry_id", UUID.class), row.get("comment_id", UUID.class),
                    available ? row.get("excerpt", String.class) : null, row.get("latest_at", Instant.class),
                    ((Number) row.get("unread")).longValue() == 0, available,
                    !available && Boolean.TRUE.equals(row.get("hidden", Boolean.class)),
                    row.get("post_id", UUID.class), row.get("community_comment_id", UUID.class)));
        }
        String next = more ? Base64.getUrlEncoder().withoutPadding().encodeToString(("N|" + user + "|" + groups.getLast().latestAt()
                + "|" + groups.getLast().groupKey()).getBytes(StandardCharsets.UTF_8)) : null;
        return new Inbox(groups, next);
    }

    @Override @Transactional
    public void read(UUID user, List<String> groupKeys, Instant before, UUID beforeId, Instant now) {
        if (groupKeys != null && !groupKeys.isEmpty()) notifications.readGroups(user, groupKeys, now);
        if (before != null) {
            if (beforeId == null) notifications.readUpTo(user, before, now);
            else notifications.readUpToEvent(user, before, beforeId, now);
        }
    }

    @Override @Transactional(readOnly = true)
    public long unread(UUID user, Instant now, boolean community) {
        long challenge = notifications.countUnreadGroups(user, now);
        if (!community) return challenge;
        // 게시판 알림은 챌린지 알림과 묶음 키가 겹치지 않아 더해도 된다. 유효 조건은 알림함과 같다(VALID).
        Number posts = (Number) em.createNativeQuery("""
                SELECT count(DISTINCT n.group_key) FROM notifications n
                WHERE n.user_id=:user AND n.expires_at>:now AND n.read_at IS NULL
                  AND n.kind IN ('post_commented','comment_replied') AND %s
                """.formatted(VALID)).setParameter("user", user).setParameter("now", now.atOffset(ZoneOffset.UTC)).getSingleResult();
        return challenge + posts.longValue();
    }

    @Override @Transactional
    public List<Outgoing> dispatch(Instant now, int limit) {
        var outgoing = new ArrayList<Outgoing>();
        for (NotificationJpaRepository.Due group : notifications.dueGroups(now, Limit.of(limit))) {
            UUID user = group.userId();
            String key = group.groupKey();
            var rows = NativeTuples.list(em.createNativeQuery("""
                    SELECT n.id,n.kind,n.challenge_id,n.entry_id,n.post_id,n.community_comment_id,n.actor_user_id,(%s) AND (%s) AS deliverable FROM notifications n
                    WHERE n.user_id=:user AND n.group_key=:group AND n.push_status='pending' AND n.push_after<=:now
                    ORDER BY n.created_at,n.id
                    FOR UPDATE OF n SKIP LOCKED
                    """.formatted(VALID, AVAILABLE), Tuple.class).setParameter("user", user).setParameter("group", key)
                    .setParameter("now", now.atOffset(ZoneOffset.UTC)));
            if (rows.isEmpty()) continue;
            // 발송 직전 확인: 활성 계정, 챌린지 알림 토글, 지금 이 사람 것인 토큰. 문구는 토큰이 쓰는 말로 고른다.
            var tokens = NativeTuples.list(em.createNativeQuery("""
                    SELECT t.token,t.locale FROM push_tokens t JOIN users u ON u.id=t.user_id JOIN user_profiles p ON p.user_id=t.user_id
                    WHERE t.user_id=:user AND u.status='active' AND p.notify_challenge
                    ORDER BY t.token
                    """, Tuple.class).setParameter("user", user)).stream()
                    .map(row -> new PushTarget(row.get("token", String.class), row.get("locale", String.class))).toList();
            var sendable = rows.stream().filter(row -> Boolean.TRUE.equals(row.get("deliverable", Boolean.class))).toList();
            var ids = rows.stream().map(row -> row.get("id", UUID.class)).toList();
            boolean claimed = false;
            if (!tokens.isEmpty() && !sendable.isEmpty()) {
                NotificationPushStage stage = pushes.firstSent(key).isEmpty() ? NotificationPushStage.FIRST : NotificationPushStage.SUMMARY;
                claimed = pushes.claim(UUID.randomUUID(), key, stage, user, now) == 1;
            }
            if (claimed) {
                Tuple latest = sendable.getLast();
                var data = new LinkedHashMap<String, String>();
                data.put("type", "challenge_notification");
                data.put("group_key", key);
                data.put("kind", latest.get("kind", String.class));
                if (latest.get("challenge_id") != null) data.put("challenge_id", latest.get("challenge_id", UUID.class).toString());
                if (latest.get("post_id") != null) data.put("post_id", latest.get("post_id", UUID.class).toString());
                if (latest.get("community_comment_id") != null) {
                    data.put("community_comment_id", latest.get("community_comment_id", UUID.class).toString());
                }
                if (latest.get("entry_id") != null) data.put("entry_id", latest.get("entry_id", UUID.class).toString());
                String kind = latest.get("kind", String.class);
                // 누가 했는지 — 이번에 보낼 사건 중 가장 최근 행동자와, 그 사람을 뺀 다른 행동자 수.
                UUID actor = latest.get("actor_user_id", UUID.class);
                String actorName = actor == null ? null : name(actor);
                long others = sendable.stream().map(row -> row.get("actor_user_id", UUID.class))
                        .filter(id -> id != null && !id.equals(actor)).distinct().count();
                tokens.forEach(target -> outgoing.add(new Outgoing(target.token(), NotificationRules.pushTitle(target.korean()),
                        NotificationRules.pushBody(kind, target.korean(), actorName, others), java.util.Map.copyOf(data))));
            }
            var sent = claimed ? sendable.stream().map(row -> row.get("id", UUID.class)).toList() : List.<UUID>of();
            mark(sent, NotificationPushStatus.ATTEMPTED, now);
            mark(ids.stream().filter(id -> !sent.contains(id)).toList(), NotificationPushStatus.SKIPPED, null);
        }
        return outgoing;
    }

    @Override @Transactional
    public List<Outgoing> viewDigest(Instant now, int recipients) {
        if (!NotificationRules.outsideNight(now).equals(now)) return List.of();
        // 공개·보이는 참여작만 센다(비공개·신고로 숨김·삭제 제외). 팀(ADMIN_OPS_EXCLUDE_EMAILS)이 본 것은 세지 않고 팀 참여작 주인에게는 보내지 않는다.
        // 누르면 갈 참여작은 그날 가장 많은 사람이 본 것(같으면 최근 올린 것)이다.
        var viewed = NativeTuples.list(em.createNativeQuery("""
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
                """, Tuple.class).setParameter("since", now.minus(NotificationRules.VIEW_DIGEST_SPAN).atOffset(ZoneOffset.UTC))
                .setParameter("now", now.atOffset(ZoneOffset.UTC)).setParameter("team", teamEmails).setParameter("limit", recipients));
        var outgoing = new ArrayList<Outgoing>();
        for (Tuple row : viewed) {
            UUID owner = row.get("owner", UUID.class);
            long viewers = ((Number) row.get("viewers")).longValue();
            UUID entry = row.get("entry", UUID.class);
            var tokens = NativeTuples.list(em.createNativeQuery("""
                    SELECT t.token,t.locale FROM push_tokens t JOIN users u ON u.id=t.user_id JOIN user_profiles p ON p.user_id=t.user_id
                    WHERE t.user_id=:user AND u.status='active' AND p.notify_challenge
                    ORDER BY t.token
                    """, Tuple.class).setParameter("user", owner)).stream()
                    .map(token -> new PushTarget(token.get("token", String.class), token.get("locale", String.class))).toList();
            if (tokens.isEmpty()) continue;
            String key = NotificationRules.viewDigestKey(owner, now);
            boolean claimed = pushes.claim(UUID.randomUUID(), key, NotificationPushStage.FIRST, owner, now) == 1;
            if (!claimed) continue;
            // type 을 challenge_notification 으로 두지 않는다 — 지금 앱은 그 푸시를 알림함으로 보내는데 알림함 행이 없다.
            var data = java.util.Map.of("type", NotificationRules.VIEW_DIGEST_KIND, "kind", NotificationRules.VIEW_DIGEST_KIND,
                    "viewers", Long.toString(viewers), "entry_id", entry.toString());
            tokens.forEach(target -> outgoing.add(new Outgoing(target.token(), NotificationRules.pushTitle(target.korean()),
                    NotificationRules.viewDigestBody(viewers, target.korean()), data)));
        }
        return outgoing;
    }

    @Override @Transactional
    public void forgetTokens(List<String> tokens) {
        // 토큰 행은 푸시 기능의 것이라 그 기능의 Port 로 지운다(CONTRACT §5-1). 토큰마다 한 문장이다.
        tokens.forEach(pushTokens::unregister);
    }

    /** @param attemptedAt 보낸 사건의 시도 시각. 건너뛴 사건은 {@code null} */
    private void mark(List<UUID> ids, NotificationPushStatus status, Instant attemptedAt) {
        if (ids.isEmpty()) return;
        notifications.markPush(ids, status, attemptedAt);
    }

    private String name(UUID actor) {
        var rows = NativeTuples.list(em.createNativeQuery("""
                SELECT u.status,coalesce(p.name,'배우') AS name FROM users u LEFT JOIN user_profiles p ON p.user_id=u.id WHERE u.id=:id
                """, Tuple.class).setParameter("id", actor));
        if (rows.isEmpty() || !"active".equals(rows.getFirst().get("status", String.class))) return WITHDRAWN;
        return rows.getFirst().get("name", String.class);
    }
}
