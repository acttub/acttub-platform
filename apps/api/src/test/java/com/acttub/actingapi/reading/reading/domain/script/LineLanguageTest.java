package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LineLanguageTest {

    @Test
    @DisplayName("한글이 아닌 글자가 셋 이상인 대사만 말을 정한다 — 괄호 안 지시는 세지 않는다")
    void onlyLinesWithForeignLettersCount() {
        assertThat(LineLanguage.hasForeign("여기 있을 줄 알았어.")).isFalse();
        assertThat(LineLanguage.hasForeign("OK, 알았어.")).isFalse();
        assertThat(LineLanguage.hasForeign("알았어. (Sir 에게)")).isFalse();
        assertThat(LineLanguage.hasForeign("3anni ana? 안니 아나?")).isTrue();
        assertThat(LineLanguage.hasForeign("السلام عليكم")).isTrue();
        assertThat(LineLanguage.hasForeign("ありがとう")).isTrue();
        assertThat(LineLanguage.hasForeign(null)).isFalse();
    }

    @Test
    @DisplayName("대본에 붙이면 답이 있는 줄만 바뀐다")
    void attachesToDraft() {
        ScriptDraft draft = new ScriptDraft("Kiss", "raw", "paste", List.of("여자"), List.of(
                new ScriptDraft.Line(1, "dialogue", 0, "안녕"),
                new ScriptDraft.Line(2, "dialogue", 0, "3anni ana? 안니 아나?")));
        ScriptDraft next = draft.withLanguages(Map.of(2, new LineLanguage.Result("ar", "عني أنا؟")));
        assertThat(next.lines().get(0)).isEqualTo(new ScriptDraft.Line(1, "dialogue", 0, "안녕"));
        assertThat(next.lines().get(1)).isEqualTo(new ScriptDraft.Line(2, "dialogue", 0, "3anni ana? 안니 아나?", "ar", "عني أنا؟"));
        assertThat(draft.withLanguages(Map.of())).isSameAs(draft);
    }
}
