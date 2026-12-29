package com.acttub.actingapi.account.transfer.app;

import java.util.UUID;

/**
 * 이탈 설문의 주인 바꾸기 — 웹 게스트의 자료를 앱 회원에게 옮길 때 이관이 부른다 (account.guest).
 *
 * <p>전에 받은 설문 행을 모두 회원으로 옮긴다 (practice.feedback).
 *
 * <p><b>부르는 쪽의 트랜잭션에 참여한다.</b>
 */
public interface ExitSurveyOwnership {

    void reassign(UUID from, UUID to);
}
