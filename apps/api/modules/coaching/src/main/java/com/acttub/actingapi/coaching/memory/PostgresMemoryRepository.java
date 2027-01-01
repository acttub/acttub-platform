package com.acttub.actingapi.coaching.memory;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.CoachMemory;
import com.acttub.actingapi.coaching.coach.ContinuedTake;
import com.acttub.actingapi.coaching.coach.PracticeLoopRound;
import com.acttub.actingapi.coaching.coach.PriorContext;
import com.acttub.actingapi.coaching.memory.ActorMemoryJpaRepository.Round;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.PythonText;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 코치가 대화를 시작할 때 읽는 지난 연습의 맥락(지난 대화 발췌, 장면 이력, 해 보기로 한 것). 기억 칸은
 * {@link ActorMemoryStore} 에서 읽는다.
 */
@Repository
class PostgresMemoryRepository implements CoachMemory {

    private final ActorMemoryJpaRepository history;
    private final ObjectMapper mapper;
    private final FailureReporter failureReporter;
    private final ActorMemoryStore actorMemories;

    PostgresMemoryRepository(
            ActorMemoryJpaRepository history,
            ObjectMapper mapper,
            FailureReporter failureReporter,
            ActorMemoryStore actorMemories) {
        this.history = history;
        this.mapper = mapper;
        this.failureReporter = failureReporter;
        this.actorMemories = actorMemories;
    }

    @Override
    public PriorContext priorForPractice(UUID userId, UUID practiceId, UUID operationId) {
        Map<String, String> values = new LinkedHashMap<>(actorMemories.forPractice(userId, practiceId));
        List<Round> rounds = history.priorRounds(userId, practiceId);
        Map<UUID, List<PracticeLoopRound.Turn>> turns = turnsOf(rounds.stream()
                .filter(round -> isLoop(round.state()) && "v2".equals(round.format()))
                .map(Round::conversationId).toList());
        List<String> lines = new ArrayList<>();
        List<String> pending = List.of();
        for (Round round : rounds) {
            if (round.format() == null) continue;
            if ("legacy".equals(round.format())) {
                String line = historyLine(round.ordinal(), round.createdAt(), round.report(), operationId);
                if (line != null) lines.add(line);
                pending = pendingTakes(round.report(), operationId);
            } else {
                // 새 노트의 촬영 제안은 배우가 하기로 한 일이 아니다.
                pending = List.of();
                String line = loopLine(round, turns.getOrDefault(round.conversationId(), List.of()));
                if (line != null) lines.add(line);
                else if (round.title() != null && !round.title().isBlank()) {
                    String next = round.nextTake();
                    lines.add(round.ordinal() + "차: " + round.title()
                            + (next == null || next.isBlank() ? "" : " — 제안: " + next));
                }
            }
        }
        // 같은 장면인지 비교할 대사와 대화 발췌는 노트 유무와 관계없이 바로 앞 회차만 쓴다.
        Round last = rounds.isEmpty() ? null : rounds.getLast();
        String excerpt = last == null ? null : practiceConversationExcerpt(last.conversationId());
        return new PriorContext(values, excerpt, false, pending, lines,
                last == null ? List.of() : ContinuedTake.linesFromState(last.state()));
    }

    private static boolean isLoop(String stateText) {
        return stateText != null && stateText.contains("practice_loop");
    }

    /** 여러 대화의 말을 한 번에 읽는다. */
    private Map<UUID, List<PracticeLoopRound.Turn>> turnsOf(List<UUID> conversationIds) {
        Map<UUID, List<PracticeLoopRound.Turn>> turns = new LinkedHashMap<>();
        if (conversationIds.isEmpty()) return turns;
        history.messages(conversationIds).forEach(row ->
                turns.computeIfAbsent(row.conversationId(), id -> new ArrayList<>())
                        .add(new PracticeLoopRound.Turn(row.role(), row.text())));
        return turns;
    }

    private String loopLine(Round round, List<PracticeLoopRound.Turn> turns) {
        if (!isLoop(round.state())) return null;
        JsonNode state;
        try {
            state = mapper.readTree(round.state());
        } catch (JacksonException failure) {
            return null;
        }
        return PracticeLoopRound.line(round.ordinal(), round.title(), round.nextTake(), state, turns);
    }

