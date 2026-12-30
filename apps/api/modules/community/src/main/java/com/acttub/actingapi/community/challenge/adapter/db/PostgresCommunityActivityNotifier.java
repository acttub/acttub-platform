package com.acttub.actingapi.community.challenge.adapter.db;

import java.time.Clock;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.app.CommunityActivityNotifier;
import org.springframework.stereotype.Component;

/** 게시판 알림 사건을 알림 표에 적는다. 트랜잭션은 댓글을 쓰는 쪽의 것이다. */
@Component
class PostgresCommunityActivityNotifier implements CommunityActivityNotifier {
    private final NotificationEvents events;
    private final Clock clock;

    PostgresCommunityActivityNotifier(NotificationEvents events, Clock clock) {
        this.events = events; this.clock = clock;
    }

    @Override
    public void commented(UUID recipient, UUID actor, boolean anonymousActor, boolean reply, UUID postId, UUID groupTarget,
                          UUID commentId) {
        events.recordCommunity(recipient, reply ? "comment_replied" : "post_commented", actor, anonymousActor, postId, groupTarget,
                commentId, "ccomment:" + commentId, clock.instant());
    }
}
