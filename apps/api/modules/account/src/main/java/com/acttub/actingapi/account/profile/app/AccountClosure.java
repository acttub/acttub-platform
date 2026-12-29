package com.acttub.actingapi.account.profile.app;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 계정을 닫고 남은 것을 파기하는 트랜잭션(account.withdraw, ADR-029). */
public interface AccountClosure {

    /**
     * 탈퇴 처리. 없으면 {@code null}.
     *
     * <p><b>상태 전환·개인정보 파기·토큰 폐기가 한 트랜잭션이어야 한다</b> — 그래서 이것들을
     * 서비스가 나눠 부르는 형태로 가르지 않고 연산 하나로 둔다. 나누면 중간 실패 시
     * "탈퇴했는데 refresh 는 살아 있는" 계정이 남는다.
     *
     * <p>바깥 호출(객체 삭제, 제공자 해제)은 여기서 하지 않는다. 거기 쓸 값을 파기 전에 정리 장부로
     * 옮겨 두기만 하고, 돌려준 식별자로 서비스가 트랜잭션 밖에서 시도한다.
     *
     * <p>이미 탈퇴한 계정이면 <b>최초 탈퇴 시각을 유지</b>하고 파기만 다시 돈다.
     *
     * @param today 한국 시간의 오늘 — 생년월일을 5세 단위 연령대로 뭉갤 때의 기준
     */
    Withdrawn withdraw(UUID userId, Instant now, LocalDate today);

    /**
     * @param deactivatedAt 최초 탈퇴 시각
     * @param cleanupOperationIds 이번에 장부에 올린 바깥 정리들
     */
    record Withdrawn(Instant deactivatedAt, List<UUID> cleanupOperationIds) {
    }

    /**
     * 가입 중에 만 14세 미만으로 드러난 계정을 닫고 계정 행까지 지운다(account.profile). 탈퇴와 같은 순서로 닫되 보관 동의와
     * 무관하게 영상·녹음을 파기하고(아동의 동의는 법정대리인 없이 효력이 없다), 끝에 계정 행을 지워 신원 해시도 남기지 않는다.
     * 한 트랜잭션이다. 바깥 호출은 {@link #withdraw} 와 같이 돌려준 식별자로 서비스가 트랜잭션 밖에서 시도한다.
     *
     * @return 정리 장부에 올린 바깥 정리들. 없는 사용자면 {@code null}
     */
    List<UUID> closeUnderage(UUID userId, Instant now, LocalDate today);

    /**
     * 탈퇴한 지 오래된({@code deactivatedBefore} 보다 앞선) 계정의 남은 것을 파기한다 — 신원의 해시 행을
     * 지우고, 보관 동의로 남겨 두었던 영상 객체의 삭제를 정리 장부에 올린다. 한 트랜잭션이다. 해시 행이
     * 있든 없든(제공자의 연결 끊기로 신원이 먼저 지워진 회원) 고르고, 파기를 마친 시각을 적어 한 번 파기한
     * 계정은 다시 고르지 않는다.
     *
     * @return 장부에 올린 객체 삭제들. 부르는 쪽이 트랜잭션 밖에서 시도한다
     */
    List<UUID> purgeRetained(Instant deactivatedBefore, Instant now);
}
