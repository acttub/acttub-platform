package com.acttub.actingapi.coaching.practice.app;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.app.PracticeViews.PreviousConversation;

/**
 * 회차의 <b>이전 대화</b> — 한 연습에 대화가 여럿이던 옛 자료를 보여 주는 자리다(practice.coach).
 *
 * <p>대화 표는 회차당 대화 하나이고, 옛 자료를 옮길 때 가장 최근 대화 하나만 대화 표로 갔다. 나머지는 회차 행의
 * {@code previous_conversations}(V109)에 있어 여기서 읽는다. <b>읽기만 한다</b>.
 */
public interface PreviousConversations {

    /** 가장 최근 대화를 뺀 옛 대화들, 최근 것부터. 없거나 남의 회차면 빈 목록. */
    List<PreviousConversation> of(UUID userId, UUID practiceId);
}
