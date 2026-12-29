package com.acttub.actingapi.reading.reading.app;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.reading.reading.domain.BracketedText;

/**
 * 앱이 고품질 목소리로 요청하는 글을 서버에서 똑같이 만든다(SOMA-949). 캐시 열쇠가 글로 정해지므로 한 글자만 달라도 미리 만든
 * 음성을 못 찾는다. 앱의 {@code speechParts}·{@code speechTextOf}(lib/reading/line-language.ts)와 {@code speakableText}
 * (lib/reading/tts/speakable.ts)를 옮겼다 — 앱을 고치면 여기도 고친다.
 */
public final class VoiceText {
    private static final Pattern PART_MARK = Pattern.compile("\u27E6([a-z]{2})\u27E7");
    private static final Pattern LONE_BRACKETS = Pattern.compile("[(（\\[【)）\\]】]");
    private static final Pattern QUOTES = Pattern.compile("[\"“”'‘’]");
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private VoiceText() {}

    /**
     * 그 줄을 읽을 때 앱이 보내는 글들. 보통은 한 조각이고, 말 표시(⟦en⟧)로 시작하는 줄은 표시마다 나눈다. 소리 낼 글자가 없는
     * 조각은 빈 글이다.
     */
    public static List<String> parts(String text, String speech) {
        String raw = speech == null ? "" : speech.trim();
        List<String> parts = new ArrayList<>();
        Matcher mark = PART_MARK.matcher(raw);
        if (mark.lookingAt()) {
            int from = mark.end();
            while (mark.find()) {
                addPart(parts, raw.substring(from, mark.start()));
                from = mark.end();
            }
            addPart(parts, raw.substring(from));
        }
        if (!parts.isEmpty()) return parts;
        String joined = SPACES.matcher(PART_MARK.matcher(raw).replaceAll(" ")).replaceAll(" ").trim();
        return List.of(speakable(joined.isEmpty() ? (text == null ? "" : text) : joined));
    }

    /** 표시 사이가 빈 조각은 앱도 세지 않는다. */
    private static void addPart(List<String> parts, String part) {
        if (!part.isBlank()) parts.add(speakable(part));
    }

    /** 괄호 지문·따옴표를 뺀 본문(앱 speakableText). 닫히지 않은 괄호는 괄호 글자만 뺀다(앱 SOMA-962). */
    public static String speakable(String text) {
        String noBrackets = LONE_BRACKETS.matcher(BracketedText.replace(text, " ")).replaceAll(" ");
        String noQuotes = QUOTES.matcher(noBrackets).replaceAll("");
        return SPACES.matcher(noQuotes).replaceAll(" ").trim();
    }
}
