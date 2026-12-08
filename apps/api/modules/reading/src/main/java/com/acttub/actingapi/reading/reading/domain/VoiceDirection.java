package com.acttub.actingapi.reading.reading.domain;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 상대역 말투(reading.cloud-voice 「상대역 말투」, SOMA-1231). 고품질 목소리(Gemini TTS)에 대사와 함께 보내는 짧은 영어 태그의 규칙.
 *
 * <p>2026-12-08 실측(gemini-3.8-flash-tts): 한국어 문장 지시(「다음 대사를 ~처럼 말하세요」)는 지시문까지 소리로 읽었다.
 * {@code [짧은 영어 태그] 대사} 꼴은 대체로 대사만 읽었으나 12줄 중 1줄은 태그를 소리로 읽었다 — 그래서 만든 소리의 길이를 보고
 * 너무 길면 다시 만든다({@link #tooLong}).
 */
public final class VoiceDirection {
    /** 담담하게 — 기본. 모든 줄에 {@link #NEUTRAL_TAG} 를 붙인다. */
    public static final String NEUTRAL = "neutral";
    /** 장면에 맞게 — 줄마다 지문과 앞뒤 대사로 텍스트 모델이 만든 태그. */
    public static final String SCENE = "scene";
    public static final List<String> TONES = List.of(NEUTRAL, SCENE);

    /** 담담하게의 태그(괄호 안). */
    public static final String NEUTRAL_TAG = "calm, even, neutral tone";
    /** 장면 태그의 낱말 수 상한. 길수록 태그를 소리로 읽을 위험이 커진다. */
    public static final int TAG_MAX_WORDS = 6;
    /** 장면 태그의 글자 수 상한(괄호 빼고). 표의 CHECK(80) 안이다. */
    public static final int TAG_MAX_CHARS = 60;

    /*
     * 길이 안전장치. 기대 길이 = 공백 뺀 글자 수 ÷ 초당 글자. 초당 글자는 대사 같이 만들기(CocreateRules)의 추정과 같은 값이다 — 한국어
     * 5자, 영어 14자. 실제 Gemini 낭독은 대개 이보다 빨라서 기대 길이는 넉넉한 쪽이다. 상한 = 기대 × 1.3 + 1.0초: 1.3배는 장면 태그
     * (「quiet, hesitant」 등)로 느려지는 몫, 1.0초는 앞뒤 무음과 아주 짧은 줄(「네.」)의 몫이다. 태그를 읽으면 영어 3~6낱말이라
     * 대략 1.5~3초가 늘어, 짧은 줄은 거의 잡히고 긴 줄(40자 넘게)은 잡히지 않을 수 있다. 실측 없이 정한 값이므로 운영 로그의
     * 재시도 비율을 보고 고친다.
     */
    public static final double KOREAN_CHARS_PER_SECOND = 5.0;
    public static final double ENGLISH_CHARS_PER_SECOND = 14.0;
    public static final double SLACK_RATIO = 1.3;
    public static final double SLACK_SECONDS = 1.0;

    private static final Pattern HANGUL = Pattern.compile("[가-힣ㄱ-ㅎㅏ-ㅣ]");
    private static final Pattern WRAPPING = Pattern.compile("(?:^[\\s\\[(\"'“‘]+)|(?:[\\s\\])\"'”’.]+$)");
    private static final Pattern ALLOWED = Pattern.compile("[a-z][a-z ,'-]*");
    private static final Pattern WORD_BREAKS = Pattern.compile("[\\s,]+");

    private VoiceDirection() {
    }

    /** 아는 말투 값인가. */
    public static boolean known(String tone) {
        return TONES.contains(tone);
    }

    /** Gemini 에 보낼 글 — 태그가 없으면 대사 그대로. */
    public static String prompt(String tag, String text) {
        return tag == null ? text : "[" + tag + "] " + text;
    }

    /**
     * 모델이 준 태그를 다듬는다. 괄호·따옴표를 걷고 소문자로 바꾼 뒤, 영어 소문자·띄어쓰기·쉼표·아포스트로피·붙임표만 있고
     * {@link #TAG_MAX_WORDS}낱말·{@link #TAG_MAX_CHARS}자 이하면 그 태그, 아니면 {@code null}(쓰지 않는다).
     */
    public static String cleanTag(String raw) {
        if (raw == null) return null;
        String tag = WRAPPING.matcher(raw.strip()).replaceAll("").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
        if (tag.isEmpty() || tag.length() > TAG_MAX_CHARS || !ALLOWED.matcher(tag).matches()) return null;
        long words = WORD_BREAKS.splitAsStream(tag).filter(word -> !word.isEmpty()).count();
        return words >= 1 && words <= TAG_MAX_WORDS ? tag : null;
    }

    /** 이 글을 읽은 소리로 기대하는 최대 길이(초). */
    public static double maxSeconds(String text) {
        String spoken = text == null ? "" : text.replaceAll("\\s+", "");
        double rate = HANGUL.matcher(spoken).find() ? KOREAN_CHARS_PER_SECOND : ENGLISH_CHARS_PER_SECOND;
        return spoken.length() / rate * SLACK_RATIO + SLACK_SECONDS;
    }

    /** 만든 소리가 글에 비해 너무 긴가 — 태그를 소리로 읽었을 수 있다. */
    public static boolean tooLong(String text, double seconds) {
        return seconds > maxSeconds(text);
    }
}
