package com.acttub.actingapi.coaching.coach.app;

import java.util.UUID;

/** 배우 말 하나에 답하는 코치. 대화를 저장하는 쪽({@link ConversationService})은 코치를 이것으로만 안다. */
@FunctionalInterface
public interface Coach {

    /**
     * @param actorText 배우가 방금 한 말. 대화를 여는 첫 답이면 {@code null}
     * @param stream 답을 쓰는 대로 받을 곳. 다 쓴 뒤 한 번에 받으면 {@code null}
     */
    CoachResult turn(CoachSessionSnapshot session, String actorText, UUID operationId, CoachStream stream);
}
