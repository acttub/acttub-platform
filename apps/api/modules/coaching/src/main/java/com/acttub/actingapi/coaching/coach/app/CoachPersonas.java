package com.acttub.actingapi.coaching.coach.app;

import java.util.Optional;

/**
 * 자문위원 연습의 코치 프롬프트 배정(SOMA-622).
 *
 * <p>할 일·단계·분류는 그대로 두고, 자문위원마다 그 사람에게 맞춘 글을 덧붙인다. 첫 응답 전에 id 를 한 번 정하고 대화
 * 상태({@code practice_loop.persona})에 남겨, 같은 대화의 다음 턴은 저장된 id 를 쓴다.
 */
public interface CoachPersonas {

    /** 아무도 배정받지 않는다. */
    CoachPersonas NONE = new CoachPersonas() {
        @Override
        public String assign(CoachSessionSnapshot session) {
            return "";
        }

        @Override
        public Optional<String> text(String id, boolean korean) {
            return Optional.empty();
        }
    };

    /** 배정 대상이 아니면 빈 문자열, 대상이면 그 사람의 id. */
    String assign(CoachSessionSnapshot session);

    /** 그 id 의 글. 맨 앞에 길이 줄({@code [길이] 90})이 있을 수 있다. 그 말로 쓴 글이 없으면 비어 있다. */
    Optional<String> text(String id, boolean korean);
}
