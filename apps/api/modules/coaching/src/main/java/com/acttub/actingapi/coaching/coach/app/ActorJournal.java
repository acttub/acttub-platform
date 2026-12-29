package com.acttub.actingapi.coaching.coach.app;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 배우 일지(practice.journal, SOMA-720)의 값과 저장 모양.
 *
 * <p>일지는 두 부분이다. <b>배우의 답</b>(고정 질문 4개: 해 보니·아직 모르는 것·다음에 해 볼 것·오늘의 후기)은 받은 그대로
 * 둔다. <b>자동 칸</b>(오늘 한 연습·장면과 인물·받은 피드백)은 전에 코칭 대화로 만들던 것이다. 지금은 만들지 않고, 남은 것을
 * 보이고 배우가 고친다.
 */
public final class ActorJournal {

    public static final String SCHEMA_VERSION = "acttub.actor_journal_draft.v4";

    private ActorJournal() {
    }

    // ---- 값 ----

    /** 질문 1. {@code choice} 는 고른 선택지(없으면 null), {@code text} 는 직접 쓴 글(없으면 null). 둘 다 없으면 건너뜀. */
    public record Feeling(String choice, String text) {
    }

    /** 질문 2. {@code none} 은 「없어요」를 골랐다. */
    public record Unknown(boolean none, String text) {
    }

    /** 질문 3. {@code undecided} 는 「아직 안 정했어요」를 골랐다. */
    public record Next(boolean undecided, String text) {
    }

    /** 배우의 답 넷. 건너뛴 질문은 null 이다. */
    public record Answers(Feeling feeling, Unknown unknown, Next next, String review) {

        public static Answers empty() {
            return new Answers(null, null, null, null);
        }
    }

    /** @param basis actor_report·observed·discussed */
    public record PracticeItem(String text, String basis) {
    }

    /** @param aspect wants·partner·situation */
    public record CharacterItem(String aspect, String text) {
    }

    /** @param giver coach·other @param at 영상 시간(초). 없으면 null */
    public record FeedbackItem(String text, String giver, Integer at) {
    }

    public record Draft(List<PracticeItem> practice, List<CharacterItem> character, List<FeedbackItem> feedback) {

        public Draft {
            practice = practice == null ? List.of() : List.copyOf(practice);
            character = character == null ? List.of() : List.copyOf(character);
            feedback = feedback == null ? List.of() : List.copyOf(feedback);
        }

        public static Draft empty() {
            return new Draft(List.of(), List.of(), List.of());
        }
    }

    /**
     * @param draftStatus ready. 전에 만든 일지에는 failed(자동 칸을 만들지 못해 배우 답만)도 있다
     * @param title 장면 제목·{@code purpose} 코칭 목적·{@code roleName} 배역 이름 — 화면 머리 줄. 모르면 null
     */
    public record View(
            UUID id,
            UUID practiceId,
            UUID conversationId,
            Answers answers,
            String draftStatus,
            Draft draft,
            Instant editedAt,
            Instant createdAt,
            Instant updatedAt,
            String title,
            String purpose,
            String roleName) {
    }

    // ---- JSON 저장 모양 ----

    public static ObjectNode answersJson(ObjectMapper json, Answers answers) {
        ObjectNode node = json.createObjectNode();
        Answers value = answers == null ? Answers.empty() : answers;
        if (value.feeling() == null) node.putNull("feeling");
        else node.putObject("feeling").put("choice", value.feeling().choice()).put("text", value.feeling().text());
        if (value.unknown() == null) node.putNull("unknown");
        else node.putObject("unknown").put("none", value.unknown().none()).put("text", value.unknown().text());
        if (value.next() == null) node.putNull("next");
        else node.putObject("next").put("undecided", value.next().undecided()).put("text", value.next().text());
        if (value.review() == null) node.putNull("review"); else node.put("review", value.review());
        return node;
    }

    public static Answers answersOf(JsonNode node) {
        if (node == null || !node.isObject()) return Answers.empty();
        JsonNode feeling = node.path("feeling");
        JsonNode unknown = node.path("unknown");
        JsonNode next = node.path("next");
        return new Answers(
                feeling.isObject() ? new Feeling(nullable(feeling.path("choice")), nullable(feeling.path("text"))) : null,
                unknown.isObject() ? new Unknown(LenientJson.asBoolean(unknown.path("none"), false), nullable(unknown.path("text"))) : null,
                next.isObject() ? new Next(LenientJson.asBoolean(next.path("undecided"), false), nullable(next.path("text"))) : null,
                nullable(node.path("review")));
    }

    public static ObjectNode draftJson(ObjectMapper json, Draft draft) {
        ObjectNode node = json.createObjectNode();
        node.put("schema_version", SCHEMA_VERSION);
        ArrayNode practice = node.putArray("practice");
        draft.practice().forEach(item -> practice.addObject().put("text", item.text()).put("basis", item.basis()));
        ArrayNode character = node.putArray("character");
        draft.character().forEach(item -> character.addObject().put("aspect", item.aspect()).put("text", item.text()));
        ArrayNode feedback = node.putArray("feedback");
        draft.feedback().forEach(item -> {
            ObjectNode out = feedback.addObject().put("text", item.text()).put("giver", item.giver());
            if (item.at() == null) out.putNull("at"); else out.put("at", item.at());
        });
        return node;
    }

    public static Draft draftOf(JsonNode node) {
        if (node == null || !node.isObject()) return Draft.empty();
        List<PracticeItem> practice = new ArrayList<>();
        node.path("practice").forEach(item -> practice.add(new PracticeItem(LenientJson.asText(item.path("text"), ""), LenientJson.asText(item.path("basis"), "discussed"))));
        List<CharacterItem> character = new ArrayList<>();
        node.path("character").forEach(item -> character.add(new CharacterItem(LenientJson.asText(item.path("aspect"), ""), LenientJson.asText(item.path("text"), ""))));
        List<FeedbackItem> feedback = new ArrayList<>();
        node.path("feedback").forEach(item -> feedback.add(new FeedbackItem(LenientJson.asText(item.path("text"), ""), LenientJson.asText(item.path("giver"), "coach"),
                item.path("at").isNumber() ? LenientJson.asInt(item.path("at")) : null)));
        return new Draft(practice, character, feedback);
    }

    private static String nullable(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode() ? null : LenientJson.asText(value);
    }
}
