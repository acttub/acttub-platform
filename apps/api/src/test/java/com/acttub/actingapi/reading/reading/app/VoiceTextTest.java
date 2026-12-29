package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 앱 speakableText·speechTextOf 와 같은 글을 만든다 — 다르면 미리 만든 음성을 못 찾는다(SOMA-949). */
class VoiceTextTest {
    @Test
    void dropsDirectionsAndQuotesLikeTheApp() {
        assertThat(VoiceText.speakable("(웃으며) \"그래, 알았어.\"  [작게] 가자【속삭임】")).isEqualTo("그래, 알았어. 가자");
        assertThat(VoiceText.speakable("‘진짜’ “괜찮아”（한숨）")).isEqualTo("진짜 괜찮아");
    }

    @Test
    void dropsUnclosedBracketsLikeTheApp() {
        // 앱은 11/5(SOMA-962)부터 짝 없는 괄호 글자만 빼고 읽는다 — 서버가 다르면 재연습 줄이 저장본을 못 찾아 503이다(SOMA-1061).
        assertThat(VoiceText.speakable("(웃으며 그래, 알았어.")).isEqualTo("웃으며 그래, 알았어.");
        assertThat(VoiceText.speakable("가자】 지금")).isEqualTo("가자 지금");
        assertThat(VoiceText.speakable("(작게(웃으며) 그래) 가자 (나")).isEqualTo("그래 가자 나");
        assertThat(VoiceText.parts("[작게] 정말（ 몰라", null)).containsExactly("정말 몰라");
    }

    @Test
    void usesSpeechWhenPresentAndTextOtherwise() {
        assertThat(VoiceText.parts("원문 (지문)", null)).containsExactly("원문");
        assertThat(VoiceText.parts("원문", "  ")).containsExactly("원문");
        assertThat(VoiceText.parts("원문", "읽을 글")).containsExactly("읽을 글");
        // 말 표시가 맨 앞이 아니면 한 번에 읽는다 — 표시는 띄어쓰기로 바뀐다.
        assertThat(VoiceText.parts("x", "안녕 \u27E6en\u27E7hello")).containsExactly("안녕 hello");
    }

    @Test
    void linesStartingWithALanguageMarkAreSplitAtEachMark() {
        assertThat(VoiceText.parts("x", "\u27E6en\u27E7hello \u27E6ko\u27E7(웃으며) 안녕")).containsExactly("hello", "안녕");
        assertThat(VoiceText.parts("x", "\u27E6en\u27E7hello")).containsExactly("hello");
        // 표시 사이가 비면 세지 않고, 지문뿐인 조각은 빈 글로 자리를 지킨다 — 조각 번호가 앱과 같아야 한다.
        assertThat(VoiceText.parts("x", "\u27E6en\u27E7 \u27E6ko\u27E7(한숨)\u27E6en\u27E7bye")).containsExactly("", "bye");
        assertThat(VoiceText.parts("원문", "\u27E6en\u27E7 ")).containsExactly("원문");
    }
}
