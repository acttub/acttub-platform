package com.acttub.actingapi.account.auth.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 애플 팀 이전(SOMA-1245)의 두 작업이 신원 표에 요구하는 것. 대상은 제공자 ID 가 남아 있는(탈퇴하지 않은) 애플 신원뿐이다.
 *
 * <p>목록은 신원 행 id 순이고 {@code after} 다음부터 준다. 애플이 거절한 행은 대상에 남으므로, 다음 묶음은 커서로 넘어가고
 * 처음부터 다시 부르면 남은 행만 다시 시도한다.
 */
public interface AppleTransferRecords {

    /** 이전용 ID 를 아직 받지 않은 애플 신원 수. */
    long countWithoutTransferSub();

    /** 그 신원들의 행 id 와 지금 제공자 ID(보내는 팀의 sub). */
    List<Target> withoutTransferSub(UUID after, int limit);

    /**
     * 받은 이전용 ID 를 남긴다. 제공자 ID 가 그 사이 바뀌었거나 이미 받았으면 {@link Outcome#SKIPPED}, 같은 이전용 ID 가 다른
     * 신원에 있으면 {@link Outcome#CONFLICT} 이고 어느 쪽도 바꾸지 않는다.
     */
    Outcome storeTransferSub(UUID identityId, String sub, String transferSub);

    /** 이전용 ID 는 있는데 아직 받는 팀의 sub 로 바꾸지 않은 애플 신원 수. */
    long countAwaitingNewSub();

    /** 그 신원들의 행 id 와 이전용 ID. */
    List<Target> awaitingNewSub(UUID after, int limit);

    /**
     * 제공자 ID 를 받는 팀의 sub 로 바꾸고 바꾼 시각을 남긴다. 이미 바뀌었거나 탈퇴했으면 {@link Outcome#SKIPPED}, 새 sub 가
     * 이미 다른 애플 신원에 붙어 있으면 덮어쓰지 않고 {@link Outcome#CONFLICT} 다.
     */
    Outcome applyNewSub(UUID identityId, String transferSub, String newSub, Instant now);

    /** 작업 하나의 대상. {@code value} 는 애플에 보낼 값(sub 또는 이전용 ID)이다. */
    record Target(UUID identityId, String value) {
        @Override
        public String toString() {
            return "Target[" + identityId + "]";
        }
    }

    enum Outcome { APPLIED, SKIPPED, CONFLICT }
}
