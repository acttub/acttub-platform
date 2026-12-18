package com.acttub.actingapi.platform.ledger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 비동기 AI 요청의 장부({@code ai_jobs}, V14) — 종류는 {@code AiJobKind} 의 넷이다(영상 분석·기억 갱신·챌린지 리포트·대본
 * 나누기). 설문 전송·정리 장부는 AI 요청이 아니라 여기 들지 않는다.
 *
 * <p><b>lease 규칙은 {@code external_operations} 와 같다</b>(CONTRACT §5-7, 고정 계약):
 *
 * <ul>
 *   <li>lease 가 만료됐어도 <b>다른 워커가 재선점하기 전이면 완료를 받는다</b>.</li>
 *   <li>토큰이 이미 바뀌었으면 완료를 거절하고 전체를 되돌린다({@link LeaseOwnershipException}).</li>
 *   <li>{@code release}(일시적 사유)는 {@code attempt_count} 를 <b>되돌리지 않는다</b>.</li>
 *   <li>timeout·parse·unsupported 는 즉시 실패, 그 밖의 바깥 실패는 재큐이고 <b>3회</b> 뒤 sweep 이 닫는다.</li>
 * </ul>
 *
 * <p>이 장부가 옛 원장과 다른 점은 범위다 — 코치 시작·답·리포트의 <b>완료 응답 재생</b>은 재전송 호환이 끝날
 * 때까지 {@code external_operations} 에 남는다(specs/practice 「0.1.0 스키마 전환」).
 */
public interface AiJobLedger {

    /** 최대 시도 횟수. 소진하면 sweep 이 실패로 닫는다. */
    int MAX_ATTEMPTS = 3;

    /**
     * 대기 작업 하나를 넣는다. <b>부르는 쪽의 트랜잭션에 참여한다</b> — 작업과 그 대상(회차·리포트·나누기 요청)은 함께
     * 생기거나 함께 없다. 같은 사람의 같은 요청 id 가 이미 있으면 유일 제약으로 실패한다.
     *
     * @param kind {@code AiJobKind} 의 값
     * @return 작업 id
     */
    UUID enqueue(UUID userId, String kind, UUID targetId, UUID requestId, String fingerprint, Instant now);

    /**
     * 활성 계정에만 대기 작업을 넣고, 그 계정의 지금 기억 세대를 함께 적는다. 탈퇴한 계정이거나 같은 요청 id 의 작업이 이미
     * 있으면 넣지 않는다. 부르는 쪽의 트랜잭션에 참여한다.
     *
     * @return 넣었으면 참
     */
    boolean enqueueForActiveAccount(UUID userId, String kind, UUID targetId, UUID requestId, String fingerprint, Instant now);

    /**
     * 그 대상의 아직 끝나지 않은 작업을 취소로 닫는다(실패, 사유 {@code cancelled}). lease 를 떼므로 돌고 있던 워커의 늦은
     * 완료와 재큐가 받아들여지지 않는다. 부르는 쪽의 트랜잭션에 참여한다.
     *
     * @return 닫은 작업의 수
     */
    int cancel(String kind, UUID targetId, Instant now);

    /**
     * 그 사람이 {@code since} 뒤로 넣은 그 종류의 요청 수(하루 한도를 셀 때). 옛 원장({@code external_operations})에 넣은 것도
     * 함께 센다 — 두 원장이 공존하는 동안 배우에게는 한 계정의 하루다.
     */
    int countRequestedSince(UUID userId, String kind, Instant since);

    /**
     * 그 사람이 {@code since} 뒤로 이 장부에 넣은 그 종류의 작업 수. 옛 원장은 세지 않는다 — 옛 원장에 없던 종류(챌린지 리포트·대본
     * 나누기)의 하루 한도에 쓴다.
     */
    int countEnqueuedSince(UUID userId, String kind, Instant since);

    /** 그 사람이 그 요청 id 로 넣은 작업. 같은 요청의 재전송을 알아볼 때 쓴다. 없으면 비어 있다. */
    Optional<Requested> findRequest(UUID userId, UUID requestId);

    /** @param fingerprint 저장된 요청 지문. 고정 길이 칸이라 뒤에 공백이 붙어 올 수 있다 */
    record Requested(String kind, String fingerprint) {
    }

