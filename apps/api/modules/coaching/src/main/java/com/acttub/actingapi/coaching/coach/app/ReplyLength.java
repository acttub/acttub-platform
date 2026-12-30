package com.acttub.actingapi.coaching.coach.app;

import java.util.regex.Pattern;

/**
 * 코치 말의 길이(공백 포함 글자 수). 지시문에 적힌 「N자 안쪽」이 정본이고 서버는 그 수를 읽어 쓴다. 숫자를 자바에 따로 두면
 * 지시대로 쓴 답을 서버가 다시 줄인다.
 *
 * @param target 지시문이 시킨 길이. 줄이기도 여기에 맞춘다
 * @param limit 이보다 길면 줄이기를 부른다. 조금 넘은 말은 다시 쓰지 않는다
 */
record ReplyLength(int target, int limit) {

    /** 할 일이 더 길게 쓰라고 하지 않은 말. 앱이 코치 말을 아주 큰 글씨로 보여 50자면 화면이 꽉 찬다. */
    static final ReplyLength SHORT = new ReplyLength(50, 60);

    private static final Pattern CHARACTERS = Pattern.compile("(\\d+)자 안쪽");

    /** 이 지시문이 시킨 길이. 버튼 글자 수 같은 작은 수도 함께 적혀 있어 가장 큰 것을 쓴다. 짧은 말의 상한 안이면 {@link #SHORT} 다. */
    static ReplyLength in(String prompt) {
        int target = CHARACTERS.matcher(prompt).results().mapToInt(found -> Integer.parseInt(found.group(1))).max().orElse(0);
        return target <= SHORT.limit ? SHORT : new ReplyLength(target, target * SHORT.limit / SHORT.target);
    }

    ReplyLength longer(ReplyLength other) {
        return other.limit > limit ? other : this;
    }
}
