package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class VoiceChunksTest {

    @Test
    void chunksBreakAtSentenceThenSpaceThenHardLimit() {
        assertThat(VoiceChunks.split("짧은 줄.")).containsExactly("짧은 줄.");
        String words = ("가".repeat(99) + " ").repeat(8).trim();
        assertThat(VoiceChunks.split(words)).allSatisfy(part -> assertThat(part).hasSizeLessThanOrEqualTo(VoiceChunks.CHARS).doesNotStartWith(" ").doesNotEndWith(" "));
        assertThat(String.join(" ", VoiceChunks.split(words))).isEqualTo(words);
        assertThat(VoiceChunks.split("가".repeat(500))).extracting(String::length).containsExactly(200, 200, 100);
        assertThat(VoiceChunks.split("가".repeat(199) + "😀" + "나")).allSatisfy(part -> assertThat(Character.isHighSurrogate(part.charAt(part.length() - 1))).isFalse());
    }

    @Test
    void piecesAreMadeAtTheSameTimeAndComeBackInOrder() {
        CountDownLatch allStarted = new CountDownLatch(3);
        List<String> made = VoiceChunks.each(("가".repeat(199) + ".").repeat(3), part -> {
            allStarted.countDown();
            try {
                assertThat(allStarted.await(5, TimeUnit.SECONDS)).as("세 조각이 함께 돈다").isTrue();
            } catch (InterruptedException error) {
                throw new IllegalStateException(error);
            }
            return part.length() + "자";
        });
        assertThat(made).containsExactly("200자", "200자", "200자");
    }

    @Test
    void aFailingPieceFailsTheLineWithItsOwnError() {
        IllegalArgumentException failure = new IllegalArgumentException("piece failed");
        assertThatThrownBy(() -> VoiceChunks.each("가".repeat(400), part -> { throw failure; })).isSameAs(failure);
    }
}
