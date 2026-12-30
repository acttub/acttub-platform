package com.acttub.actingapi.coaching.report;

import static com.acttub.actingapi.platform.json.LenientJson.asLong;
import static com.acttub.actingapi.platform.json.LenientJson.asText;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.integration.llm.StructuredJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 옛 노트에서 공개할 칸만 옮긴다. 배우의 메시지와 내부 상태, 출처 목록 원문은 내보내지 않는다. */
public final class PracticeNote {
    private PracticeNote() { }

    /** 앱 noteNextTake와 같은 공개 칸을 읽는다. 옛 노트에 제안이 없을 때 배우의 방향을 대신 쓰지 않는다. */
    public static String nextTake(JsonNode stored, String nextTake) {
        JsonNode report = publicView(stored);
        if (report == null) return nextTake;
        return switch (report.path("report_type").stringValue("")) {
            case "practice_note" -> report.path("practice").path("instruction").stringValue(null);
            case "analysis" -> report.path("next_take").path("direction").stringValue(null);
            case "expression" -> report.path("next_take").stringValue(null);
            default -> nextTake;
        };
    }

    public static JsonNode publicView(JsonNode stored) {
        if (stored == null || !"acttub.practice_note.v1".equals(asText(stored.path("schema_version")))) return stored;

        JsonNode copy = stored.path("copy");
        ObjectNode view = StructuredJson.MAPPER.createObjectNode().put("schema_version", "acttub.public_practice_note.v1")
                .put("report_type", "practice_note").put("title", asText(copy.path("title")));
        for (String key : List.of("note_id", "revision", "mode", "end_reason", "record_ref", "lifecycle")) {
            view.set(key, stored.path(key).deepCopy());
        }
        view.put("summary", text(copy.path("summary"))).put("reading", text(stored.path("reading")));
        JsonNode direction = stored.path("direction");
        if (direction.isNull()) view.putNull("direction");
        else strings(view.putObject("direction"), direction, "text", "origin");

        Map<String, JsonNode> catalog = new LinkedHashMap<>();
        stored.path("source_catalog").forEach(s -> catalog.put(asText(s.path("id")), s));
        focus(view, stored.path("focus"), catalog);

        JsonNode practice = stored.path("practice");
        if (practice.isNull()) view.putNull("practice");
        else {
            ObjectNode output = strings(view.putObject("practice"), practice, "proposal_id", "selection");
            for (String key : List.of("instruction", "comparison", "keep")) output.put(key, text(practice.path(key)));
        }
        var attempts = view.putArray("attempts");
        for (JsonNode attempt : stored.path("attempts")) {
            ObjectNode output = strings(attempts.addObject(), attempt, "attempt_id", "proposal_id", "execution");
            output.put("instruction", text(attempt.path("instruction")));
            JsonNode result = attempt.path("result");
            if (result.isNull()) output.putNull("result");
            else output.putObject("result").put("direction", asText(result.path("direction")))
                    .put("statement", asText(result.path("statement").path("text"))).put("basis", "actor_report");
        }
        var open = view.putArray("open_points");
        stored.path("open_points").forEach(item -> open.add(asText(item.path("text"))));
        var evidence = view.putArray("evidence");
        for (JsonNode source : catalog.values()) {
            String kind = asText(source.path("kind"));
            if (!kind.startsWith("video_") && !"record_limitation".equals(kind)) continue;
            ObjectNode item = evidence.addObject();
            for (String key : List.of("id", "kind", "text", "start_ms", "end_ms")) item.set(key, source.path(key));
        }
        return view;
    }

    private static void focus(ObjectNode view, JsonNode focus, Map<String, JsonNode> catalog) {
        if (focus.isNull()) {
            view.putNull("focus");
            return;
        }
        ObjectNode output = view.putObject("focus").put("label", asText(focus.path("label")));
        JsonNode refs = focus.path("evidence_refs");
        JsonNode anchor = catalog.get(asText(focus.path("utterance_ref")));
        if (anchor == null && !refs.isEmpty()) anchor = catalog.get(asText(refs.get(0)));
        output.set("start_ms", anchor == null ? null : anchor.path("start_ms"));
        output.set("end_ms", anchor == null ? null : anchor.path("end_ms"));
        boolean whole = "whole_video".equals(asText(focus.path("scope")));
        if (whole) {
            // 전체 영상도 시간이 있는 영상 근거가 없으면 처음 찾은 구간을 유지한다.
            long start = Long.MAX_VALUE, end = 0;
            for (JsonNode ref : refs) {
                JsonNode source = catalog.get(asText(ref));
                if (source == null || !asText(source.path("kind")).startsWith("video_")
                        || !source.path("start_ms").isNumber() || !source.path("end_ms").isNumber()) continue;
                start = Math.min(start, asLong(source.path("start_ms")));
                end = Math.max(end, asLong(source.path("end_ms")));
            }
            if (end > start) output.put("start_ms", start).put("end_ms", end);
        }
        boolean quote = !whole && anchor != null && "video_utterance".equals(asText(anchor.path("kind")));
        output.put("quote", quote ? asText(anchor.path("text")) : null);
    }

    private static ObjectNode strings(ObjectNode output, JsonNode source, String... keys) {
        for (String key : keys) output.put(key, asText(source.path(key)));
        return output;
    }

    /** 명시한 null은 그대로, 없는 칸은 옛 규칙대로 빈 문자열이다. */
    private static String text(JsonNode value) {
        return value.isNull() ? null : asText(value.path("text"));
    }
}
