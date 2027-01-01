package com.acttub.actingapi.community.challenge;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.platform.web.ApiValidationException;
import org.springframework.stereotype.Service;

/** 알림함 조회·읽음·배지 (challenge.notification). */
@Service
class NotificationService {
    private final NotificationRepository notifications;
    private final Clock clock;

    NotificationService(NotificationRepository notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    public NotificationRepository.ChallengeNotifications inbox(UUID user, String cursor) {
        return inbox(user, cursor, false);
    }

    /** @param community 게시판 댓글·답글 알림도 함께(SOMA-1304) — 이를 아는 앱만 요청한다 */
    public NotificationRepository.ChallengeNotifications inbox(UUID user, String cursor, boolean community) {
        return notifications.inbox(user, cursor, clock.instant(), community);
    }

    /** 묶음을 열면 그 묶음의 지금까지 사건 전부, "모두 읽음"은 요청이 가리킨 시각·id 까지만 읽음이다. */
    public void read(UUID user, List<String> groupKeys, Instant before, UUID beforeId) {
        if ((groupKeys == null || groupKeys.isEmpty()) && before == null) {
            throw ApiValidationException.valueError(List.of("body"), "Value error, group_keys or all_before is required", null);
        }
        notifications.read(user, groupKeys, before, beforeId, clock.instant());
    }

    public long unread(UUID user) { return unread(user, false); }

    public long unread(UUID user, boolean community) { return notifications.unread(user, clock.instant(), community); }
}
