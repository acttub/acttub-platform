package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScriptRulesTest {

    @Test
    @DisplayName("reading.script: 줄 수·배역 수·이름 길이는 한도까지 저장되고 하나만 넘어도 거절한다")
    void sizeLimits() {
        assertThat(ScriptRules.check(draft(names(ScriptRules.CHARACTERS_MAX)))).isNull();
        assertThat(ScriptRules.check(draft(names(ScriptRules.CHARACTERS_MAX + 1)))).isEqualTo(ScriptRules.Rejection.TOO_LONG);
        assertThat(ScriptRules.check(draft(List.of("가".repeat(ScriptRules.NAME_MAX))))).isNull();
        assertThat(ScriptRules.check(draft(List.of("가".repeat(ScriptRules.NAME_MAX + 1))))).isEqualTo(ScriptRules.Rejection.INVALID_CHARACTERS);
        assertThat(ScriptRules.check(draft(List.of("니나"), lines(ScriptRules.LINES_MAX)))).isNull();
        assertThat(ScriptRules.check(draft(List.of("니나"), lines(ScriptRules.LINES_MAX + 1)))).isEqualTo(ScriptRules.Rejection.TOO_LONG);
    }

    @Test
    @DisplayName("reading.script: 원문의 줄 수는 빈 줄을 빼고 센다")
    void rawTextSize() {
        assertThat(ScriptRules.tooLong("가\n\n \n".repeat(ScriptRules.LINES_MAX))).isFalse();
        assertThat(ScriptRules.tooLong("가\n".repeat(ScriptRules.LINES_MAX + 1))).isTrue();
        assertThat(ScriptRules.tooLong("가".repeat(ScriptRules.TEXT_MAX))).isFalse();
        assertThat(ScriptRules.tooLong("가".repeat(ScriptRules.TEXT_MAX + 1))).isTrue();
    }

    @Test
    @DisplayName("reading.script: 한도보다 큰 옛 대본도 더 커지지 않는 고치기는 된다")
    void oldLargeScriptsCanShrink() {
        ScriptRules.Size old = new ScriptRules.Size(ScriptRules.LINES_MAX + 5, ScriptRules.TEXT_MAX + 5);
        assertThat(old.growsTooLong(new ScriptRules.Size(old.lines(), old.chars() - 1))).isFalse();
        assertThat(old.growsTooLong(new ScriptRules.Size(old.lines(), old.chars()))).isFalse();
        assertThat(old.growsTooLong(new ScriptRules.Size(old.lines(), old.chars() + 1))).isTrue();
        assertThat(old.growsTooLong(new ScriptRules.Size(old.lines() + 1, old.chars()))).isTrue();
        ScriptRules.Size full = new ScriptRules.Size(ScriptRules.LINES_MAX - 1, ScriptRules.TEXT_MAX - 1);
        assertThat(full.growsTooLong(new ScriptRules.Size(ScriptRules.LINES_MAX, ScriptRules.TEXT_MAX))).isFalse();
    }

    private static ScriptDraft draft(List<String> names) {
        return draft(names, List.of());
    }

    private static ScriptDraft draft(List<String> names, List<ScriptDraft.Line> lines) {
        return new ScriptDraft("제목", "원문", "paste", names, lines);
    }

    private static List<String> names(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(n -> "배역" + n).toList();
    }

    private static List<ScriptDraft.Line> lines(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(n -> new ScriptDraft.Line(n, "direction", null, "글")).toList();
    }
}
