package com.acttub.actingapi.reading.reading.app;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.GenerationOptions;
import com.acttub.actingapi.integration.llm.OpenAiModels;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.platform.web.Hashing;
import com.acttub.actingapi.reading.reading.app.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.ScriptView;
import com.acttub.actingapi.reading.reading.app.VoiceTagRepository.LineTone;
import com.acttub.actingapi.reading.reading.app.VoiceTagRepository.StoredTag;
import com.acttub.actingapi.reading.reading.domain.VoiceDirection;

/**
 * 대본의 말투로 줄의 태그를 정한다(reading.cloud-voice 「상대역 말투」, SOMA-1231). 담담하게는 늘 같은 태그다. 장면에 맞게는 텍스트
 * 모델이 지문과 앞뒤 대사를 보고 줄마다 6낱말 이내 영어 태그를 만든다 — 요청한 줄부터 대사 {@link #BATCH_LINES}줄을 한 번에 묻고
 * 줄마다 저장해 같은 줄은 다시 묻지 않는다. 실패하거나 형식이 틀린 줄은 담담하게의 태그로 대신하고 저장하지 않는다(다음 요청이
 * 다시 묻는다). 같은 대본을 서버 한 대 안에서 동시에 묻지 않는다.
 */
public final class SceneVoiceDirections implements VoiceDirections {
    /** 한 번에 태그를 묻는 대사 수. 서버 미리 만들기(3줄)·앱 창(5줄)보다 넉넉해 리딩 중 묻는 일이 드물다. */
    static final int BATCH_LINES = 12;
    /** 첫 대상 줄 앞·마지막 대상 줄 뒤로 모델에 보여 줄 줄 수(지문 포함). */
    static final int CONTEXT_BEFORE = 6;
    static final int CONTEXT_AFTER = 2;
    /** 모델에 보여 줄 줄 하나의 글자 상한. */
    static final int CONTEXT_LINE_CHARS = 300;
    /** 앱 요청 제한(30초) 안에 합성까지 끝나도록 짧게 잡는다. */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(12);
    /** 다른 요청이 같은 대본을 묻고 있을 때 기다리는 최대 시간. */
    static final long WAIT_MILLIS = 15_000;
    private static final GenerationOptions OPTIONS = new GenerationOptions(OpenAiModels.CHAT, "low", 2_000, null, null, CALL_TIMEOUT);
    private static final Pattern ANSWER = Pattern.compile("^\\s*\\[?(\\d{1,4})\\]?\\s*[:.)\\-]\\s*(.+?)\\s*$");

    static final String INSTRUCTIONS = """
            You write short delivery tags for a text-to-speech voice that reads the partner's lines while an actor rehearses a script.
            For each target line number, write one tag of at most 6 English words that says how that line is spoken in this moment,
            judging from the stage directions and the surrounding lines.
            Keep it understated and natural, the way a calm scene partner would say it. Never exaggerate or add drama the script does not show.
            Use only tone and feeling words, for example: "quiet, a little hurt", "warm, teasing", "firm, annoyed", "plain, matter-of-fact".
            Do not ask for sounds or effects (laughing, crying, sighing, gasping, screaming, whispering, singing), pauses, or speed changes.
            Do not quote, translate, or explain the line.
            Answer with one line per target in the form "<number>: <tag>" and nothing else.""";

    private final VoiceTagRepository tags;
    private final ScriptRepository scripts;
    private final TextGenerator generator;
    private final Clock clock;
    /** 지금 태그를 묻고 있는 대본. */
    private final Map<UUID, CompletableFuture<Void>> asking = new ConcurrentHashMap<>();

    /** @param generator 장면 태그를 만들 모델. {@code null} 이면 만들지 않는다(장면에 맞게도 담담하게의 태그) */
    public SceneVoiceDirections(VoiceTagRepository tags, ScriptRepository scripts, TextGenerator generator, Clock clock) {
        this.tags = tags;
        this.scripts = scripts;
        this.generator = generator;
        this.clock = clock;
    }

    @Override
    public Direction direct(UUID userId, UUID lineId) {
        LineTone line = lineTone(userId, lineId);
        if (line == null) return null;
        Direction known = known(line);
        if (known != null) return known;
        String made = ask(userId, line, lineId);
        return new Direction(VoiceDirection.SCENE, made == null ? VoiceDirection.NEUTRAL_TAG : made);
    }

    @Override
    public Direction known(UUID userId, UUID lineId) {
        LineTone line = lineTone(userId, lineId);
        return line == null ? null : known(line);
    }

    /** 한 번에 읽는다 — 무료 재연습 판정이 회차의 상대 대사 전부를 본다. */
    @Override
    public Map<UUID, Direction> knownAll(UUID userId, Collection<UUID> lineIds) {
        Map<UUID, Direction> known = new LinkedHashMap<>();
        if (userId == null || lineIds.isEmpty()) return known;
        tags.lineTones(userId, lineIds).forEach((id, line) -> {
            Direction direction = known(line);
            if (direction != null) known.put(id, direction);
        });
        return known;
    }

    private LineTone lineTone(UUID userId, UUID lineId) {
        if (userId == null || lineId == null) return null;
        return tags.lineTones(userId, List.of(lineId)).get(lineId);
    }

    /** 담담하게면 그 태그, 장면에 맞게면 지금 글로 만든 저장 태그. 장면인데 쓸 태그가 없으면 {@code null}. */
    private static Direction known(LineTone line) {
        if (!VoiceDirection.SCENE.equals(line.tone())) return new Direction(VoiceDirection.NEUTRAL, VoiceDirection.NEUTRAL_TAG);
        StoredTag stored = line.stored();
        if (stored != null && textHash(line.text(), line.speech()).equals(stored.textHash())) {
            return new Direction(VoiceDirection.SCENE, stored.tag());
        }
        return null;
    }

