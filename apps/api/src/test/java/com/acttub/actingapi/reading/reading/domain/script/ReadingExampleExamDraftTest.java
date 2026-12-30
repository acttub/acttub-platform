package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * V115 의 입시 독백 예시 4편(SOMA-1382) — 미리 나눈 줄이 원문 문단을 서버 독백 문장 나누기로 끊은 것과 같은지 본다. DB 없이 마이그레이션 글을 읽는다.
 */
class ReadingExampleExamDraftTest {
    private static final Pattern ROW = Pattern.compile("'([a-z-]+)', '((?:[^']|'')*)', '((?:[^']|'')*)', (\\d+), true, 'ko',"
            + "\\s*\\$raw\\$(.*?)\\$raw\\$,\\s*\\$draft\\$(.*?)\\$draft\\$::jsonb", Pattern.DOTALL);

    @Test
    @DisplayName("V115: 4편 모두 제목이 원문 첫 줄이고, 배역 하나이며, 대본 저장 규칙을 통과한다")
    void everyExamExampleIsSavable() throws IOException {
        Map<String, ReadingExample> examples = examples();
        assertThat(examples.keySet()).containsExactly("exam-mom", "exam-saturday", "exam-speech", "exam-father");
        for (ReadingExample example : examples.values()) {
            assertThat(example.rawText().split("\n")[0]).isEqualTo(example.title());
            assertThat(example.characters()).as(example.id()).hasSize(1);
            assertThat(example.summary()).as(example.id()).endsWith(" · 입시 독백");
            assertThat(ScriptRules.check(example.draft())).as(example.id()).isNull();
            assertThat(example.draft().unnamedCast()).as(example.id()).isFalse();
            assertThat(example.preview()).hasSize(5);
        }
    }

    @Test
    @DisplayName("V115: 지문 1줄 + 대사 문단을 Monologue.sentences 로 끊은 줄과 같다")
    void monologuesMatchTheirRawText() throws IOException {
        for (ReadingExample example : examples().values()) {
            List<String> body = bodyLines(example.rawText());
            assertThat(body).as(example.id()).hasSize(2);
            assertThat(example.lines().getFirst()).isEqualTo(new ReadingExample.Line("direction", null, body.getFirst()));
            assertThat(example.lines().subList(1, example.lines().size())).as(example.id()).extracting(ReadingExample.Line::text)
                    .isEqualTo(Monologue.sentences(body.get(1)));
        }
    }

    private static List<String> bodyLines(String rawText) {
        List<String> lines = new ArrayList<>();
        String[] all = rawText.split("\n");
        for (int index = 1; index < all.length; index++) {
            if (!all[index].isBlank()) {
                lines.add(all[index].strip());
            }
        }
        return lines;
    }

    private static Map<String, ReadingExample> examples() throws IOException {
        String sql;
        try (InputStream in = ReadingExampleExamDraftTest.class.getResourceAsStream("/db/migration/V115__reading_examples_exam_monologues.sql")) {
            assertThat(in).isNotNull();
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ObjectMapper mapper = new ObjectMapper();
        Map<String, ReadingExample> examples = new LinkedHashMap<>();
        Matcher matcher = ROW.matcher(sql);
        while (matcher.find()) {
            JsonNode draft = mapper.readTree(matcher.group(6));
            List<String> characters = new ArrayList<>();
            draft.path("characters").forEach(name -> characters.add(name.stringValue(null)));
            List<ReadingExample.Line> lines = new ArrayList<>();
            draft.path("lines").forEach(line -> lines.add(new ReadingExample.Line(line.path("kind").stringValue(null),
                    line.path("character").isNull() ? null : LenientJson.intValue(line.path("character")), line.path("text").stringValue(null))));
            examples.put(matcher.group(1), new ReadingExample(matcher.group(1), matcher.group(2).replace("''", "'"),
                    matcher.group(3).replace("''", "'"), matcher.group(5), characters, lines));
        }
        return examples;
    }
}
