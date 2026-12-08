package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.reading.reading.app.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.ScriptView;
import com.acttub.actingapi.reading.reading.app.VoiceDirections.Direction;
import com.acttub.actingapi.reading.reading.app.VoiceTagRepository.LineTone;
import com.acttub.actingapi.reading.reading.app.VoiceTagRepository.StoredTag;
import com.acttub.actingapi.reading.reading.domain.VoiceDirection;
import org.junit.jupiter.api.Test;

/** 대본의 말투로 줄의 태그를 정한다(SOMA-1231). 텍스트 모델은 가짜다. */
class SceneVoiceDirectionsTest {
    private static final UUID USER = UUID.randomUUID();
    private final UUID script = UUID.randomUUID();
    private final UUID jiho = UUID.randomUUID();
    private final UUID seoyeon = UUID.randomUUID();
    private final List<LineView> lines = new ArrayList<>();
    private final FakeTags tags = new FakeTags();
    private final ScriptRepository scripts = mock(ScriptRepository.class);
    private final List<String> inputs = new CopyOnWriteArrayList<>();
    private String answer = "";
    private final TextGenerator model = (instructions, input) -> {
        inputs.add(input);
        return new GeneratedText(answer, null, "test-model");
    };
    private String tone = VoiceDirection.SCENE;