    /** 작업의 시도 수. 없는 작업이면 예외다. */
    int attemptCount(UUID jobId);

    /**
     * 작업 행을 잠그고 상태를 낸다. <b>부르는 쪽의 트랜잭션에 참여한다</b> — 그 트랜잭션이 끝날 때까지 취소·탈퇴·연습 삭제가 이
     * 작업을 닫지 못한다. 없는 작업이면 예외다.
     */
    String lockStatus(UUID jobId);

    /** 시도를 다 쓴 그 종류의 대기 작업 id. {@link #sweepMaxAttempts} 가 닫을 작업이다. */
    List<UUID> exhaustedPending(String kind);

    /**
     * 대기 중인 작업 하나를 선점한다. 집을 게 없으면 {@code null}.
     *
     * @param kind {@code AiJobKind} 의 값
     */
    default Claimed claimNext(String kind, UUID leaseToken, Duration lease, Instant now) {
        return claimNext(kind, leaseToken, lease, now, false);
    }

    /**
     * @param reclaimExpired 참이면 lease 가 지난 {@code running} 작업도 다시 집는다 — 집은 워커가 죽었을 때 그 작업이 영원히
     *        돌고 있는 것으로 남지 않게. 완료가 멱등인 종류(대본 나누기·영상 분석)만 켠다. 시도 수는 선점마다 하나 오른다
     */
    Claimed claimNext(String kind, UUID leaseToken, Duration lease, Instant now, boolean reclaimExpired);

    /**
     * @param targetId 분석은 회차 id, 기억 갱신은 그 갱신을 부른 회차 id
     * @param memoryEpoch 기억 갱신이 예약한 시점의 세대. 분석이면 {@code null}
     */
    record Claimed(UUID id, UUID userId, UUID targetId, int attemptCount, Integer memoryEpoch) {
    }

    /**
     * 하트비트 — 이 워커가 아직 쥔 실행 중 작업의 lease 시한을 {@code now + lease} 로 민다. 상태·시도 수·토큰은 그대로이고,
     * 시한은 <b>뒤로만</b> 간다(지금 시한보다 이르면 그대로 둔다). 시한이 지났어도 아직 다시 집히지 않았으면 민다.
     *
     * @return 밀었으면 참. 거짓이면 이 워커의 작업이 아니다(끝났거나, 놓았거나, 다른 워커가 다시 집었다) — 하던 일을 멈춘다
     */
    boolean extendLease(UUID jobId, UUID leaseToken, Duration lease, Instant now);

    /**
     * 성공으로 닫는다.
     *
     * @return 그런 작업이 없으면 거짓
     * @throws LeaseOwnershipException 다른 워커가 이미 재선점했다
     */
    boolean succeed(UUID jobId, UUID leaseToken, Instant now);

    /**
     * 실패로 닫는다 — 되돌아오지 않는다.
     *
     * @param reason 실패 분류(timeout·parse·unsupported·cancelled·account_deactivated 등)
     * @throws LeaseOwnershipException 다른 워커가 이미 재선점했다
     */
    boolean fail(UUID jobId, UUID leaseToken, String reason, Instant now);

    /**
     * 선점을 놓아 다시 대기로 돌린다. <b>시도 횟수는 그대로다</b> — 되돌리면 같은 작업이 영원히 돈다.
     *
     * @throws LeaseOwnershipException 다른 워커가 이미 재선점했다
     */
    void release(UUID jobId, UUID leaseToken, String reason, Instant now);

    /**
     * 시도 횟수를 소진한 작업을 실패로 쓸어 담는다.
     *
     * @return 쓸어 담은 수
     */
    int sweepMaxAttempts(Instant now);

    /**
     * lease 가 지났고 시도 횟수를 소진한 {@code running} 작업을 실패로 닫는다(사유 {@code max_attempts}) — 다시 집히지 않는
     * 작업이 영원히 돌고 있는 것으로 보이지 않게. {@link #claimNext(String, UUID, Duration, Instant, boolean)} 의 짝이다.
     *
     * @return 닫은 작업의 id
     */
    List<UUID> failExpired(String kind, Instant now);
}
