package com.acttub.actingapi.reading.reading.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.observability.LlmCall;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.app.ActiChatRepository.Admission;
import com.acttub.actingapi.reading.reading.app.ActiChatRepository.NewMessage;
import com.acttub.actingapi.reading.reading.app.ActiChatRepository.Row;
import com.acttub.actingapi.reading.reading.app.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.app.ScriptViews.ScriptView;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Parsed;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Quote;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Quoted;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.ScriptLine;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 액티한테 질문하기(reading.acti-chat, SOMA-1423) — 배우가 연기에 관해 뭐든 묻는 채팅 하나. 회차에 묶이지 않고 회원마다 하나이며,
 * 다시 열면 이어진다. 대본을 붙이면 그 대본 원문을 근거로 답한다.
 *
 * <p>보내기: 같은 request_id 는 모델을 한 번만 부른다 — 질문 줄을 먼저 넣고(사람 행 잠금 안에서 하루 한도를 센다), 트랜잭션 밖에서
 * 모델을 부른 뒤 답 줄을 넣는다. 모델이 실패하거나 쓸 수 없는 답이면 질문 줄을 지워 같은 request_id 로 다시 보낼 수 있고 한도에도
 * 세지 않는다. 답의 「인용」은 붙인 대본과 대조해 있는 것만 위치를 준다.
 */
public class ActiChatService {

    private static final Logger LOGGER = Logger.getLogger(ActiChatService.class.getName());
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Duration STALE = Duration.ofMinutes(ActiChatRules.STALE_MINUTES);
    static final String PROMPT = "/reading/acti-chat/prompt.txt";
    static final String NO_SCRIPT = "붙인 대본 없음";

    private final ActiChatRepository messages;
    private final ActiChatModel model;
    private final ScriptRepository scripts;
    private final ObjectMapper mapper;
    private final LlmTelemetry telemetry;
    private final Clock clock;
    private final ScriptPlan plan;
    private final int freeDaily;
    private final int daily;
    private final String prompt;

    public ActiChatService(ActiChatRepository messages, ActiChatModel model, ScriptRepository scripts, ObjectMapper mapper,
            LlmTelemetry telemetry, Clock clock, ScriptPlan plan, int freeDaily, int daily) {
        this.messages = messages;
        this.model = model;
        this.scripts = scripts;
        this.mapper = mapper;
        this.telemetry = telemetry;
        this.clock = clock;
        this.plan = plan;
        this.freeDaily = freeDaily;
        this.daily = daily;
        this.prompt = AppResources.text(PROMPT).strip();
    }

    /**
     * 메시지 하나. 배우의 질문이면 {@code bubbles} 는 보낸 글 하나이고 보기·인용이 없다.
     *
     * @param text 질문은 보낸 글, 답은 말풍선을 빈 줄로 이은 글
     * @param scriptTitle 붙인 대본의 제목. 대본이 없거나 지워졌으면 {@code null}
     */
    public record Message(
            UUID id,
            String role,
            String text,
            List<String> bubbles,
            List<String> choices,
            List<Quote> quotes,
            UUID scriptId,
            String scriptTitle,
            UUID replyToLineId,
            UUID requestId,
            Instant createdAt) {
    }

    /**
     * @param dailyLeft 방금 보낸 질문까지 센 뒤 오늘(한국 시간 자정부터) 더 물을 수 있는 수
     * @param freeLimited 그 수가 무료 한도인가
     * @param created 이번에 새로 답했으면 참, 같은 request_id 의 재전송이면 거짓
     */
    public record Sent(Message question, Message answer, int dailyLeft, boolean freeLimited, boolean created) {
    }

    /** @param messages 오래된 순 @param hasMore 더 앞의 메시지가 있는가 */
    public record Page(List<Message> messages, boolean hasMore, int dailyLeft, boolean freeLimited) {
    }

    /** 오늘 한도. 막는 판정과 응답의 남은 수가 함께 쓴다. */
    private record Daily(boolean free, int limit, Instant since, int left) {
    }

