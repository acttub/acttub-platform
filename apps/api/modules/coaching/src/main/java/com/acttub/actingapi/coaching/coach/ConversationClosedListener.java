package com.acttub.actingapi.coaching.coach;

import java.util.UUID;

/**
 * 대화 종료를 배우 기억과 초대 보상에 알린다. 기억 갱신이나 보상 지급 조건은 각 기능이 판정한다.
 *
 * <p>배우 기억이 이미 코치의 {@link CoachMemory}를 참조한다. 두 기능 사이의 순환을 피하려고
 * 알리는 코치가 포트를 두고 듣는 기능이 구현한다(ADR-019). 알림 실패로 대화를 되돌리지 않는다.
 */
public interface ConversationClosedListener {

    /**
     * @param practiceId 닫힌 대화의 회차. 노트를 만들지 않은 종료(기존 갈래의 짧은 대화)도 부른다 —
     *        무엇이 확인 연습인지는 듣는 쪽이 노트로 판정한다
     */
    void onConversationClosed(UUID userId, UUID practiceId);

    /**
     * 여럿에게 차례로 알린다(SOMA-865: 배우 기억과 친구 초대). 하나가 실패해도 나머지는 받고, 실패는 모아 마지막에 던진다 —
     * 하나뿐일 때와 같은 것이 밖으로 나간다. 없으면 null 이다.
     */
    static ConversationClosedListener all(java.util.List<ConversationClosedListener> listeners) {
        if (listeners == null || listeners.isEmpty()) return null;
        if (listeners.size() == 1) return listeners.getFirst();
        var each = java.util.List.copyOf(listeners);
        return (userId, practiceId) -> {
            RuntimeException first = null;
            for (ConversationClosedListener listener : each) {
                try {
                    listener.onConversationClosed(userId, practiceId);
                } catch (RuntimeException failure) {
                    if (first == null) first = failure;
                    else first.addSuppressed(failure);
                }
            }
            if (first != null) throw first;
        };
    }
}