    private SceneVoiceDirections directions(TextGenerator generator) {
        ScriptView view = mock(ScriptView.class);
        when(view.lines()).thenReturn(lines);
        when(view.characters()).thenReturn(List.of(
                new CharacterView(jiho, "지호", 0, null, "M1", null, null, 0, List.of(), false),
                new CharacterView(seoyeon, "서연", 1, null, "F2", null, null, 0, List.of(), false)));
        when(scripts.find(USER, script)).thenReturn(view);
        return new SceneVoiceDirections(tags, scripts, generator, Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneId.of("UTC")));
    }

    private UUID line(String kind, UUID who, String text) {
        UUID id = UUID.randomUUID();
        lines.add(new LineView(id, lines.size() + 1, kind, who, text, null, null, null));
        return id;
    }

    @Test
    void neutralScriptAlwaysGetsTheNeutralTagWithoutAskingTheModel() {
        tone = VoiceDirection.NEUTRAL;
        UUID first = line("dialogue", jiho, "가지 마.");
        var direction = directions(model).direct(USER, first);
        assertThat(direction).isEqualTo(new Direction(VoiceDirection.NEUTRAL, VoiceDirection.NEUTRAL_TAG));
        assertThat(inputs).isEmpty();
    }

    @Test
    void sceneAsksOnceForTheFollowingLinesAndReusesTheSavedTags() {
        line("direction", null, "(비가 내린다. 서연이 문을 연다)");
        UUID first = line("dialogue", jiho, "가지 마.");
        UUID second = line("dialogue", seoyeon, "놔.");
        line("direction", null, "(서연이 나간다)");
        UUID third = line("dialogue", jiho, "서연아!");
        answer = "2: quiet, pleading\n3: [Cold, firm]\n5: 한국어 태그\n9: ignored, not a target";
        var directions = directions(model);

        assertThat(directions.direct(USER, first)).isEqualTo(new Direction(VoiceDirection.SCENE, "quiet, pleading"));
        assertThat(inputs).hasSize(1);
        assertThat(inputs.getFirst())
                .contains("1. (stage direction): (비가 내린다. 서연이 문을 연다)", "2. 지호: 가지 마.", "3. 서연: 놔.", "5. 지호: 서연아!")
                .endsWith("Target line numbers: 2, 3, 5");
        // 형식이 틀린 태그(한국어)는 저장하지 않는다.
        assertThat(tags.rows).containsOnlyKeys(first, second);
        assertThat(tags.models).containsOnly("test-model");

        assertThat(directions.direct(USER, second)).isEqualTo(new Direction(VoiceDirection.SCENE, "cold, firm"));
        assertThat(inputs).hasSize(1);
        // 만들지 못한 줄은 다음 요청이 그 줄부터 다시 묻는다. 이번에도 못 받으면 담담하게의 태그다.
        answer = "";
        assertThat(directions.direct(USER, third)).isEqualTo(new Direction(VoiceDirection.SCENE, VoiceDirection.NEUTRAL_TAG));
        assertThat(inputs).hasSize(2);
        assertThat(inputs.getLast()).endsWith("Target line numbers: 5");
    }

    @Test
    void modelFailureFallsBackToTheNeutralTagAndSavesNothing() {
        UUID first = line("dialogue", jiho, "가지 마.");
        var directions = directions((instructions, input) -> {
            throw new IllegalStateException("model down");
        });
        assertThat(directions.direct(USER, first)).isEqualTo(new Direction(VoiceDirection.SCENE, VoiceDirection.NEUTRAL_TAG));
        assertThat(tags.rows).isEmpty();
        // 모델이 없는 조립도 같다.
        assertThat(directions(null).direct(USER, first)).isEqualTo(new Direction(VoiceDirection.SCENE, VoiceDirection.NEUTRAL_TAG));
    }

    @Test
    void editedLineGetsANewTag() {
        UUID first = line("dialogue", jiho, "가지 마.");
        tags.rows.put(first, new StoredTag(SceneVoiceDirections.textHash("고치기 전 글", null), "warm, teasing"));
        answer = "1: quiet, pleading";
        assertThat(directions(model).direct(USER, first).tag()).isEqualTo("quiet, pleading");
        assertThat(tags.rows.get(first).textHash()).isEqualTo(SceneVoiceDirections.textHash("가지 마.", null));
    }

    @Test
    void knownNeverAsksTheModelAndNotMyLineIsUnknown() {
        UUID first = line("dialogue", jiho, "가지 마.");
        var directions = directions(model);
        assertThat(directions.known(USER, first)).isNull();
        tags.rows.put(first, new StoredTag(SceneVoiceDirections.textHash("가지 마.", null), "warm, teasing"));
        assertThat(directions.known(USER, first)).isEqualTo(new Direction(VoiceDirection.SCENE, "warm, teasing"));
        assertThat(directions.knownAll(USER, List.of(first, UUID.randomUUID()))).containsOnlyKeys(first);
        assertThat(directions.direct(UUID.randomUUID(), first)).isNull();
        assertThat(directions.direct(USER, null)).isNull();
        assertThat(inputs).isEmpty();
    }

    @Test
    void inputShowsTheContextAroundTheTargetsOnly() {
        for (int i = 1; i <= 20; i++) line("dialogue", i % 2 == 0 ? jiho : seoyeon, "줄 " + i);
        String input = SceneVoiceDirections.input(lines, Map.of(jiho, "지호", seoyeon, "서연"), 4, 12, List.of(10, 11));
        assertThat(input).contains("1. 서연: 줄 5", "7. 서연: 줄 11", "9. 서연: 줄 13")
                .doesNotContain("줄 4\n", "줄 14").endsWith("Target line numbers: 7, 8");
    }

    /** 대본 하나의 줄들과 저장한 태그. 내 사용자(USER)의 줄만 안다. */
    private final class FakeTags implements VoiceTagRepository {
        final Map<UUID, StoredTag> rows = new HashMap<>();
        final List<String> models = new ArrayList<>();

        @Override
        public Map<UUID, LineTone> lineTones(UUID userId, Collection<UUID> lineIds) {
            Map<UUID, LineTone> out = new LinkedHashMap<>();
            if (!USER.equals(userId)) return out;
            for (LineView line : lines) {
                if (lineIds.contains(line.id())) out.put(line.id(), new LineTone(script, tone, line.text(), line.speech(), rows.get(line.id())));
            }
            return out;
        }

        @Override
        public Map<UUID, StoredTag> tags(Collection<UUID> lineIds) {
            Map<UUID, StoredTag> out = new HashMap<>();
            for (UUID id : lineIds) if (rows.containsKey(id)) out.put(id, rows.get(id));
            return out;
        }

        @Override
        public void save(Map<UUID, StoredTag> tags, String model, Instant now) {
            rows.putAll(tags);
            models.add(model);
        }
    }
}
