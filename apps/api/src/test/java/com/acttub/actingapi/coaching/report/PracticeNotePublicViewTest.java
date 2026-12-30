package com.acttub.actingapi.coaching.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.integration.llm.StructuredJson;
import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** 공개 연습 노트: 초점이 가리키는 구간, 시도 결과, 근거만 내보내고 배우 메시지·상태는 내보내지 않는다. */
class PracticeNotePublicViewTest {
    private static JsonNode note(String focus, String attempts) {
        return StructuredJson.parse("""
                {"schema_version":"acttub.practice_note.v1","note_id":"n1","revision":3,"mode":"action",
                 "end_reason":"actor_finished","record_ref":null,"lifecycle":"active",
                 "copy":{"title":"말끝","summary":null},"reading":null,"direction":null,
                 "focus":%s,"practice":null,"attempts":%s,"open_points":[{"text":"끝 길이","source_refs":["e1"]}],
                 "source_catalog":[
                   {"id":"u1","kind":"video_utterance","text":"가지 마","start_ms":4000,"end_ms":5800},
                   {"id":"e1","kind":"video_observation","text":"고개를 숙인다","start_ms":1000,"end_ms":2000},
                   {"id":"e2","kind":"video_observation","text":"끝을 끈다","start_ms":5000,"end_ms":7000},
                   {"id":"m1","kind":"actor_message","text":"붙잡고 싶었어","start_ms":null,"end_ms":null},
                   {"id":"l1","kind":"record_limitation","text":"손은 화면 밖","start_ms":0,"end_ms":8000}]}
                """.formatted(focus, attempts));
    }

    @Test void aLocalFocusWithoutUtterancePointsAtItsFirstEvidence() {
        JsonNode view = PracticeNote.publicView(note("{\"label\":\"숙인 고개\",\"utterance_ref\":null,\"evidence_refs\":[\"e1\"]}", "[]"));
        assertThat(view.path("focus").toString()).isEqualTo("{\"label\":\"숙인 고개\",\"start_ms\":1000,\"end_ms\":2000,\"quote\":null}");
        assertThat(view.path("evidence").findValuesAsString("id")).containsExactly("u1", "e1", "e2", "l1");
        assertThat(view.path("open_points").toString()).isEqualTo("[\"끝 길이\"]");
    }

    @Test void aFocusWithNothingToPointAtHasNoRange() {
        JsonNode view = PracticeNote.publicView(note("{\"label\":\"전체\",\"utterance_ref\":\"x9\",\"evidence_refs\":[]}", "[]"));
        assertThat(view.path("focus").toString()).isEqualTo("{\"label\":\"전체\",\"start_ms\":null,\"end_ms\":null,\"quote\":null}");
    }

    @Test void aWholeVideoFocusSpansItsVideoEvidenceAndQuotesNothing() {
        JsonNode view = PracticeNote.publicView(note(
                "{\"label\":\"전체 흐름\",\"utterance_ref\":\"u1\",\"scope\":\"whole_video\",\"evidence_refs\":[\"e1\",\"e2\",\"m1\",\"x9\"]}", "[]"));
        assertThat(view.path("focus").toString()).isEqualTo("{\"label\":\"전체 흐름\",\"start_ms\":1000,\"end_ms\":7000,\"quote\":null}");
        JsonNode actorOnly = PracticeNote.publicView(note(
                "{\"label\":\"전체 흐름\",\"utterance_ref\":null,\"scope\":\"whole_video\",\"evidence_refs\":[\"m1\"]}", "[]"));
        assertThat(actorOnly.path("focus").path("start_ms").isNull()).isTrue();
    }

    @Test void attemptsShowTheActorsReportedResultOnly() {
        JsonNode view = PracticeNote.publicView(note("null", """
                [{"attempt_id":"a1","proposal_id":"p1","execution":"reported_tried",
                  "instruction":{"text":"끝을 짧게","source_refs":["c2"]},
                  "result":{"direction":"closer","statement":{"text":"덜 애원했어","source_refs":["m1"]},"basis":"actor_report"}},
                 {"attempt_id":"a2","proposal_id":"p1","execution":"not_tried","instruction":null,"result":null}]
                """));
        assertThat(view.path("focus").isNull()).isTrue();
        assertThat(view.path("attempts").toString()).isEqualTo(
                "[{\"attempt_id\":\"a1\",\"proposal_id\":\"p1\",\"execution\":\"reported_tried\",\"instruction\":\"끝을 짧게\","
                        + "\"result\":{\"direction\":\"closer\",\"statement\":\"덜 애원했어\",\"basis\":\"actor_report\"}},"
                        + "{\"attempt_id\":\"a2\",\"proposal_id\":\"p1\",\"execution\":\"not_tried\",\"instruction\":null,\"result\":null}]");
        assertThat(view.toString()).doesNotContain("붙잡고 싶었어");
    }

    @Test void nextTakeUsesThePublicAnalysisDirection() {
        JsonNode report = StructuredJson.parse("""
                {"report_type":"analysis","next_take":{"direction":"시선 두기","tested":false}}
                """);
        assertThat(PracticeNote.nextTake(report, "다른 값")).isEqualTo("시선 두기");
    }

    @Test void legacyReportRemainsIdentical() {
        JsonNode legacy = StructuredJson.parse("{\"report_type\":\"analysis\",\"title\":\"예전 노트\"}");
        assertThat(PracticeNote.publicView(legacy)).isSameAs(legacy);
    }

    @Test void aWholeVideoFocusWithoutTimedVideoEvidenceKeepsTheUtteranceRange() {
        JsonNode view = PracticeNote.publicView(note("""
                {"label":"전체","scope":"whole_video","utterance_ref":"u1","evidence_refs":["l1","m1","x9"]}
                """, "[]"));
        assertThat(view.path("focus").toString()).isEqualTo(
                "{\"label\":\"전체\",\"start_ms\":4000,\"end_ms\":5800,\"quote\":null}");
    }

    @Test void aLocalFocusQuotesTheUtteranceAndCopiesOnlyPublicFields() {
        JsonNode stored = StructuredJson.parse("""
                {"schema_version":"acttub.practice_note.v1","copy":{"title":"속도","summary":{"text":"빠르다"}},
                 "direction":{"text":"천천히","origin":"coach_proposed","state":"내부"},
                 "focus":{"label":"호흡","utterance_ref":"u1","evidence_refs":["e1"]},"reading":null,
                 "practice":{"proposal_id":"p","selection":"selected","instruction":{"text":"쉬기"},"keep":null},
                 "source_catalog":[{"id":"u1","kind":"video_utterance","text":"이제","start_ms":3,"end_ms":5,
                                    "state":"내부"}]}
                """);
        assertThat(PracticeNote.nextTake(stored, "다른 값")).isEqualTo("쉬기");
        assertThat(PracticeNote.nextTake(note("null", "[]"), "다른 값")).isNull();
        String before = stored.toString();
        JsonNode view = PracticeNote.publicView(stored);
        assertThat(view.path("focus").path("quote").asString()).isEqualTo("이제");
        assertThat(view.path("summary").asString()).isEqualTo("빠르다");
        assertThat(view.path("direction").path("text").asString()).isEqualTo("천천히");
        assertThat(view.path("practice").toString()).isEqualTo("""
                {"proposal_id":"p","selection":"selected","instruction":"쉬기","comparison":"","keep":null}""");
        assertThat(view.toString()).doesNotContain("내부", "source_catalog");
        assertThat(stored.toString()).isEqualTo(before);
    }
}