    // ---------------------------------------------------------------- 기록

    /**
     * 기록. {@code before} 는 지금 보이는 가장 오래된 메시지 id 이고, 그보다 앞의 것을 준다. 없는 id·남의 id 는 422
     * {@code acti_chat_invalid_cursor} 다.
     */
    public Page history(UUID userId, UUID before, int limit) {
        Long beforeSeq = null;
        if (before != null) {
            Row cursor = messages.find(userId, before);
            if (cursor == null) {
                throw new ApiException(422, "acti_chat_invalid_cursor");
            }
            beforeSeq = cursor.seq();
        }
        List<Row> rows = messages.page(userId, beforeSeq, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<Message> out = new ArrayList<>();
        for (Row row : rows.subList(0, Math.min(limit, rows.size()))) {
            out.addFirst(message(row));
        }
        Daily today = today(userId, clock.instant());
        return new Page(out, hasMore, today.left(), today.free());
    }

    // ---------------------------------------------------------------- 보내기

    /**
     * 질문을 보내고 액티의 답을 받는다. 같은 request_id 로 다시 오면 먼저 받은 답을 준다({@code created=false}).
     *
     * @param scriptId 붙인 대본. 없으면 {@code null}
     * @param replyToLineId 답장으로 붙인 대본 줄. {@code scriptId} 의 줄이어야 한다
     */
    public Sent send(UUID userId, UUID requestId, String text, UUID scriptId, UUID replyToLineId) {
        if (!ActiChatRules.validText(text) || (replyToLineId != null && scriptId == null)) {
            throw new ApiException(422, "acti_chat_invalid_message");
        }
        InputCharset.requireNoStacking(text);
        String body = text.strip();
        Instant now = clock.instant();
        List<Row> existing = messages.byRequest(userId, requestId);
        Row pending = existing.stream().filter(Row::actor).findFirst().orElse(null);
        if (existing.stream().anyMatch(row -> !row.actor())) {
            return replay(userId, existing, false);
        }
        if (pending != null) {
            if (pending.createdAt().isAfter(now.minus(STALE))) {
                throw new ApiException(409, "acti_chat_in_progress");
            }
            messages.deleteQuestion(userId, pending.id());
        }

        ScriptView script = null;
        LineView replyLine = null;
        if (scriptId != null) {
            script = scripts.find(userId, scriptId);
            if (script == null) {
                throw new ApiException(404, "script_not_found");
            }
            if (replyToLineId != null) {
                replyLine = script.lines().stream().filter(line -> line.id().equals(replyToLineId)).findFirst()
                        .orElseThrow(() -> new ApiException(422, "acti_chat_invalid_message"));
            }
        }

        Daily today = today(userId, now);
        NewMessage question = new NewMessage(UUID.randomUUID(), requestId, ActiChatRepository.ACTOR, body, null, scriptId,
                replyToLineId, now);
        Admission admission = messages.admit(userId, question, today.since(), today.limit());
        switch (admission) {
            case OVER_LIMIT -> throw today.free()
                    ? new ApiException(429, "free_acti_chat_daily_limit")
                    : new ApiException(429, "acti_chat_daily_limit");
            case CONFLICT -> throw new ApiException(409, "acti_chat_in_progress");
            case INACTIVE -> throw new ApiException(403, "account_deactivated");
            case ADMITTED -> {
            }
        }

        boolean done = false;
        try {
            List<ActiChatModel.Turn> turns = turns(userId, script, replyLine, body);
            ActiChatModel.Reply reply = call(userId, instruction(script), turns);
            Parsed parsed = ActiChatRules.parse(reply.text());
            if (parsed.empty()) {
                throw ApiException.external(502, "acti_chat_failed", new IllegalStateException("acti chat reply had no text"));
            }
            Quoted quoted = ActiChatRules.quote(parsed.bubbles(), script == null ? null : lines(script));
            NewMessage answer = new NewMessage(UUID.randomUUID(), requestId, ActiChatRepository.ACTI,
                    String.join("\n\n", quoted.bubbles()), writeReply(quoted, parsed.choices()), scriptId, null,
                    clock.instant());
            if (!messages.insertAnswer(userId, answer)) {
                throw new ApiException(403, "account_deactivated");
            }
            done = true;
        } finally {
            if (!done) {
                messages.deleteQuestion(userId, question.id());
            }
        }
        return replay(userId, messages.byRequest(userId, requestId), true);
    }

    private Sent replay(UUID userId, List<Row> rows, boolean created) {
        Row question = rows.stream().filter(Row::actor).findFirst().orElseThrow();
        Row answer = rows.stream().filter(row -> !row.actor()).findFirst().orElseThrow();
        Daily today = today(userId, clock.instant());
        return new Sent(message(question), message(answer), today.left(), today.free(), created);
    }

    /** 모델을 한 번 부르고 계량 기록을 남긴다. 처리방침이 이 기능의 원문 기록을 적지 않아 입력·출력은 싣지 않는다. */
    private ActiChatModel.Reply call(UUID userId, String instruction, List<ActiChatModel.Turn> turns) {
        Instant started = clock.instant();
        long start = System.nanoTime();
        try {
            ActiChatModel.Reply reply = model.reply(instruction, turns);
            telemetry.record(new LlmCall(LlmStep.ACTI_CHAT, null, userId, reply.model(), "", "", reply.tokens(), started,
                    Duration.ofNanos(System.nanoTime() - start), null, Map.of()));
            return reply;
        } catch (RuntimeException failure) {
            telemetry.record(new LlmCall(LlmStep.ACTI_CHAT, null, userId, "", "", "", LlmTokens.unknown(), started,
                    Duration.ofNanos(System.nanoTime() - start), failure.getClass().getSimpleName(), Map.of()));
            LOGGER.warning("acti chat model failed: " + failure.getClass().getSimpleName());
            throw ApiException.external(502, "acti_chat_failed", failure);
        }
    }

    // ---------------------------------------------------------------- 프롬프트

    /** 지시문 = 프롬프트 + {@code <자료>}. 대본이 있으면 제목·내 배역·줄을 순서대로 싣는다. */
    String instruction(ScriptView script) {
        return prompt + "\n\n<자료>\n" + material(script) + "\n</자료>";
    }

    static String material(ScriptView script) {
        if (script == null) {
            return NO_SCRIPT;
        }
        Map<UUID, String> names = names(script);
        StringBuilder out = new StringBuilder();
        out.append("대본 제목: ").append(script.title()).append('\n');
        if (script.lastSession() != null && !script.lastSession().myCharacterNames().isEmpty()) {
            out.append("내 배역: ").append(String.join(", ", script.lastSession().myCharacterNames())).append('\n');
        }
        out.append('\n');
        for (LineView line : script.lines()) {
            out.append(lineText(line, names)).append('\n');
        }
        return out.toString().strip();
    }

    private static String lineText(LineView line, Map<UUID, String> names) {
        return switch (line.kind()) {
            case "scene" -> "[장면] " + line.text();
            case "direction" -> "(지문) " + line.text();
            default -> names.getOrDefault(line.characterId(), "") + ": " + line.text();
        };
    }

    private static Map<UUID, String> names(ScriptView script) {
        Map<UUID, String> names = new HashMap<>();
        for (CharacterView character : script.characters()) {
            names.put(character.id(), character.name());
        }
        return names;
    }

    private static List<ScriptLine> lines(ScriptView script) {
        List<ScriptLine> out = new ArrayList<>();
        for (int i = 0; i < script.lines().size(); i++) {
            LineView line = script.lines().get(i);
            out.add(new ScriptLine(line.id(), i, line.text()));
        }
        return out;
    }

    /** 지난 메시지(답이 있는 것, 최근 {@link ActiChatRules#HISTORY}개)와 이번 질문. 답은 말풍선·보기 태그 꼴로 되살린다. */
    private List<ActiChatModel.Turn> turns(UUID userId, ScriptView script, LineView replyLine, String body) {
        List<ActiChatModel.Turn> turns = new ArrayList<>();
        for (Row row : messages.page(userId, null, ActiChatRules.HISTORY)) {
            turns.addFirst(new ActiChatModel.Turn(row.actor(), row.actor() ? row.body() : tagged(message(row))));
        }
        String current = body;
        if (replyLine != null) {
            String speaker = "dialogue".equals(replyLine.kind()) ? names(script).getOrDefault(replyLine.characterId(), "") : "";
            current = "[답장: " + (speaker.isEmpty() ? "" : speaker + " ") + "「" + replyLine.text() + "」] " + body;
        }
        turns.add(new ActiChatModel.Turn(true, current));
        return turns;
    }

    static String tagged(Message answer) {
        StringBuilder out = new StringBuilder();
        for (String bubble : answer.bubbles()) {
            out.append("<말풍선>").append(bubble).append("</말풍선>\n");
        }
        if (!answer.choices().isEmpty()) {
            out.append("<보기>").append(String.join("\n", answer.choices())).append("</보기>");
        }
        return out.toString().strip();
    }

    // ---------------------------------------------------------------- 한도·보기

    /** 하루는 한국 시간 자정에 끊는다(무료 코칭 한도·대본 같이 만들기와 같다). 무료 판정은 리딩 대본 한도와 같은 결제 판정이다. */
    private Daily today(UUID userId, Instant now) {
        Instant midnight = LocalDate.ofInstant(now, SEOUL).atStartOfDay(SEOUL).toInstant();
        boolean free = plan.freeLimited(userId);
        int limit = free ? freeDaily : daily;
        return new Daily(free, limit, midnight, Math.max(0, limit - messages.countQuestionsSince(userId, midnight)));
    }

    private Message message(Row row) {
        if (row.actor()) {
            return new Message(row.id(), row.role(), row.body(), List.of(row.body()), List.of(), List.of(), row.scriptId(),
                    row.scriptTitle(), row.replyToLineId(), row.requestId(), row.createdAt());
        }
        JsonNode reply = readReply(row.reply());
        List<String> bubbles = strings(reply.path("bubbles"));
        List<String> choices = strings(reply.path("choices"));
        List<Quote> quotes = new ArrayList<>();
        for (JsonNode quote : reply.path("quotes")) {
            try {
                quotes.add(new Quote(LenientJson.asInt(quote.path("bubble")), LenientJson.asText(quote.path("text")),
                        UUID.fromString(LenientJson.asText(quote.path("line_id"))), LenientJson.asInt(quote.path("line_index"))));
            } catch (IllegalArgumentException ignored) {
                // 모양이 깨진 인용은 뺀다 — 말풍선 글은 그대로 보인다.
            }
        }
        return new Message(row.id(), row.role(), row.body(), bubbles.isEmpty() ? List.of(row.body()) : bubbles, choices, quotes,
                row.scriptId(), row.scriptTitle(), row.replyToLineId(), row.requestId(), row.createdAt());
    }

    String writeReply(Quoted quoted, List<String> choices) {
        ObjectNode node = mapper.createObjectNode();
        quoted.bubbles().forEach(node.putArray("bubbles")::add);
        choices.forEach(node.putArray("choices")::add);
        ArrayNode quotes = node.putArray("quotes");
        for (Quote quote : quoted.quotes()) {
            quotes.addObject().put("bubble", quote.bubble()).put("text", quote.text())
                    .put("line_id", quote.lineId().toString()).put("line_index", quote.lineIndex());
        }
        return node.toString();
    }

    private JsonNode readReply(String json) {
        if (json == null) {
            return mapper.createObjectNode();
        }
        try {
            return mapper.readTree(json);
        } catch (JacksonException failure) {
            throw new IllegalStateException("broken acti chat reply", failure);
        }
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        for (JsonNode item : array) {
            if (item.isString()) {
                out.add(LenientJson.asText(item));
            }
        }
        return out;
    }
}
