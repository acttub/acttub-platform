package com.acttub.actingapi.reading.reading.domain.script;

import java.util.Set;

import com.acttub.actingapi.reading.reading.domain.BracketedText;

/**
 * 대사 줄의 말 (reading.script 「줄별 말」, SOMA-751).
 *
 * <p>리딩의 상대역 목소리와 받아쓰기는 줄마다 말을 정한다. 한국어 대본 안에 아랍어·영어 대사가 섞인 대본이 있어서
 * 대본 하나에 말 하나로는 모자라다. 한글 말고 다른 글자가 든 대사만 {@link RuleLanguage} 가 말과 소리 낼 글을 정한다. 한국어 줄은
 * 두 칸 모두 비워 둔다 — 한국어 목소리가 줄 글을 그대로 읽는다.
 */
public final class LineLanguage {

    /** 앱 목소리(Supertonic 3)가 읽는 말(한국어 포함). */
    public static final Set<String> SUPPORTED = Set.of(
            "ko", "en", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it",
            "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi");

    public static final String KOREAN = "ko";

    /** 한글이 아닌 글자가 이만큼 있어야 말을 정한다. "OK" 하나 같은 줄은 한국어 줄로 둔다. */
    static final int FOREIGN_LETTERS = 3;

    private LineLanguage() {
    }

    /** 말을 정할 줄인가 — 괄호 지시를 뺀 글에 한글이 아닌 글자가 {@link #FOREIGN_LETTERS} 개 이상이다. */
    public static boolean hasForeign(String text) {
        if (text == null) {
            return false;
        }
        String body = BracketedText.replacePairs(text, " ", "()[]");
        int foreign = 0;
        for (int i = 0; i < body.length(); ) {
            int c = body.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isLetter(c) && Character.UnicodeScript.of(c) != Character.UnicodeScript.HANGUL) {
                foreign++;
                if (foreign >= FOREIGN_LETTERS) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 한 줄의 말과 소리 낼 글. 한국어면 {@code speech} 는 {@code null} 이다. */
    public record Result(String lang, String speech) {
    }

    /**
     * 한 줄에 서로 다른 말이 이어질 때(예: 「고맙습니다. shukran ktir.」) 소리 낼 글은 조각마다 이 표시를 앞에 붙여 잇는다 —
     * {@code ⟦ko⟧고맙습니다. ⟦ar⟧شكراً كتير.} 앱은 조각마다 그 말로 읽고, 서버의 대조는 표시를 지우고 견준다.
     */
    public static final String MARK_OPEN = "\u27E6";
    public static final String MARK_CLOSE = "\u27E7";
}
