package com.acttub.actingapi.account.auth.app;

import java.util.UUID;

/**
 * 가입과 함께 온 광고 표시 값을 새 계정의 최초 유입 출처로 남긴다 (account.login).
 *
 * <p>계정과 출처는 한 트랜잭션이다. 따로 보내면 가입 직후 화면을 떠난 사람의 출처를 잃는다. 유입 기록의 테이블은
 * {@code profile} 의 것이라 선언은 쓰는 쪽(여기)에 있고 구현은 {@code profile} 이 한다(ADR-040). 구현은 <b>트랜잭션을 열지
 * 않는다</b>. 적을 수 없는 값은 버리고 예외를 던지지 않는다 — 광고 표시 때문에 가입이 막히지 않는다.
 */
public interface SignupUtmRecorder {

    void record(UUID userId, SignupUtm utm);
}
