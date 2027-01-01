package com.acttub.actingapi.coaching.coach;

/** @param status {@code continue}, 또는 이 답으로 대화가 닫히면 {@code complete} */
record CoachReply(String message, String status) {
}
