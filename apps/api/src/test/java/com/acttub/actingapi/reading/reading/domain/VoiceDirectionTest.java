package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.reading.reading.app.WavPcm;
import org.junit.jupiter.api.Test;

/** 상대역 말투 태그의 규칙(SOMA-1231). */
class VoiceDirectionTest {

    @Test
    void promptPutsTheTagInBracketsBeforeTheLine() {
        assertThat(VoiceDirection.prompt(VoiceDirection.NEUTRAL_TAG, "가지 마.")).isEqualTo("[calm, even, neutral tone] 가지 마.");
        assertThat(VoiceDirection.prompt(null, "가지 마.")).isEqualTo("가지 마.");
    }

    @Test
    void cleanTagKeepsShortEnglishToneWords() {
        assertThat(VoiceDirection.cleanTag(" [Warm, teasing] ")).isEqualTo("warm, teasing");
        assertThat(VoiceDirection.cleanTag("\"quiet, a little hurt.\"")).isEqualTo("quiet, a little hurt");
        assertThat(VoiceDirection.cleanTag("plain, matter-of-fact")).isEqualTo("plain, matter-of-fact");
        assertThat(VoiceDirection.cleanTag("one two three four five six")).isEqualTo("one two three four five six");
    }

    @Test
    void cleanTagDropsWhatCouldBeReadAloudOrIsNotATag() {
        assertThat(VoiceDirection.cleanTag("one two three four five six seven")).isNull();
        assertThat(VoiceDirection.cleanTag("조용하게")).isNull();
        assertThat(VoiceDirection.cleanTag("sad: \"don't go\"")).isNull();
        assertThat(VoiceDirection.cleanTag("angry 2")).isNull();
        assertThat(VoiceDirection.cleanTag("")).isNull();
        assertThat(VoiceDirection.cleanTag(null)).isNull();
        assertThat(VoiceDirection.cleanTag("a".repeat(VoiceDirection.TAG_MAX_CHARS + 1))).isNull();
    }

    @Test
    void expectedLengthUsesKoreanOrEnglishRate() {
        // 한국어 10자(공백 뺌) = 2초 × 1.3 + 1초.
        assertThat(VoiceDirection.maxSeconds("가나다라마 바사아자차")).isEqualTo(10 / 5.0 * 1.3 + 1.0);
        // 영어 14자 = 1초 × 1.3 + 1초.
        assertThat(VoiceDirection.maxSeconds("abcdefg hijklmn")).isEqualTo(14 / 14.0 * 1.3 + 1.0);
        assertThat(VoiceDirection.tooLong("네.", 1.4)).isFalse();
        assertThat(VoiceDirection.tooLong("네.", 3.0)).isTrue();
    }

    @Test
    void wavLengthIsMeasuredFromThePcm() {
        assertThat(WavPcm.seconds(new byte[48_000])).isEqualTo(1.0);
        assertThat(WavPcm.seconds(WavPcm.wrap(new byte[24_000]))).isEqualTo(0.5);
    }
}