    /** 이전 회차의 마지막 세 왕복. 이번 회차 메시지는 엔진이 따로 받으므로 다시 넣지 않는다. */
    private String practiceConversationExcerpt(UUID conversationId) {
        List<String> lines = history.excerpt(conversationId, EXCERPT_TURNS).stream()
                .map(PostgresMemoryRepository::excerptLine).toList();
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    private static String excerptLine(PracticeLoopRound.Turn row) {
        String text = PythonText.strip(row.text());
        if (text.codePointCount(0, text.length()) > EXCERPT_TURN_CHARS) {
            text = text.substring(0, text.offsetByCodePoints(0, EXCERPT_TURN_CHARS)).stripTrailing() + "…";
        }
        return ("actor".equals(row.role()) ? "배우: " : "코치: ") + text;
    }

    /** 지난 대화 발췌에 담는 마지막 턴 수. 여섯이면 배우·코치 세 왕복이다. */
    private static final int EXCERPT_TURNS = 6;

    /** 발췌 한 턴의 길이 상한. 프롬프트 쪽 전체 상한(1,200자)을 발췌가 다 먹지 않게 한다. */
    private static final int EXCERPT_TURN_CHARS = 120;

    /** 차수 하나를 "N차(M/d): 제목 — 다음: …" 한 줄로. 카드 모양이 달라져도 터지지 않는다. */
    private String historyLine(
            int ordinal,
            Instant createdAt,
            String cardJson,
            UUID operationId) {
        if (cardJson == null) {
            return null;
        }
        JsonNode card = parseStoredObject(
                cardJson, "PostgresMemoryRepository.sceneHistoryParse", operationId);
        if (card == null) {
            return null;
        }
        String title = LenientJson.asText(card.path("title"), "");
        if (title.isBlank()) {
            return null;
        }
        // 차수 날짜는 배우가 보는 한국 시간으로 적는다.
        var seoul = createdAt.atZone(SEOUL);
        StringBuilder line = new StringBuilder().append(ordinal).append("차(").append(seoul.getMonthValue())
                .append('/').append(seoul.getDayOfMonth()).append("): ").append(title);
        JsonNode nextTake = card.path("next_take");
        if (nextTake.isObject() && nextTake.path("tested").isBoolean()
                && !LenientJson.asBoolean(nextTake.path("tested"))
                && nextTake.path("direction").isString()) {
            line.append(" — 다음: ").append(LenientJson.asText(nextTake.path("direction")));
        }
        return line.toString();
    }

    /**
     * 카드에서 "해보기로 했지만 아직 안 해본 것" 만 꺼낸다 (`store.py:pending_takes_from_report`).
     *
     * <p>이미 해본 걸 또 권하면 코치가 대화를 안 듣고 있다는 인상을 준다. <b>카드 모양이
     * 달라져도 여기서 터지지 않는다</b> — 대화 시작이 이것 때문에 실패하면 안 된다.
     */
    private List<String> pendingTakes(String reportJson, UUID operationId) {
        if (reportJson == null) {
            return List.of();
        }
        JsonNode root = parseStoredObject(
                reportJson, "PostgresMemoryRepository.pendingTakesParse", operationId);
        if (root == null) {
            return List.of();
        }
        List<String> takes = new ArrayList<>();
        JsonNode nextTake = root.get("next_take");
        if (nextTake != null && nextTake.isObject() && nextTake.path("tested").isBoolean()
                && !LenientJson.asBoolean(nextTake.path("tested"))) {
            add(takes, nextTake.get("direction"));
        }
        JsonNode training = root.get("actor_training");
        if (training != null && training.isArray()) {
            for (JsonNode item : training) {
                if (item.isObject() && item.path("tested").isBoolean()
                        && !LenientJson.asBoolean(item.path("tested"))) {
                    add(takes, item.get("title"));
                }
            }
        }
        return List.copyOf(takes);
    }

    private JsonNode parseStoredObject(
            String rawJson, String reportLocation, UUID operationId) {
        JsonNode parsed;
        try {
            parsed = mapper.readTree(rawJson);
        } catch (JacksonException notJson) {
            reportStoredJsonFailure(notJson, reportLocation, operationId);
            return null;
        }
        if (parsed == null || parsed.isMissingNode() || !parsed.isObject()) {
            reportStoredJsonFailure(
                    new IllegalStateException("stored report is not a JSON object"),
                    reportLocation,
                    operationId);
            return null;
        }
        return parsed;
    }

    private void reportStoredJsonFailure(
            Throwable failure, String reportLocation, UUID operationId) {
        failureReporter.report(
                failure,
                FailureKind.UNEXPECTED,
                new FailureContext(reportLocation, operationId));
    }

    private static void add(List<String> takes, JsonNode value) {
        if (value != null && value.isString()) {
            String stripped = PythonText.strip(LenientJson.asText(value));
            if (!stripped.isEmpty()) {
                takes.add(stripped);
            }
        }
    }
}
