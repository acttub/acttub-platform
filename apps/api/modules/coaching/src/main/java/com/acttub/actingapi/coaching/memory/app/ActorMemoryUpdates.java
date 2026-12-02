package com.acttub.actingapi.coaching.memory.app;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 기억 갱신 작업({@code ai_jobs}, 종류 {@code memory_update})이 쓰는 저장소 (practice.memory).
 *
 * <p><b>바깥 호출(LLM)은 이 포트 밖이다</b>(CONTRACT §5-4). 워커가 {@link #claim} 으로 하나 집고, 재료를 읽어
 * 모델을 부른 다음, {@link #complete} 한 트랜잭션 안에서 세대와 계정 상태를 다시 보고 쓴다.
 *
 * <p>예약은 {@link #schedule} 하나다 — 같은 회차로 두 번 들어와도 작업은 하나다({@code (user_id, request_id)}
 * 유일이고 요청 id 를 회차에서 만든다).
 */
public interface ActorMemoryUpdates {

    /**
     * 그 회차의 대화가 끝났으면 기억 갱신 작업을 예약한다 (SOMA-795).
     *
     * <p>끝난 대화는 노트가 남은 대화({@code record_only} 제외)와, 열린 채 남았어도 배우가 두 번 이상 답한 대화다. 예전에는
     * 그 가운데 첫 회차와 3의 배수(1·3·6·9…)에만 예약해, 자주 연습하는 배우일수록 기억이 낡았다. 이제 <b>끝난 대화마다</b>
     * 예약한다. 같은 회차로 두 번 들어와도 작업은 하나다(요청 id 를 회차에서 만든다 — 회차 하나에 대화 하나다).
     *
     * @return 이번에 작업을 만들었으면 참. 세지 않는 회차이거나 이미 있으면 거짓
     */
    boolean schedule(UUID userId, UUID practiceId, Instant now);

    /**
     * 그 회차에서 배우가 아니라고 한 것(정정·반박)을 기억의 다시 말하지 않을 것에 바로 덧붙인다(SOMA-603). 모델을 부르지
     * 않는다. 이미 있는 줄은 다시 넣지 않고, 배우가 직접 고친 칸이면 건너뛴다.
     *
     * @return 칸을 고쳤으면 참
     */
    boolean appendAvoid(UUID userId, UUID practiceId, Instant now);

    /** 배우가 두 번 이상 답하고 말이 끊긴 열린 회차 — 닫히지 않아도 기억 갱신에 센다(SOMA-603). */
    record Idle(UUID userId, UUID practiceId) {
    }

    /** 아직 갱신 작업이 없는, 말이 끊긴 열린 회차들. */
    List<Idle> idle(Instant now);

    /** 대기 중인 갱신 하나를 선점한다. 집은 워커가 죽어 lease 가 지난 갱신도 다시 집는다. 집을 게 없으면 {@code null}. */
    Claimed claim(UUID leaseToken, Duration lease, Instant now);

    /**
     * @param memoryEpoch 예약한 시점의 기억 세대. 완료 때 사용자의 세대와 다르면 반영하지 않는다
     */
    record Claimed(UUID jobId, UUID userId, UUID practiceId, Integer memoryEpoch) {
    }

    /** 모델에 넘길 연습 한 회차치 재료. 회차가 없거나 숨겨졌으면 {@code null}. */
    MemoryUpdateMaterial material(UUID practiceId);

    /**
     * 지금 채워져 있는 칸들 — 모델이 "새로 알게 된 것"만 적게 하는 입력이다. 장면 단위 칸은 그 회차의 장면 것만 담는다
     * (SOMA-795) — 다른 대본의 목표를 보고 이번 목표를 "그대로"로 두지 않게 한다.
     */
    Map<String, String> current(UUID userId, UUID practiceId);

    /**
     * 맞춤 코칭({@code coaching_profile})을 다시 쓰는 재료 — 이 배우의 최근 대화들(코치 말 포함)·노트 평가·정정·배우 단위
     * 칸·지금 값(SOMA-795). 계정이 닫혔으면 {@code null}.
     */
    ProfileMaterial profileMaterial(UUID userId, Instant now);

    /**
     * 갱신을 저장하고 작업을 닫는다. <b>한 트랜잭션이다.</b>
     *
     * <p>사용자 행을 잡고 계정 상태와 기억 세대를 다시 본다. 탈퇴했으면 {@code account_deactivated},
     * 세대가 다르면 {@code memory_epoch_stale} 로 작업만 닫고 <b>아무것도 쓰지 않는다</b>. 배우가 손댄 칸도
     * 건너뛴다.
     *
     * @return 실제로 쓴 칸 이름. 원장 응답은 모델이 낸 순서를 보존한다
     */
    List<String> complete(Claimed claimed, UUID leaseToken, Map<String, String> updates, Instant now);

    /**
     * 선점을 놓아 다시 대기로 돌린다 — 재시도 규칙은 분석과 같다(CONTRACT §5-7). <b>시도 횟수는 그대로다</b>
     * 이고 소진하면 분석 워커의 sweep 이 같은 장부에서 닫는다.
     *
     * <p><b>회차 상태는 건드리지 않는다</b> — 기억이 없다고 연습이 망가질 것은 아니다.
     */
    void release(UUID jobId, UUID leaseToken, String reason, Instant now);

    /**
     * 집은 워커가 죽은 채 시도를 다 쓴 갱신을 failed/max_attempts 로 닫는다. 회차는 건드리지 않는다.
     *
     * @return 닫은 수
     */
    int closeAbandoned(Instant now);
}
