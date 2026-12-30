package com.acttub.actingapi.coaching.memory.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 기억 값이 다음 연습에 가져갈 내용인지 본다(SOMA-795). 누구의 말인지는 기억을 뽑는 모델이 칸마다 적는 출처로 가리고, 여기서는
 * 낱말 하나로 뜻을 짐작하지 않는다. "화면에서 시선이 떨어진다"처럼 배우에 대한 말도 같은 낱말을 쓰기 때문이다. 길이와, 운영
 * 기억에 실제로 쌓였던 좁은 꼴("…지점을 골랐다", "없음")만 막는다.
 */
public final class MeaningfulMemoryValue {

    /**
     * 이보다 짧으면 다음 연습에 가져갈 내용이 없다고 본다(공백·부호 제외 글자 수). 1~2자("합격", "네")만 막는다 — 5자로 두면
     * "복수하기"·"사과받기" 같은 네 글자 인물 목표까지 버린다.
     */
    static final int MIN_LETTERS = 3;

    /** 화면에서 고른 항목을 옮긴 것. */
    private static final Pattern SELECTION = Pattern.compile(
            "(지점|항목|선택지)(을|를)\\s*(골랐|선택했)|고른\\s*(막히는\\s*)?(지점|항목)");

    /** 없다는 말을 값으로 적은 것. 칸을 빼야 할 자리다. */
    private static final Pattern ABSENCE = Pattern.compile(
            "(?:^\\s*(없음|없다|없습니다|미정|해당\\s*없|알\\s*수\\s*없))|(?:(특정|확인|언급)되지\\s*않(음|았음|았다|는다)[.\\s]*$)");

    private MeaningfulMemoryValue() {
    }

    /**
     * @return 버릴 이유. 쓸 만하면 비어 있다
     */
    public static Optional<String> problem(String value) {
        if (value == null) return Optional.of("빈 값");
        String letters = value.replaceAll("[\\s\\p{Punct}“”‘’「」·…]", "");
        if (letters.codePointCount(0, letters.length()) < MIN_LETTERS) return Optional.of("너무 짧음");
        if (ABSENCE.matcher(value).find()) return Optional.of("없다는 말");
        if (SELECTION.matcher(value).find()) return Optional.of("화면 선택을 설명함");
        return Optional.empty();
    }
}
