package com.acttub.actingapi.coaching.coach.domain;

/** 코치 세션의 저장 단위인 공개 가능한 전체 turn 값. */
public record CoachTurnSnapshot(String role, String text) {
    /** 코치가 한 말인가. 코치 턴의 role 은 {@code "ai"} 다. */
    public boolean byCoach() {
        return "ai".equals(role);
    }
}
