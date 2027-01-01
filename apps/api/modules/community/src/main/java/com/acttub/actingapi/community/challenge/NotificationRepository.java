package com.acttub.actingapi.community.challenge;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.notification.push.PushTokenRepository;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.NotificationPushStage;
import com.acttub.actingapi.platform.schema.NotificationPushStatus;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.media.Schema;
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
class NotificationRepository {
    private static final String WITHDRAWN = NotificationRules.WITHDRAWN_NAME;
    private final EntityManager em;
    private final NotificationJpaRepository notifications;
    private final NotificationPushJpaRepository pushes;
    private final PushTokenRepository pushTokens;

    /** 팀 계정 메일(소문자, 쉼표로 이음) — ops 와 같은 ADMIN_OPS_EXCLUDE_EMAILS. 조회 요약에서 팀을 뺀다(SOMA-958). */
    private final String teamEmails;

    NotificationRepository(EntityManager em, NotificationJpaRepository notifications, NotificationPushJpaRepository pushes,
                                   PushTokenRepository pushTokens,
                                   @Value("${ADMIN_OPS_EXCLUDE_EMAILS:}") String teamEmails) {
        this.em = em;
        this.notifications = notifications;
        this.pushes = pushes;
        this.pushTokens = pushTokens;
        this.teamEmails = java.util.Arrays.stream(teamEmails.split(",")).map(String::trim).map(String::toLowerCase)
                .filter(email -> !email.isEmpty()).collect(java.util.stream.Collectors.joining(","));
    }