    /** 줄 글의 지문. 줄을 고치면 달라져 그 줄의 태그를 다시 만든다. */
    static String textHash(String text, String speech) {
        return Hashing.sha256Hex((text == null ? "" : text) + "\n" + (speech == null ? "" : speech));
    }

    /** 이 줄부터 태그를 묻고 이 줄의 태그를 준다. 다른 요청이 같은 대본을 묻고 있으면 그것을 기다린 뒤 저장본을 본다. */
    private String ask(UUID userId, LineTone line, UUID lineId) {
        if (generator == null) return null;
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> other = asking.putIfAbsent(line.scriptId(), mine);
        if (other != null) {
            await(other);
            Direction after = known(userId, lineId);
            if (after != null) return after.tag();
            other = asking.putIfAbsent(line.scriptId(), mine);
            if (other != null) return null;
        }
        try {
            return batch(userId, line.scriptId(), lineId).get(lineId);
        } catch (RuntimeException error) {
            return null;
        } finally {
            asking.remove(line.scriptId(), mine);
            mine.complete(null);
        }
    }

    private static void await(CompletableFuture<Void> other) {
        try {
            other.get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // 기다린 쪽이 실패했으면 저장본이 없을 뿐이다.
        }
    }

    /** 요청한 줄부터 태그가 없는 대사 {@link #BATCH_LINES}줄을 묻고 저장한다. 줄 id → 태그. */
    private Map<UUID, String> batch(UUID userId, UUID scriptId, UUID lineId) {
        ScriptView script = scripts.find(userId, scriptId);
        if (script == null) return Map.of();
        List<LineView> lines = script.lines();
        int at = indexOf(lines, lineId);
        if (at < 0) return Map.of();
        List<Integer> candidates = new ArrayList<>();
        for (int i = at; i < lines.size() && candidates.size() < BATCH_LINES; i++) {
            if ("dialogue".equals(lines.get(i).kind())) candidates.add(i);
        }
        Map<UUID, StoredTag> stored = tags.tags(candidates.stream().map(i -> lines.get(i).id()).toList());
        List<Integer> targets = candidates.stream().filter(i -> i == at || !fresh(lines.get(i), stored.get(lines.get(i).id()))).toList();
        if (targets.isEmpty()) return Map.of();
        Map<UUID, String> names = new LinkedHashMap<>();
        for (CharacterView character : script.characters()) names.put(character.id(), character.name());
        int from = Math.max(0, targets.getFirst() - CONTEXT_BEFORE);
        int to = Math.min(lines.size() - 1, targets.getLast() + CONTEXT_AFTER);
        String input = input(lines, names, from, to, targets);
        GeneratedText answer = generator.generate(INSTRUCTIONS, input, OPTIONS);
        Map<UUID, String> made = parse(answer == null ? null : answer.text(), lines, targets);
        if (made.isEmpty()) return made;
        Map<UUID, StoredTag> rows = new LinkedHashMap<>();
        for (int i : targets) {
            LineView line = lines.get(i);
            String tag = made.get(line.id());
            if (tag != null) rows.put(line.id(), new StoredTag(textHash(line.text(), line.speech()), tag));
        }
        String model = answer.model() == null || answer.model().isBlank() ? OpenAiModels.CHAT : answer.model();
        tags.save(rows, model, clock.instant());
        return made;
    }

    private static boolean fresh(LineView line, StoredTag stored) {
        return stored != null && textHash(line.text(), line.speech()).equals(stored.textHash());
    }

    /** 모델에 보낼 글 — 줄 번호(1부터), 배역 이름이나 지문 표시, 글. 끝에 태그를 만들 줄 번호. */
    static String input(List<LineView> lines, Map<UUID, String> names, int from, int to, List<Integer> targets) {
        StringBuilder out = new StringBuilder("Script excerpt (Korean or other languages):\n");
        for (int i = from; i <= to; i++) {
            LineView line = lines.get(i);
            String text = line.text() == null ? "" : line.text().strip().replaceAll("\\s+", " ");
            if (text.length() > CONTEXT_LINE_CHARS) text = text.substring(0, CONTEXT_LINE_CHARS) + "…";
            String who = switch (line.kind()) {
                case "dialogue" -> names.getOrDefault(line.characterId(), "?");
                case "scene" -> "(scene heading)";
                default -> "(stage direction)";
            };
            out.append(i - from + 1).append(". ").append(who).append(": ").append(text).append('\n');
        }
        out.append("\nTarget line numbers: ");
        out.append(String.join(", ", targets.stream().map(i -> String.valueOf(i - from + 1)).toList()));
        return out.toString();
    }

    /** 모델 답에서 대상 줄의 태그만 거른다. 다듬을 수 없는 태그는 버린다. */
    static Map<UUID, String> parse(String answer, List<LineView> lines, List<Integer> targets) {
        Map<UUID, String> made = new LinkedHashMap<>();
        if (answer == null || targets.isEmpty()) return made;
        int from = Math.max(0, targets.getFirst() - CONTEXT_BEFORE);
        for (String row : answer.split("\\R")) {
            Matcher match = ANSWER.matcher(row);
            if (!match.matches()) continue;
            int index = Integer.parseInt(match.group(1)) - 1 + from;
            if (!targets.contains(index)) continue;
            String tag = VoiceDirection.cleanTag(match.group(2));
            if (tag != null) made.putIfAbsent(lines.get(index).id(), tag);
        }
        return made;
    }

    private static int indexOf(List<LineView> lines, UUID id) {
        for (int i = 0; i < lines.size(); i++) if (id.equals(lines.get(i).id())) return i;
        return -1;
    }
}
