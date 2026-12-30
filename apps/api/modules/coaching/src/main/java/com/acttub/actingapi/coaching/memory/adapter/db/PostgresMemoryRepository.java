package com.acttub.actingapi.coaching.memory.adapter.db;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.CoachMemory;
import com.acttub.actingapi.coaching.coach.app.PracticeLoopRound;
import com.acttub.actingapi.coaching.coach.app.PriorContext;
import com.acttub.actingapi.coaching.memory.app.ActorMemoryStore;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.PythonText;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 코치가 대화를 시작할 때 읽는 지난 연습의 맥락(지난 대화 발췌, 장면 이력, 해 보기로 한 것). 기억 칸은
 * {@link ActorMemoryStore} 에서 읽는다.
 */
@Repository
public class PostgresMemoryRepository implements CoachMemory {

    private final EntityManager entityManager;
    private final ObjectMapper mapper;
    private final FailureReporter failureReporter;
    private final ActorMemoryStore actorMemories;

    public PostgresMemoryRepository(
            EntityManager entityManager,
            ObjectMapper mapper,
            FailureReporter failureReporter,
            ActorMemoryStore actorMemories) {
        this.entityManager = entityManager;
        this.mapper = mapper;
        this.failureReporter = failureReporter;
        this.actorMemories = actorMemories;
    }

    // --- 코치가 대화를 시작할 때 알고 있어야 하는 지난 것들 -----------------------

    @Override
    public PriorContext priorForPractice(UUID userId, UUID practiceId, UUID operationId) {
        // 장면 단위 칸(목표·다시 말하지 않을 것)은 같은 장면의 것만 읽는다(SOMA-795). 맞춤 코칭도 여기 실려 가지만 기억
        // 블록에는 나가지 않고 코치 성격 자리로 붙는다(DirectVideoCoach).
        Map<String, String> values = new LinkedHashMap<>(actorMemories.forPractice(userId, practiceId));
        return practiceContext(userId, practiceId, values, operationId);
    }

