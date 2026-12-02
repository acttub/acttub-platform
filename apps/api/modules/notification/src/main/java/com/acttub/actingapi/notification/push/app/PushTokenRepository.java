package com.acttub.actingapi.notification.push.app;

import java.util.List;
import java.util.UUID;

public interface PushTokenRepository {

    /**
     * 토큰을 이 사용자의 것으로 기록한다. 토큰이 곧 단말이므로 이미 있으면 소유자를
     * 갈아탄다(같은 폰에 다른 계정이 로그인한 경우) — 멱등하다.
     *
     * <p>서버 푸시 셋(분석 완료·챌린지·저녁 리마인드)을 다 꺼 둔 회원과 활성이 아닌 계정의 토큰은 <b>저장하지 않고 조용히
     * 지나간다.</b> 그 확인은 저장과 한 트랜잭션이다 — 둘을 다 끄면 그 회원의 토큰을 전부 지우는데, 확인을
     * 따로 하면 그 사이에 끼어든 등록이 살아남는다. 하나를 다시 켜면 앱이 다시 등록한다.
     */
    void register(UUID userId, String token, String platform, String appVersion);

    /**
     * 이 토큰의 행을 지운다. <b>주인을 따지지 않는다</b> — 로그아웃한 기기에는 액세스 토큰이 없어, 푸시
     * 토큰을 갖고 있다는 것이 본인 확인이다. 없어도 조용히 지나간다(멱등).
     */
    void unregister(String token);

    /**
     * 분석 완료를 알릴 단말 — 연습 세션 <b>지금의</b> 주인의 토큰 전부와 각 단말이 쓰는 말(SOMA-544). 주인이
     * 분석 완료 알림을 꺼 두었으면 빈 목록이다(프로필의 토글을 읽어 거른다). 세션이 없으면 빈 목록.
     */
    List<PushTarget> analysisDoneTargets(UUID sessionId);

    /**
     * 대본 나누기가 끝난 것을 알릴 단말 — 그 회원의 토큰 전부와 각 단말이 쓰는 말(SOMA-960). 오래 기다리는 작업이 끝났다는 알림이라
     * 분석 완료와 같은 토글을 따른다. 꺼 두었으면 빈 목록이다.
     */
    List<PushTarget> scriptSplitTargets(UUID userId);

    /**
     * 발음 보고서가 다 된 것을 알릴 단말(SOMA-1169) — 대본 나누기와 같은 토글을 따르고, 앱 판이 {@code minAppVersion} 이상인 단말만이다.
     * 그보다 옛 앱은 알림을 눌러도 보고서 화면으로 가지 못한다. 판을 모르는 토큰도 뺀다.
     */
    List<PushTarget> pronunciationReportTargets(UUID userId, String minAppVersion);

    /**
     * 친구 초대 보상(Pro 1개월)을 알릴 단말(SOMA-865). 새 토글을 만들지 않고 대본 나누기와 같은 단말·토글(분석 완료 알림)을 따른다 —
     * 꺼 두었으면 빈 목록이다.
     */
    default List<PushTarget> inviteRewardTargets(UUID userId) {
        return scriptSplitTargets(userId);
    }

    /**
     * 새 1:1 메시지를 알릴 단말(SOMA-1039) — 그 회원의 토큰 전부. 메시지만 따로 끄는 토글은 아직 없어 토글로 거르지 않는다
     * (토글 셋을 다 끈 회원은 토큰이 없어 받지 않는다).
     */
    List<PushTarget> directMessageTargets(UUID userId);
}
