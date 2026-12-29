package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

/** 예시는 앱 {@code apps/mobile/tests/reading-word-diff.test.mjs} 와 함께 읽는 {@code reading/word-diff-cases.json} 에 있다. */
class WordDiffTest {

    record Case(String name, String target, String said, List<String> differs) {
        @Override
        public String toString() {
            return name;
        }
    }

    static List<Case> cases() throws IOException {
        try (InputStream in = WordDiffTest.class.getResourceAsStream("/reading/word-diff-cases.json")) {
            return List.of(new ObjectMapper().readValue(in, Case[].class));
        }
    }

    private static List<String> marked(String target, String said) {
        return WordDiff.diff(target, said).stream().filter(WordDiff.Word::differs).map(WordDiff.Word::text).toList();
    }

    @ParameterizedTest(name = "reading.session: {0}")
    @MethodSource("cases")
    void marksTheSameWordsAsTheApp(Case example) {
        assertThat(marked(example.target(), example.said())).isEqualTo(example.differs());
    }

    @Test
    @DisplayName("reading.session: 원문 어절을 순서대로 모두 돌려준다")
    void returnsEveryWordInOrder() {
        assertThat(WordDiff.diff("그럼 다 달라져.", "그럼 다 바뀌어")).containsExactly(
                new WordDiff.Word("그럼", false), new WordDiff.Word("다", false), new WordDiff.Word("달라져.", true));
    }

    @Test
    @DisplayName("reading.session: 1,000자를 넘으면 비교하지 않고 표시 없이 원문 어절만 준다. 공백은 JavaScript 처럼 전각 공백으로도 나눈다")
    void plainBeyondTheLimitAndSplitsOnJavaScriptWhitespace() {
        assertThat(marked("가 ".repeat(1001), "")).isEmpty();
        assertThat(marked("가 ".repeat(1000), "")).hasSize(1000);
        assertThat(WordDiff.diff("그럼　다", "그럼")).containsExactly(
                new WordDiff.Word("그럼", false), new WordDiff.Word("다", true));
    }
}
