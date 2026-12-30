package com.acttub.actingapi.account.profile.app;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.profile.domain.DiscoveryAnswer;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;

/**
 * 가입한 사람이 어디서 왔는지의 기록 — 광고 귀속, 서버가 다시 물을 기기 ID, 가입 직후의 자기 응답.
 *
 * <p>{@link ProfileRepository} 와 같이 <b>활성 계정에만 쓴다.</b> 탈퇴가 먼저 끝났으면 쓰지 않고 거짓을 돌려준다.
 */
public interface SignupAttributionRepository {

    /**
     * 가입 계정의 유입 광고를 <b>처음 한 번만</b> 적는다(SOMA-588). 이미 있으면 그대로 두고 바꾸지 않는다 —
     * 같은 기기가 다시 보내거나 두 번째 귀속이 와도 첫 값이 남는다.
     *
     * @param recordedVia 누가 적었나 — {@link SignupAttribution#RECORDED_VIA_APP} · {@code _SERVER} · {@code _WEB}
     * @return 계정이 활성이면 {@code true}(새로 적었든 이미 있었든). 없거나 활성이 아니면 {@code false}
     */
    boolean recordSignupAttribution(UUID userId, SignupAttribution attribution, String recordedVia);

    /**
     * 앱이 넘긴 Airbridge 기기 ID 를 서버 재조회용으로 잠깐 둔다(SOMA-643, V43). 이미 유입 기록이 있거나 이 계정의 줄이
     * 이미 있으면 아무것도 하지 않는다. 귀속을 적었거나 24시간이 지나면 {@link AirbridgeLookupStore} 쪽에서 지운다.
     *
     * @return 계정이 활성이면 {@code true}(두었든 아니든). 없거나 활성이 아니면 {@code false}
     */
    boolean recordAirbridgeDevice(UUID userId, String platform, String deviceUuid);

    /**
     * 가입 직후 답한 "처음 어디서 알게 됐어요?"를 <b>처음 한 번만</b> 적는다(SOMA-649). 이미 있으면 바꾸지 않는다.
     *
     * @return 계정이 활성이면 {@code true}(새로 적었든 이미 있었든). 없거나 활성이 아니면 {@code false}
     */
    boolean recordDiscoveryAnswer(UUID userId, DiscoveryAnswer answer);

    /** 개인정보 처리방침의 웹 이용 분석 기록 보관 상한(14개월)을 지난 web_utm 행을 지운다. */
    int deleteExpiredWebAttributions(Instant before);
}
