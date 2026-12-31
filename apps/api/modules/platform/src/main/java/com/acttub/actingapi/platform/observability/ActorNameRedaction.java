package com.acttub.actingapi.platform.observability;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 텔레메트리로 나가는 글에서 배우의 이름을 가린다 (apps/api/CONTRACT.md §7-2).
 *
 * <p>코치는 배우가 저장한 프로필을 읽고 이름을 부른다. 그래서 이름은 프로필 칸뿐 아니라 코치의 답과, 그 답이 다시 실리는 대화
 * 이력에도 있다. 모델에는 그대로 보내지만, 같은 글을 바깥 수탁사(Langfuse)에 기록할 때는 <b>이름만</b> 가린다 — 탈퇴는 이름을 지체
 * 없이 파기하는데, 거기 남은 기록은 서버가 지울 수 없다. 성별·만 나이·방향·경력·목표는 남긴다: 이름 없이는 사람을 가리키지 못하고,
 * 기록을 읽는 사람이 입력의 맥락을 알 수 있어야 한다.
 */
public final class ActorNameRedaction {

    /** 이름이 있던 자리에 싣는다. */
    public static final String MASK = "[redacted]";

    private ActorNameRedaction() {
    }

    /**
     * 글에 나온 이름을 모두 가린다. 이름과 같은 글자의 보통 낱말도 함께 가려질 수 있다. 로마자 이름은 낱말 하나일 때만, 한 글자 이름은
     * 호칭이 붙거나 홀로 선 때만 가린다 — 그러지 않으면 기록을 읽을 수 없다.
     *
     * @param name 가릴 이름. 없으면(프로필을 싣지 않은 호출) 받은 글 그대로다
     */
    public static String mask(String text, String name) {
        if (text == null || name == null || name.isBlank()) {
            return text;
        }
        String literal = Pattern.quote(name.strip());
        String word = name.strip().codePointCount(0, name.strip().length()) == 1
                ? "(?<![\\p{L}\\p{N}])" + literal + "(?=\\s?(?:님|씨)|[^\\p{L}\\p{N}]|$)"
                : "(?<![A-Za-z0-9])" + literal + "(?![A-Za-z0-9])";
        return Pattern.compile(word, Pattern.CASE_INSENSITIVE).matcher(text).replaceAll(Matcher.quoteReplacement(MASK));
    }
}
