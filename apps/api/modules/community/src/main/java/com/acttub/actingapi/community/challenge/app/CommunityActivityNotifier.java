package com.acttub.actingapi.community.challenge.app;

import java.util.UUID;

/**
 * 게시판 댓글·답글 알림을 알림함에 남긴다 (SOMA-1304). 알림 표와 발송은 {@code challenge.notification} 의 것이라, 게시판은 이 Port 로
 * 사건만 넘긴다(ADR-040, {@link UserBlocking} 과 같은 모양).
 *
 * <p><b>트랜잭션을 열지 않는다</b> — 댓글을 쓰는 트랜잭션에 참여해 댓글과 알림이 함께 남거나 함께 사라진다.
 */
public interface CommunityActivityNotifier {

    /**
     * @param recipient 받는 사람(글쓴이, 또는 답글을 받은 댓글의 작성자)
     * @param reply 참이면 댓글에 대한 답글({@code comment_replied}), 거짓이면 글에 단 댓글({@code post_commented})
     * @param actor 쓴 사람. 자기 자신이거나 어느 쪽으로든 차단이 있으면 아무것도 남기지 않는다
     * @param anonymousActor 익명으로 썼으면 참 — 알림 행에는 쓴 사람을 남기지 않는다(신원 비노출)
     * @param groupTarget 묶음의 대상: 글에 단 댓글이면 글, 답글이면 답을 받은 댓글
     * @param commentId 새로 쓴 댓글(알림이 가리키는 곳)
     */
    void commented(UUID recipient, UUID actor, boolean anonymousActor, boolean reply, UUID postId, UUID groupTarget, UUID commentId);
}
