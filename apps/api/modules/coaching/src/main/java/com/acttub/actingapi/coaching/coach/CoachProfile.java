package com.acttub.actingapi.coaching.coach;

import java.util.UUID;

/**
 * coach 가 배우의 프로필에 요구하는 것.
 *
 * <p>코치가 배우를 알고 시작해야 같은 것을 연습마다 다시 묻지 않는다. 프로필이 어느 테이블에 어떻게
 * 있는지, 값 목록이 무엇인지는 {@code profile}만 안다. {@link CoachProfileReader}가 프로필 읽기 창구를 부른다.
 * 참조 방향은 연습 코칭에서 계정으로 향한다. {@link ActorProfile}은 코치의 타입이다. 코치의 규칙과
 * 프롬프트가 프로필 쪽 타입을 모르게 둔다({@link CoachMemory} 와 같은 형태).
 *
 * <p>턴마다 다시 읽는다. 조회 결과는 저장하지 않는 입력이라, 설정에서 고친 값이 다음 코치 대화부터
 * 반영된다.
 */
public interface CoachProfile {

    /**
     * 필수 여섯 항목을 다 채운 프로필만 돌려준다. 프로필이 없거나(게스트) 하나라도 비어 있으면
     * {@code null} 이다 — 그때 코치의 입력은 프로필이 없던 때와 글자 하나 다르지 않아야 한다.
     */
    ActorProfile completeFor(UUID userId);

    /** 바깥 기록에서 가릴 이름. 모델에 실리지 않는 프로필이면 {@code null} 이다. */
    default String nameToRedact(UUID userId) {
        ActorProfile profile = completeFor(userId);
        return profile == null ? null : profile.name();
    }
}