    /**
     * 0.1.0 이어하기는 같은 root의 앞선 회차만 읽는다. 다른 묶음의 최근 대화를 대신 넣지 않으며,
     * 숨김은 목록 표시일 뿐이라 숨긴 묶음에서 이어할 때도 맥락은 남는다(practice.resume).
     */
    private PriorContext practiceContext(UUID userId, UUID practiceId, Map<String, String> memory, UUID operationId) {
        List<Tuple> rounds = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT member.ordinal,member.created_at,c.id AS conversation_id,
                       CASE WHEN n.id IS NOT NULL THEN n.format
                            WHEN old.note IS NOT NULL THEN
                                CASE WHEN old.note->>'report_type'='practice_note' THEN 'v2' ELSE 'legacy' END END AS format,
                       CASE WHEN n.id IS NOT NULL THEN n.title
                            WHEN old.note->>'report_type'='practice_note' THEN old.note->'report'->'focus'->>'label'
                            ELSE old.note->'report'->>'title' END AS title,
                       CASE WHEN n.id IS NOT NULL THEN n.next_take
                            ELSE old.note->'report'->'practice'->'instruction'->>'text' END AS next_take,
                       CAST(CASE WHEN n.id IS NOT NULL THEN n.legacy_report ELSE old.note->'report' END AS text) AS report,
                       CAST(c.state AS text) AS state
                FROM practices current
                JOIN practices member ON member.root_id=current.root_id AND member.ordinal<current.ordinal
                JOIN coach_conversations c ON c.practice_id=member.id AND c.status='closed'
                LEFT JOIN coach_notes n ON n.conversation_id=c.id
                -- 전환이 최신 대화만 옮겨도 앞선 대화의 노트는 회차 행의 앞선 대화(V109)에 있다.
                -- 새 노트가 없을 때만 그 가운데 가장 최근 것을 읽는다.
                LEFT JOIN LATERAL (
                    SELECT e->'note' AS note FROM jsonb_array_elements(member.previous_conversations) e
                    WHERE n.id IS NULL AND jsonb_typeof(e->'note')='object'
                    ORDER BY CAST(e->'note'->>'created_at' AS timestamptz) DESC,CAST(e->'note'->>'id' AS uuid) DESC
                    LIMIT 1
                ) old ON true
                WHERE current.id=:practiceId AND current.user_id=:userId AND member.user_id=:userId
                ORDER BY member.ordinal
                """, Tuple.class)
                .setParameter("practiceId", practiceId).setParameter("userId", userId));
        Map<UUID, List<PracticeLoopRound.Turn>> turns = turnsOf(rounds.stream()
                .filter(round -> isLoop(round.get("state", String.class)) && "v2".equals(round.get("format", String.class)))
                .map(round -> round.get("conversation_id", UUID.class)).toList());
        List<String> history = new ArrayList<>();
        List<String> pending = List.of();
        // 같은 장면 비교는 바로 앞 회차 대사하고만 한다. 이어서 하는 연습 지시가 쓰는 지난 시도·대화도 바로 앞 회차 것이다
        // (더 앞 회차와 겹쳐도 바로 앞 회차가 다른 장면이면 엉뚱한 시도를 묻게 된다).
        List<String> previousLines = List.of();
        for (Tuple round : rounds) {
            previousLines = com.acttub.actingapi.coaching.coach.app.ContinuedTake.linesFromState(
                    round.get("state", String.class));
            String format = round.get("format", String.class);
            if (format == null) {
                continue;
            }
            String title = round.get("title", String.class);
            if ("legacy".equals(format)) {
                String raw = round.get("report", String.class);
                String line = historyLine(round.get("ordinal", Integer.class),
                        round.get("created_at", Instant.class).atOffset(ZoneOffset.UTC), raw, operationId);
                if (line != null) history.add(line);
                pending = pendingTakes(raw, operationId);
            } else {
                // 신형 노트의 다음 촬영 제안은 배우의 선택·실행 약속이 아니다.
                // pendingTakes("해보기로 했지만 아직 안 해본 것")로 승격하지 않는다.
                pending = List.of();
                String suggestion = round.get("next_take", String.class);
                // 연습 루프 회차는 목표·이유·아니라고 한 것까지 한 줄로 넘긴다(세션.md, SOMA-602).
                String loopLine = loopLine(round.get("ordinal", Integer.class), title, suggestion,
                        round.get("state", String.class), turns.getOrDefault(round.get("conversation_id", UUID.class), List.of()));
                if (loopLine != null) {
                    history.add(loopLine);
                } else if (title != null && !title.isBlank()) {
                    history.add(round.get("ordinal", Integer.class) + "차: " + title
                            + (suggestion == null || suggestion.isBlank() ? "" : " — 제안: " + suggestion));
                }
            }
        }
        String excerpt = rounds.isEmpty() ? null : practiceConversationExcerpt(rounds.getLast().get("conversation_id", UUID.class));
        return new PriorContext(memory, excerpt, false, pending, history, previousLines);
    }

    private static boolean isLoop(String stateText) {
        return stateText != null && stateText.contains("practice_loop");
    }

    /** 여러 대화의 말을 한 번에 읽는다. */
    private Map<UUID, List<PracticeLoopRound.Turn>> turnsOf(List<UUID> conversationIds) {
        Map<UUID, List<PracticeLoopRound.Turn>> turns = new LinkedHashMap<>();
        if (conversationIds.isEmpty()) return turns;
        NativeTuples.list(entityManager.createNativeQuery("""
                SELECT conversation_id,role,text FROM coach_messages WHERE conversation_id IN (:ids)
                ORDER BY conversation_id,turn_index
                """, Tuple.class).setParameter("ids", conversationIds))
                .forEach(row -> turns.computeIfAbsent(row.get("conversation_id", UUID.class), id -> new ArrayList<>())
                        .add(new PracticeLoopRound.Turn(row.get("role", String.class), row.get("text", String.class))));
        return turns;
    }

    private String loopLine(int ordinal, String title, String suggestion, String stateText, List<PracticeLoopRound.Turn> turns) {
        if (!isLoop(stateText)) return null;
        JsonNode state;
        try {
            state = mapper.readTree(stateText);
        } catch (JacksonException failure) {
            return null;
        }
        return PracticeLoopRound.line(ordinal, title, suggestion, state, turns);
    }

    /** 이전 회차의 마지막 세 왕복. 이번 회차 메시지는 엔진이 따로 받으므로 다시 넣지 않는다. */
    private String practiceConversationExcerpt(UUID conversationId) {
        List<String> lines = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT role,text FROM (
                    SELECT role,text,turn_index FROM coach_messages
                    WHERE conversation_id=:id ORDER BY turn_index DESC LIMIT %d
                ) recent ORDER BY turn_index
                """.formatted(EXCERPT_TURNS), Tuple.class).setParameter("id", conversationId)).stream()
                .map(PostgresMemoryRepository::excerptLine).toList();
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    private static String excerptLine(Tuple row) {
        String text = PythonText.strip(row.get("text", String.class));
        if (text.codePointCount(0, text.length()) > EXCERPT_TURN_CHARS) {
            text = text.substring(0, text.offsetByCodePoints(0, EXCERPT_TURN_CHARS)).stripTrailing() + "…";
        }
        return ("actor".equals(row.get("role", String.class)) ? "배우: " : "코치: ") + text;
    }

    /** 지난 대화 발췌에 담는 마지막 턴 수. 여섯이면 배우·코치 세 왕복이다. */
    private static final int EXCERPT_TURNS = 6;

    /** 발췌 한 턴의 길이 상한. 프롬프트 쪽 전체 상한(1,200자)을 발췌가 다 먹지 않게 한다. */
    private static final int EXCERPT_TURN_CHARS = 120;

    /** 차수 하나를 "N차(M/d): 제목 — 다음: …" 한 줄로. 카드 모양이 달라져도 터지지 않는다. */
    private String historyLine(
            int ordinal,
            OffsetDateTime createdAt,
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
        StringBuilder line = new StringBuilder();
        line.append(ordinal).append("차");
        if (createdAt != null) {
            // 차수 날짜는 배우가 보는 시간대로 적는다 — 자정 직전 연습이 "다른 날" 이 되면 어색하다.
            OffsetDateTime seoul = createdAt.atZoneSameInstant(SEOUL).toOffsetDateTime();
            line.append('(').append(seoul.getMonthValue()).append('/')
                    .append(seoul.getDayOfMonth()).append(')');
        }
        line.append(": ").append(title);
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
