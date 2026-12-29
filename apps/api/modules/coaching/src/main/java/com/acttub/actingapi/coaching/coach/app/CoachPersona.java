package com.acttub.actingapi.coaching.coach.app;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 이 대화의 코치 지시문 끝에 덧붙는 개인 글. 자문위원이면 서버 폴더의 글(SOMA-622), 자문위원 글이 없는 배우면 기억 갱신이 쓴
 * 맞춤 코칭(SOMA-795)이다.
 *
 * @param id 대화 상태에 남는 이름. 개인 글이 없는 배우면 빈 문자열
 * @param file 길이 줄까지 든 글. 이 대화의 말로 쓴 글이 없으면 빈 문자열
 */
record CoachPersona(String id, String file) {

    static final CoachPersona NONE = new CoachPersona("", "");

    /** 맞춤 코칭을 받은 대화의 id. */
    static final String ACTOR_PROFILE = "actor-profile";

    private static final int PROFILE_MIN_REPLY = 60;
    private static final int PROFILE_MAX_REPLY = 160;

    private static final Pattern LENGTH_LINE = Pattern.compile("\\A\\[(?:길이|length)\\]\\s*(\\d{2,3})\\s*\\R?");

    /** 맞춤 코칭은 한국어로 쓰므로 한국어 대화에만 붙는다. */
    static CoachPersona ofProfile(ActorCoaching coaching, boolean korean) {
        return new CoachPersona(ACTOR_PROFILE, coaching == null || !korean ? "" : coaching.personaText());
    }

    boolean isEmpty() {
        return id.isEmpty();
    }

    /** 지시문에 붙일 글. 길이 줄은 뗀다. */
    String text() {
        return LENGTH_LINE.matcher(file).replaceFirst("").strip();
    }

    /**
     * 이 글이 정한 코치 말의 길이. 길이 줄이 없으면 공용 길이다. 맞춤 코칭의 길이 줄은 모델이 정한 값이라
     * {@link #PROFILE_MIN_REPLY}~{@link #PROFILE_MAX_REPLY} 안으로 묶는다.
     */
    ReplyLength replyLength() {
        return lengthLine().map(length -> ACTOR_PROFILE.equals(id) ? Math.clamp(length, PROFILE_MIN_REPLY, PROFILE_MAX_REPLY) : length)
                .map(limit -> new ReplyLength(limit - 10, limit)).orElse(ReplyLength.SHORT);
    }

    /** 줄이기가 말투를 공용 코치 쪽으로 되돌리지 않게 하는 줄. */
    String shortenNote() {
        return text().isEmpty() ? "" : "\n- 이유를 말하는 한 문장은 지우지 않는다. 말투는 원래 말의 말투를 그대로 둔다.";
    }

    private Optional<Integer> lengthLine() {
        Matcher line = LENGTH_LINE.matcher(file);
        return line.find() ? Optional.of(Integer.parseInt(line.group(1))) : Optional.empty();
    }
}