    @Transactional(readOnly = true)
    public ChallengeNotifications inbox(UUID user, String cursor, Instant now, boolean community) {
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
        String sql = NotificationJpaRepository.INBOX.formatted(NotificationJpaRepository.VALID,
                community ? "" : "AND n.kind NOT IN ('post_commented','comment_replied')",
                at == null ? "" : "WHERE (g.latest_at,g.group_key)<(:at,:after)",
                NotificationJpaRepository.AVAILABLE, NotificationJpaRepository.OWN_HIDDEN);
        var query = em.createNativeQuery(sql, Tuple.class)
                .setParameter("user", user).setParameter("now", now.atOffset(ZoneOffset.UTC))
                .setParameter("size", NotificationRules.PAGE + 1);
        if (at != null) query.setParameter("at", at.atOffset(ZoneOffset.UTC)).setParameter("after", after);
        var rows = NativeTuples.list(query);
        boolean more = rows.size() > NotificationRules.PAGE;
        var groups = new ArrayList<ChallengeNotificationGroup>();
        for (Tuple row : rows.subList(0, Math.min(rows.size(), NotificationRules.PAGE))) {
            boolean available = Boolean.TRUE.equals(row.get("available", Boolean.class));
            String actorName = row.get("actor_name", String.class);
            groups.add(new ChallengeNotificationGroup(row.get("group_key", String.class), row.get("kind", String.class),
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
        return new ChallengeNotifications(groups, next);
    }

    @Transactional
    public void read(UUID user, List<String> groupKeys, Instant before, UUID beforeId, Instant now) {
        if (groupKeys != null && !groupKeys.isEmpty()) notifications.readGroups(user, groupKeys, now);
        if (before != null) {
            if (beforeId == null) notifications.readUpTo(user, before, now);
            else notifications.readUpToEvent(user, before, beforeId, now);
        }
    }

    @Transactional(readOnly = true)
    public long unread(UUID user, Instant now, boolean community) {
        long challenge = notifications.countUnreadGroups(user, now);
        if (!community) return challenge;
        // 게시판 알림은 챌린지 알림과 묶음 키가 겹치지 않아 더해도 된다. 유효 조건은 알림함과 같다(VALID).
        return challenge + notifications.unreadPosts(user, now.atOffset(ZoneOffset.UTC));
    }

    @Transactional
    public List<Outgoing> dispatch(Instant now, int limit) {
        var outgoing = new ArrayList<Outgoing>();
        for (NotificationJpaRepository.Due group : notifications.dueGroups(now, Limit.of(limit))) {
            UUID user = group.userId();
            String key = group.groupKey();
            var rows = notifications.lockDue(user, key, now.atOffset(ZoneOffset.UTC));
            if (rows.isEmpty()) continue;
            // 발송 직전 확인: 활성 계정, 챌린지 알림 토글, 지금 이 사람 것인 토큰. 문구는 토큰이 쓰는 말로 고른다.
            var tokens = notifications.activeTokens(user);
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

    @Transactional
    public List<Outgoing> viewDigest(Instant now, int recipients) {
        if (!NotificationRules.outsideNight(now).equals(now)) return List.of();
        // 공개·보이는 참여작만 센다(비공개·신고로 숨김·삭제 제외). 팀(ADMIN_OPS_EXCLUDE_EMAILS)이 본 것은 세지 않고 팀 참여작 주인에게는 보내지 않는다.
        // 누르면 갈 참여작은 그날 가장 많은 사람이 본 것(같으면 최근 올린 것)이다.
        var viewed = notifications.viewed(now.minus(NotificationRules.VIEW_DIGEST_SPAN).atOffset(ZoneOffset.UTC),
                now.atOffset(ZoneOffset.UTC), teamEmails, recipients);
        var outgoing = new ArrayList<Outgoing>();
        for (Tuple row : viewed) {
            UUID owner = row.get("owner", UUID.class);
            long viewers = ((Number) row.get("viewers")).longValue();
            UUID entry = row.get("entry", UUID.class);
            var tokens = notifications.activeTokens(owner);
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

    @Transactional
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
        var rows = notifications.actor(actor);
        if (rows.isEmpty() || !"active".equals(rows.getFirst().get("status", String.class))) return WITHDRAWN;
        return rows.getFirst().get("name", String.class);
    }

    record Outgoing(String token, String title, String body, Map<String, String> data) { }

    record ChallengeNotificationGroup(@Schema(requiredMode = REQUIRED) String groupKey,
                 @Schema(requiredMode = REQUIRED,
                         allowableValues = {"entry_liked", "entry_commented", "challenge_ended", "entry_ai_report_ready",
                                 "post_commented", "comment_replied"}) String kind,
                 @Schema(requiredMode = REQUIRED, description = "유효한 서로 다른 행동자 수(시스템 사건은 0)") long actorCount,
                 @Schema(requiredMode = REQUIRED, description = "유효한 사건 수(댓글 묶음은 댓글 수)") long eventCount,
                 @Schema(requiredMode = REQUIRED, nullable = true, description = "대표 행동자의 현재 이름. 탈퇴했으면 \"탈퇴한 사용자\"")
                 String actorName,
                 @Schema(requiredMode = REQUIRED, nullable = true, description = "게시판 알림(post_commented·comment_replied)은 null") UUID challengeId,
                 @Schema(requiredMode = REQUIRED, nullable = true) UUID entryId,
                 @Schema(requiredMode = REQUIRED, nullable = true) UUID commentId,
                 @Schema(requiredMode = REQUIRED, nullable = true, description = "최신 댓글의 앞부분(볼 수 있을 때만)") String commentExcerpt,
                 @Schema(requiredMode = REQUIRED) Instant latestAt,
                 @Schema(requiredMode = REQUIRED) boolean read,
                 @Schema(requiredMode = REQUIRED, description = "대상이 삭제·비공개·숨김으로 볼 수 없으면 false")
                 boolean targetAvailable,
                 @Schema(requiredMode = REQUIRED, description = "대상이 받는 사람 본인의 참여작이고 신고·AI 검사로 운영 확인 중이라 숨겨졌으면 true")
                 boolean targetHidden,
                 @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true,
                         description = "게시판 알림이 가리키는 글. 챌린지 알림은 null") UUID postId,
                 @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true,
                         description = "게시판 알림이 가리키는 새 댓글·답글. 챌린지 알림은 null") UUID communityCommentId) { }

    record ChallengeNotifications(List<ChallengeNotificationGroup> groups, @Schema(nullable = true) String nextCursor) { }
}
