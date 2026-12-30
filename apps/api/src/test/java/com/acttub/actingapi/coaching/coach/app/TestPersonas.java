package com.acttub.actingapi.coaching.coach.app;

import java.util.Optional;

/** 시험용 배정: 누구에게나 같은 id 를 주고, 그 id 의 글을 준다. 글이 {@code null} 이면 글이 없는 id 다. */
record TestPersonas(String id, String korean, String other) implements CoachPersonas {

    static final String TEXT = "[길이] 100\n[이 배우에게 맞춘 코칭]\n시험용 자문위원 글이다. 이유를 함께 말한다.";

    static TestPersonas advisor() {
        return new TestPersonas("advisor-1", TEXT, null);
    }

    /** 자문위원이 아니다. */
    static TestPersonas nobody() {
        return new TestPersonas("", null, null);
    }

    @Override
    public String assign(CoachSessionSnapshot session) {
        return id;
    }

    @Override
    public Optional<String> text(String asked, boolean inKorean) {
        return asked.equals(id) ? Optional.ofNullable(inKorean ? korean : other) : Optional.empty();
    }
}
