package com.acttub.actingapi.coaching.coach.domain;

/**
 * 대화 하나의 코치 응답 상한. 응답 수는 시작 응답을 포함한 코치 응답 수다. 무료 코칭(SOMA-1131)이면 무료 상한을 씌운다.
 *
 * <p>상한을 쓰는 셈은 자리마다 다르다. 이번 응답에서 닫기, 상한 바로 앞의 정리, 다시 열기 막기, 목적별 코칭의 정리, 화면에
 * 보낼 상한이 저마다 상한에서 1·2를 빼거나 응답 수에 1을 더한다. 뜻이 달라 하나로 합치지 않고 셈마다 메서드를 둔다.
 *
 * @param standard 기본 상한
 * @param freeCap 무료 상한(시작 응답 포함). 없으면 0
 */
public record ReplyBudget(int standard, int freeCap) {
    /** 신형 갈래(three_layers_v1)의 코치 응답 상한. */
    public static final int THREE_LAYERS = 24;
    /** 목적별 코칭은 이 수의 응답에서 정리하고 닫는다. */
    public static final int PURPOSE = 9;

    /** 신형 갈래의 상한에 무료 상한을 씌운다. 무료 상한이 없으면 0. */
    public static ReplyBudget threeLayers(int freeCap) {
        return new ReplyBudget(THREE_LAYERS, freeCap);
    }

    /**
     * 무료 코칭에서 배우가 답할 수 있는 수를 코치 응답 상한으로 바꾼다. 첫 코치 응답 뒤에 배우가 답하므로 하나 더한다.
     * 0 이하면 상한이 없다(0).
     */
    public static int freeCapOf(int actorAnswers) {
        return actorAnswers <= 0 ? 0 : actorAnswers + 1;
    }

    /** 무료 상한을 씌운 상한. 무료 상한이 없거나 기본 상한보다 크면 기본 상한 그대로다. */
    public int last() {
        return freeCap > 0 ? Math.min(standard, freeCap) : standard;
    }

    /** 무료 상한이 기본 상한보다 먼저 걸리는가. */
    public boolean freeCapped() {
        return last() < standard;
    }

    /** {@code reply}번째 응답(시작 포함)이 상한을 채운다. */
    public boolean filledBy(int reply) {
        return reply >= last();
    }

    /** {@code reply}번째 응답이 상한 바로 앞이거나 그 뒤다. 연습 루프는 여기서 정리한다. */
    public boolean wrapsAt(int reply) {
        return reply >= last() - 1;
    }

    /** 지금까지 코치 응답이 {@code coachReplies}번이면 이번 응답이 상한을 채운다. 서버가 이번 응답에서 닫는다. */
    public boolean closesAfter(int coachReplies) {
        return coachReplies >= last() - 1;
    }

    /**
     * 닫힌 대화를 다시 열 수 없는가. 상한까지 두 번이 안 남았거나, 무료 상한으로 닫혔다.
     *
     * @param closedAtLimit 상한 사유로 닫혔는지
     */
    public boolean blocksResume(int coachReplies, boolean closedAtLimit) {
        return coachReplies >= last() - 2 || freeCap > 0 && closedAtLimit;
    }

    /**
     * 목적별 코칭이 이번 응답에서 정리하는가. 무료 상한은 {@link #PURPOSE}보다 작을 때만 걸리고 다시 연 대화도 처음부터 센다 —
     * 무료 한 번의 답 수를 넘기지 않는다. 기본 상한은 다시 연 시점부터 센다(SOMA-782).
     *
     * @param replies 지금까지의 코치 응답 수
     * @param resumedAt 다시 연 시점의 코치 응답 수. 다시 열지 않았으면 음수
     */
    public boolean purposeWraps(int replies, int resumedAt) {
        boolean freeWrap = freeCap > 0 && freeCap < PURPOSE && replies >= freeCap - 1;
        int counted = resumedAt >= 0 ? Math.max(0, replies - resumedAt) : replies;
        return freeWrap || counted >= PURPOSE - 1;
    }

    /** 목적별 코칭의 화면 상한: {@link #PURPOSE}에 다시 연 시점을 더한 값을 상한 안에서. */
    public int purposeShown(int resumedAt) {
        return Math.min(last(), PURPOSE + Math.max(0, resumedAt));
    }

    /** 다음 배우 말에서 닫히는 연습 루프의 화면 상한: 코치 응답 수 + 1을 상한 안에서. 앱이 "다음 답으로 마무리"를 띄운다. */
    public int closingShown(int coachReplies) {
        return Math.min(last(), coachReplies + 1);
    }
}
