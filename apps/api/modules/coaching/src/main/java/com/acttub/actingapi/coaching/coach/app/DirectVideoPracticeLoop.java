package com.acttub.actingapi.coaching.coach.app;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.coaching.coach.domain.CoachReplyText;
import com.acttub.actingapi.coaching.coach.domain.LoopHistory;
import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.platform.web.OutputLanguage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;

/**
 * 연습 루프 프롬프트({@code practice-loop.txt})의 숨은 칸을 다룬다.
 *
 * <p>모델은 첫 응답에 {@code <설계>}와 {@code <코치>}를, 이후 응답마다 맨 앞에 {@code <상태>} 한 줄을 쓴다.
 * 배우에게는 코치 본문만 저장하고 보여준다. 숨은 칸은 {@code coaching_state.practice_loop}에 두었다가
 * 다음 턴에 모델에 넘기는 대화 기록에만 다시 붙인다 — 모델은 자기 설계와 직전 상태를 보고 다음 단계를 고른다.
 */
final class DirectVideoPracticeLoop {
    static final String STATE_KEY = "practice_loop";

    /** 연습 루프 상태 칸({@link #STATE_KEY} 아래)을 한 번 읽는다. 상태가 없으면 빈 흐름이다. */
    static LoopHistory history(JsonNode loop) {
        if (loop == null) return LoopHistory.EMPTY;
        JsonNode statuses = loop.path("statuses");
        var read = new ArrayList<String>();
        if (statuses.isArray()) for (JsonNode status : statuses) read.add(LenientJson.asText(status, ""));
        return new LoopHistory(read, LenientJson.asInt(loop.path(PracticeLoopRouter.RESUMED_AT), -1));
    }

    /** 분류 호출의 응답 {@code {"signals":[...]}}을 읽어 종류로 바꾼다({@link PracticeLoopRouter#classify}). 형식이 틀리면 예외. */
    static PracticeLoopRouter.Classified classified(String output) {
        var root = StructuredJson.parse(output);
        if (!root.isObject() || !root.path("signals").isArray()) throw new IllegalArgumentException("invalid practice loop classification");
        var signals = new ArrayList<String>();
        for (JsonNode value : root.path("signals")) signals.add(value.isString() ? LenientJson.asText(value) : "");
        return PracticeLoopRouter.classify(signals);
    }

    private DirectVideoPracticeLoop() { }

    /** 깨진 출력을 한 번 다시 쓰게 할 때 지시 끝에 붙이는 말. */
    static String brokenRetryNote(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "[다시 쓰기]\n방금 답은 이 대화와 상관없는 글이었다. 생각은 짧게 끝내고, 배우에게 보일 코치의 말만 짧은 한국어로 쓴다."
                : "[Rewrite]\nYour last answer was unrelated text. Keep your thinking short and write only the coach's words for the actor.";
    }

    /** 배우에게 보일 말이 빈 응답을 한 번 다시 쓰게 할 때 지시 끝에 붙이는 말. */
    static String emptyRetryNote(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "[다시 쓰기]\n방금 답에 배우에게 보일 코치의 말이 없었다. 숨은 메모는 짧게 쓰고 닫은 뒤, 그다음 줄에 배우에게 보일 코치의 말을 반드시 쓴다."
                : "[Rewrite]\nYour last answer had no words for the actor. Keep any hidden note short and closed, then on the next line write the coach's words for the actor.";
    }

    /** 시간 표기가 나온 응답을 한 번 다시 쓰게 할 때 지시 끝에 붙이는 말. */
    static String timestampRetryNote(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "[다시 쓰기]\n방금 쓴 답에 영상 시간(0:23 같은)이 들어갔다. 같은 내용을 다시 쓰되, 시간 없이 확인된 대사나 그때의 동작·표정·소리로 구간을 가리킨다."
                : "[Rewrite]\nYour last answer pointed to a passage by video time (like 0:23). Write the same content again, pointing to the passage by a confirmed line or by what happens then, with no times.";
    }

    /**
     * 이번 응답을 쓸 말. 앱이 한국어가 아닌 말로 요청했으면(Accept-Language, {@link OutputLanguage}) 그 말,
     * 앱이 한국어면 배우가 채팅이나 연습 메모에 쓴 말({@link #actorLanguage}). 한국어면 {@code null}.
     * 운영에서 영어로 상황을 적은 배우에게 한국어로 첫 질문을 하자 답하지 않고 떠났다.
     */
    static java.util.Locale replyLanguage(CoachSessionSnapshot session, String actorText) {
        if (OutputLanguage.isKorean()) return actorLanguage(session, actorText);
        // 화면이 한국어가 아니어도 배우가 대화에서 한국어로 답하면 한국어로 답한다.
        // 2026-10-15 00:12 운영(자문, 영어 화면): 배우는 내내 한국어로 답했는데 코치는 영어로 답했다.
        return actorWritesKorean(session, actorText) ? null : OutputLanguage.current();
    }

    /** 배우가 이 대화에서 쓴 말(이번 답 → 지난 답, 최근부터)이 한국어인지. 연습 메모는 보지 않는다. 판단되는 말이 없으면 아니다. */
    static boolean actorWritesKorean(CoachSessionSnapshot session, String actorText) {
        var candidates = new ArrayList<String>();
        if (actorText != null) candidates.add(actorText);
        if (session != null) {
            List<CoachTurnSnapshot> turns = session.turns();
            for (int i = turns.size() - 1; i >= 0; i--) if (!turns.get(i).byCoach()) candidates.add(turns.get(i).text());
        }
        for (String text : candidates) {
            if (text == null || text.isBlank() || com.acttub.actingapi.coaching.coach.domain.ClosingIntent.isClosing(text)) continue;
            String lowered = text.toLowerCase(java.util.Locale.ROOT);
            if (lowered.contains("in english") || lowered.contains("영어로")) return false;
            if (lowered.contains("한국어로") || lowered.contains("in korean")) return true;
            java.util.Locale found = CoachReplyText.languageOf(text);
            if (found == null) return true;
            if (found != CoachReplyText.UNDECIDED) return false;
        }
        return false;
    }

    /**
     * 배우가 쓰는 말. 이번 답 → 지난 답(최근부터) → 연습 메모 순으로 처음 판단되는 것. 모르면 {@code null}(한국어).
     * "그만" 같은 종료·짧은 말은 건너뛴다. 배우가 "한국어로"/"in English"라고 하면 그것을 따른다.
     */
    static java.util.Locale actorLanguage(CoachSessionSnapshot session, String actorText) {
        var candidates = new ArrayList<String>();
        if (actorText != null) candidates.add(actorText);
        if (session != null) {
            List<CoachTurnSnapshot> turns = session.turns();
            for (int i = turns.size() - 1; i >= 0; i--) if (!turns.get(i).byCoach()) candidates.add(turns.get(i).text());
            candidates.add(String.join(" ", java.util.stream.Stream.of(session.situation(), session.characterContext(),
                    session.goal(), session.blockageDetail()).filter(v -> v != null && !blank(v)).toList()));
        }
        for (String text : candidates) {
            if (text == null || text.isBlank() || com.acttub.actingapi.coaching.coach.domain.ClosingIntent.isClosing(text)) continue;
            String lowered = text.toLowerCase(java.util.Locale.ROOT);
            if (lowered.contains("한국어로") || lowered.contains("in korean")) return null;
            if (lowered.contains("in english") || lowered.contains("영어로")) return java.util.Locale.ENGLISH;
            java.util.Locale found = CoachReplyText.languageOf(text);
            if (found != CoachReplyText.UNDECIDED) return found;
        }
        return null;
    }

    /** 연기 장면을 담기에는 너무 짧은 영상(밀리초). 이보다 짧으면 모델을 부르지 않고 끊는다. */
    static final int MIN_ACTING_MS = 3000;
    static final String NOT_ACTING = "not_acting";

    /**
     * 첫 응답 전에 영상 길이만으로 끊을지. 운영에서 1.3초 영상으로 코치가 버릇과 대사를 지어냈다.
     * 길이를 모르면(0) 끊지 않고 모델의 판정({@link #notActing})에 맡긴다.
     */
    static boolean tooShort(CoachSessionSnapshot session) {
        return session.turns().isEmpty() && session.durationMs() > 0 && session.durationMs() < MIN_ACTING_MS;
    }

    /**
     * 첫 응답의 {@code <설계>} 첫 칸이 "연기 아님"인지. 실제 영상·음성 내용의 분류는 모델이 하고,
     * 끊는 것은 서버가 한다. 검은 화면 자체는 차단 근거가 아니며, 실제 들리는 음성 연기는 허용한다.
     */
    static boolean notActing(CoachReplyText.Parsed parsed) {
        return PracticeLoopRouter.statusField(parsed.design(), "영상").startsWith("연기 아님");
    }

    /**
     * 연기 영상이 아니어서 끊을 때 배우에게 보이는 고정 문구. 모델이 적은 판정 이유는 보여 주지 않고, 다시 찍는 법과 말로
     * 코칭 받는 길을 알려 준다(SOMA-1291).
     */
    static String notActingMessage(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "이 영상에서는 연기 장면을 찾지 못했어요.\n얼굴과 목소리가 함께 담기게 대사 장면을 찍어 올려 주세요. 영상 없이 말로 코칭 받기도 할 수 있어요."
                : "I couldn't find an acting scene in this video.\nRecord a scene where you say your lines with your face and voice in the shot. You can also get coaching by talking, without a video.";
    }

    /** 영상이 너무 짧아({@link #tooShort}) 끊을 때 배우에게 보이는 고정 문구(SOMA-1291). */
    static String tooShortMessage(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "영상이 너무 짧아서 연기를 볼 수 없었어요.\n대사를 소리 내 말하는 장면을 3초 넘게 찍어 올려 주세요. 영상 없이 말로 코칭 받기도 할 수 있어요."
                : "The video was too short to see your acting.\nRecord a scene of you saying your lines out loud for more than 3 seconds. You can also get coaching by talking, without a video.";
    }

    /** 끊은 세션 표시. 노트를 만들지 않는 근거다. */
    static void markNotActing(ObjectNode state, String reason) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        loop.put(NOT_ACTING, reason);
    }

    /** 오디오가 완전 무음이거나 소리를 풀 수 없는 입력의 안내. 연기 여부를 거짓 판정하지 않는다. */
    static String audioUnavailableMessage(java.util.Locale language) {
        boolean korean = language == null || "ko".equals(language.getLanguage());
        return korean
                ? "영상의 소리를 들을 수 없어요.\n소리가 들리는 영상으로 다시 올려 주세요."
                : "We can't hear the video's audio.\nPlease upload a video with audible sound.";
    }

    static void markInputIssue(ObjectNode state, String reason) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        loop.put("input_issue", reason);
    }

    /** 비연기 또는 입력 문제로 코칭을 시작하지 않고 끊은 세션인지. */
    static boolean wasCut(JsonNode state) {
        return state != null && (!LenientJson.asText(state.path(STATE_KEY).path(NOT_ACTING), "").isEmpty()
                || !LenientJson.asText(state.path(STATE_KEY).path("input_issue"), "").isEmpty());
    }

    /** 이 세션이 연습 루프로 시작됐는지. 루프 전에 열린 세션은 기존 경로로 이어간다. */
    static boolean applies(CoachSessionSnapshot session) {
        JsonNode state = session.coachingState();
        return session.turns().isEmpty() || state != null && state.path(STATE_KEY).isObject();
    }

    /**
     * 배우가 이번 연습에 적은 것(상황·인물·목표·막힘)을 연습 루프 프롬프트 앞에 붙일 칸으로 만든다.
     *
     * <p>프롬프트는 "배우가 적은 것" 이라는 이름으로 이 칸을 찾는다. <b>빈 칸은 줄을 만들지 않고, 모두 비면
     * 칸 자체를 만들지 않는다</b> — 빈 제목만 남으면 모델이 그 자리를 지어낸다. 그래서 영상만 올린 연습은
     * 예전과 똑같은 프롬프트를 받는다. 막힘을 건너뛴 값 {@code 그 외} 는 배우가 적은 것이 아니므로 싣지 않는다.
     */
    static String actorMaterial(CoachSessionSnapshot session) {
        var lines = new ArrayList<String>();
        field(lines, "상황", session.situation());
        field(lines, "인물", session.characterContext());
        field(lines, "목표", session.goal());
        if (!skipped(session.blockageKind())) {
            lines.add("- 막힌 곳: " + session.blockageKind().strip()
                    + (skipped(session.subBranch()) ? "" : " · " + session.subBranch().strip()));
        }
        field(lines, "막힌 곳 설명", session.blockageDetail());
        if (lines.isEmpty()) return "";
        return "## 배우가 적은 것\n이번 연습을 올리며 배우가 적은 것이다. 영상 근거가 아니다.\n"
                + String.join("\n", lines) + "\n\n";
    }

    private static void field(List<String> lines, String label, String value) {
        if (!blank(value)) lines.add("- " + label + ": " + value.strip());
    }

    /** 배우가 고르지 않은 막힘. 웹·앱은 건너뛰면 {@code 그 외} 를 보낸다. */
    private static boolean skipped(String value) {
        return blank(value) || "그 외".equals(value.strip());
    }

    /** 빈 칸. {@code "."} 은 입력 칸을 넘기려고 찍은 점이라 빈 것으로 본다. */
    private static boolean blank(String value) {
        return value == null || value.isBlank() || ".".equals(value.strip());
    }

    /** 저장된 표시용 대화에 숨은 칸을 되붙여 모델에 넘길 기록을 만든다. */
    static List<DirectVideoModel.Message> history(List<CoachTurnSnapshot> turns, JsonNode state, String actorText) {
        return history(turns, state, actorText, true);
    }

    /**
     * 모델에 넘길 기록. {@code withStatuses}가 거짓이면 첫 응답의 {@code <설계>}만 되붙인다 — 둘째 응답부터는
     * 서버가 할 일을 정하므로 지난 상태 칸을 보여 주지 않는다(모델이 상태 칸을 따라 쓰지 않게).
     */
    static List<DirectVideoModel.Message> history(List<CoachTurnSnapshot> turns, JsonNode state, String actorText,
            boolean withStatuses) {
        JsonNode loop = state == null ? null : state.path(STATE_KEY);
        String design = loop == null ? "" : LenientJson.asText(loop.path("design"), "");
        var history = new ArrayList<DirectVideoModel.Message>();
        int coachIndex = 0;
        for (CoachTurnSnapshot turn : turns) {
            if (!turn.byCoach()) {
                history.add(new DirectVideoModel.Message("user", turn.text()));
                continue;
            }
            String text = turn.text();
            if (coachIndex == 0 && !design.isBlank()) {
                text = "<설계>\n" + design + "\n</설계>\n<코치>\n" + text + "\n</코치>";
            } else if (withStatuses) {
                String status = loop == null ? "" : LenientJson.asText(loop.path("statuses").path(coachIndex), "");
                if (!status.isBlank()) text = "<상태>" + status + "</상태>\n" + text;
            }
            history.add(new DirectVideoModel.Message("model", text));
            coachIndex++;
        }
        if (actorText != null) history.add(new DirectVideoModel.Message("user", actorText));
        return history;
    }

    /** 이 대화가 받은 코치 성격(SOMA-622). 자문위원 대화가 아니면 빈 문자열. */
    static String storedPersona(JsonNode state) {
        return state == null ? "" : LenientJson.asText(state.path(STATE_KEY).path("persona"), "");
    }

    static void rememberPersona(ObjectNode state, String persona) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (LenientJson.asText(loop.path("persona"), "").isEmpty()) loop.put("persona", persona);
    }

    /** 이 대화의 코치 흐름(SOMA-636 A/B, A로 끝남). 관리자 지표의 {@code coach_flow} 칸이 읽는다. 이미 있으면 그대로 둔다. */
    static void rememberFlow(ObjectNode state, String flow) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (LenientJson.asText(loop.path("flow"), "").isEmpty()) loop.put("flow", flow);
    }

    /** 이 대화의 "이미 그렇게 했다" 처리 쪽(SOMA-855). "on"은 실험, "off"는 대조. 없으면 빈 문자열(배포 전 대화). */
    static String storedAlready(JsonNode state) {
        return state == null ? "" : LenientJson.asText(state.path(STATE_KEY).path("already_ab"), "");
    }

    /** 이 대화의 근거·방법 비교 쪽(SOMA-955). "on"은 실험, "off"는 지금처럼. 없으면 빈 문자열(배포 전 대화). */
    static String storedEvidence(JsonNode state) {
        return state == null ? "" : LenientJson.asText(state.path(STATE_KEY).path("evidence_ab"), "");
    }

    static void rememberEvidence(ObjectNode state, String arm) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (LenientJson.asText(loop.path("evidence_ab"), "").isEmpty()) loop.put("evidence_ab", arm);
    }

    static void rememberAlready(ObjectNode state, String arm) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (LenientJson.asText(loop.path("already_ab"), "").isEmpty()) loop.put("already_ab", arm);
    }

    /** 이 대화의 코치 모델 쪽(SOMA-657). "a"는 기본 모델, "b"는 비교 모델. 없으면 빈 문자열. */
    static String storedCoachModel(JsonNode state) {
        return state == null ? "" : LenientJson.asText(state.path(STATE_KEY).path("coach_model"), "");
    }

    static void rememberCoachModel(ObjectNode state, String arm) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (LenientJson.asText(loop.path("coach_model"), "").isEmpty()) loop.put("coach_model", arm);
    }

    /** 이번 응답의 숨은 칸을 상태에 쌓는다. statuses 의 순서는 코치 턴의 순서와 같다. */
    static void remember(ObjectNode state, CoachReplyText.Parsed parsed) {
        ObjectNode loop = state.path(STATE_KEY).isObject() ? (ObjectNode) state.get(STATE_KEY) : state.putObject(STATE_KEY);
        if (!parsed.design().isBlank() && LenientJson.asText(loop.path("design"), "").isBlank()) loop.put("design", parsed.design());
        ArrayNode statuses = loop.path("statuses").isArray() ? (ArrayNode) loop.get("statuses") : loop.putArray("statuses");
        statuses.add(parsed.status());
    }

    /**
     * 코치가 마무리를 마쳤는지. 상태 줄의 칸 중 하나(이번 응답이 하는 일)가 마무리2 또는 끝이다.
     * 프롬프트 판마다 그 칸의 자리가 다르다("순간2 · 마무리2 · …", "마무리2 · 응답 6번째").
     * 여러 줄 상태 칸("배우의 말: …" · "할 일: 마무리2")은 {@code 할 일} 줄만 본다.
     */
    static boolean finished(CoachReplyText.Parsed parsed) {
        String doing = PracticeLoopRouter.statusField(parsed.status(), "할 일");
        if (!doing.isEmpty()) return doing.startsWith(PracticeLoopRouter.OLD_CLOSE) || doing.startsWith(PracticeLoopRouter.END);
        for (String part : parsed.status().split("·")) {
            String action = part.strip();
            if (action.startsWith(PracticeLoopRouter.OLD_CLOSE) || action.startsWith(PracticeLoopRouter.END)) return true;
        }
        return false;
    }

    private static final Pattern DESIGN_HABIT = Pattern.compile("(?m)^\\s*버릇\\s*:\\s*\\[?([^|\\]\\n]+)");
    private static final Pattern DESIGN_NEXT = Pattern.compile("(?m)^\\s*다음 테이크\\s*:\\s*\\[?([^\\]\\n]+)");
    private static final int TITLE_MAX = 40;

    /**
     * 연습 루프 세션의 노트(3층). 코치가 이미 정리해 둔 것으로 채운다 — 영상 직접 코칭은 구조화된
     * 방향·초점을 만들지 않아 기존 노트 생성기는 record_only 로 떨어진다.
     *
     * <p>제목은 이번 버릇, 요약은 배우가 쓴 자기에 대한 한 줄과 버릇이 나온 이유(배우의 말 원문),
     * 다음 촬영은 설계의 다음 테이크 한 가지다. 연습 루프가 아니거나 설계가 없으면 {@code null}.
     */
    static ConversationRepository.NewNote note(CoachSessionSnapshot session, long sourceRevision) {
        JsonNode state = session.coachingState();
        JsonNode loop = state == null ? null : state.path(STATE_KEY);
        if (loop == null || !loop.isObject() || wasCut(state)) return null;
        String design = LenientJson.asText(loop.path("design"), "");
        String habit = habit(design);
        // 설계의 "다음 테이크: 없음"(영상 없이 말로 첫 응답 등)은 다음 테이크가 아니다 — 그대로 쓰면 노트에 "없음"이 제안으로 남았다(10/26 운영 4건).
        String next = noneAsBlank(designNextTake(design));
        // 정리에서 정한 다음 테이크. 설계에 버릇·다음 테이크 줄이 없는 목적별 코칭(막힌 곳·고민 상담)도 이것으로 노트를 채운다 —
        // 예전에는 여기서 null 을 돌려 생성기로 넘어가 정리한 제안이 있어도 빈 노트(record_only)가 됐다(10/25·26 운영).
        String closingNext = closingNextTake(loop.path("statuses"));
        if (habit.isBlank() && next.isBlank() && closingNext.isBlank()) return null;
        var mapper = com.acttub.actingapi.integration.llm.StructuredJson.MAPPER;
        Round round = round(loop, session.turns());
        var quotes = mapper.createArrayNode();
        if (round.selfLine() != null) quotes.addObject().put("quote", round.selfLine()).put("kind", "actor")
                .put("source_ref", CoachTurns.turnId(session, round.selfIndex()));
        // 배우가 자기 한 줄을 남기지 않았으면 코치가 영상에서 본 버릇을 요약 첫 줄로 둔다. 마지막 답 하나만 남으면 엉뚱하다.
        if (round.selfLine() == null && !habit.isBlank()) quotes.addObject().put("quote", shorten(habit, 80)).put("kind", "observation")
                .put("source_ref", CoachTurns.turnId(session, 0));
        if (round.reason() != null) quotes.addObject().put("quote", round.reason()).put("kind", "actor")
                .put("source_ref", CoachTurns.turnId(session, round.reasonIndex()));
        // 목적별 코칭은 상태 줄이 위 분류를 거의 남기지 않는다 — 배우가 채운 인물 카드·단계 답으로 요약을 채운다(SOMA-1051).
        PurposeLoop.addNoteQuotes(session, quotes, 2);
        String title = habit.isBlank() ? null : shorten(habit, TITLE_MAX);
        // 마무리2의 상태 칸에 다시 정한 다음 테이크가 있으면 그것을 쓴다 — 배우가 그 버릇을 지키겠다고 했으면 설계의 "반대쪽"과 다르다.
        if (!closingNext.isBlank()) next = closingNext;
        String nextTake = next.isBlank() ? null : next;
        // 배우가 아니라고 한 것(정정·반박)은 노트의 corrections 에 남는다(세션.md, SOMA-602).
        var corrections = mapper.createArrayNode();
        round.corrections().forEach(corrections::add);
        return ConversationRepository.NewNote.threeLayers(nextTake == null ? "observation" : "action", title, quotes, nextTake,
                sourceRevision).withCorrections(corrections);
    }

    /**
     * 한 회차에서 배우가 한 말을 세션.md 칸으로 가른다(SOMA-601·602). 모델을 부르지 않고 숨은 상태 칸의 분류를 읽는다.
     *
     * @param selfLine 배우의 한 줄. 자기 한 줄로 분류된 말이 우선이고, 없으면 한 줄을 청한 직후의 답(요청·반박 제외)
     * @param reason 버릇이 나온 이유. 선택 설명으로 분류된 답이 우선이고, 없으면 파고들기 직후의 답(짧은 답 제외)
     * @param corrections 배우가 아니라고 한 것. "주제: \"원문\"" 꼴
     * @param goal 이번 목표. 상태 칸의 이번 목표 줄, 없으면 설계의 이번 목표. 없으면 {@code null}
     */
    record Round(String selfLine, int selfIndex, String reason, int reasonIndex, List<String> corrections, String goal) {}

    static Round round(JsonNode loop, List<CoachTurnSnapshot> turns) {
        JsonNode statuses = loop.path("statuses");
        String design = LenientJson.asText(loop.path("design"), "");
        String habit = habit(design);
        String selfLine = null;
        int selfIndex = -1;
        String askedLine = null;
        int askedIndex = -1;
        String choice = null;
        int choiceIndex = -1;
        String probe = null;
        int probeIndex = -1;
        List<String> corrections = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String lastAction = "";
        int coachIndex = 0;
        for (int i = 0; i < turns.size(); i++) {
            CoachTurnSnapshot turn = turns.get(i);
            if (turn.byCoach()) {
                lastAction = PracticeLoopRouter.action(LenientJson.asText(statuses.path(coachIndex++), ""));
                continue;
            }
            String text = turn.text() == null ? "" : turn.text().strip();
            if (text.isEmpty() || PracticeLoopRouter.isVague(text)
                    || com.acttub.actingapi.coaching.coach.domain.ClosingIntent.isClosing(text)) continue;
            // 이 답을 받은 다음 코치 턴의 상태 칸이 배우의 말을 분류해 두었다.
            String status = LenientJson.asText(statuses.path(coachIndex), "");
            String kind = PracticeLoopRouter.statusField(status, "배우의 말");
            if (kind.startsWith(PracticeLoopRouter.Kind.SELF_LINE.label)) {
                selfLine = text;
                selfIndex = i;
            } else if (kind.startsWith(PracticeLoopRouter.Kind.CORRECTION.label) || kind.startsWith(PracticeLoopRouter.Kind.PUSHBACK.label)) {
                String topic = PracticeLoopRouter.statusField(status, "피할 것");
                if (topic.isEmpty() || topic.startsWith("없음")) topic = habit;
                if (seen.add(text.replaceAll("[\\s!?.~…ㅠㅜ]+", ""))) {
                    corrections.add((topic.isBlank() ? "" : shorten(topic, 30) + ": ") + "\"" + shorten(text, 80) + "\"");
                }
            } else if (lastAction.startsWith(PracticeLoopRouter.OLD_ASK_LINE) && askedLine == null && !request(kind, text)) {
                // 한 줄을 청한 자리에서 배우가 평가·방법을 청하거나 반박했으면 그 말은 한 줄이 아니다(SOMA-601).
                askedLine = text;
                askedIndex = i;
            } else if (kind.startsWith(PracticeLoopRouter.Kind.CHOICE.label)) {
                choice = text;
                choiceIndex = i;
            } else if (lastAction.startsWith(PracticeLoopRouter.OLD_PROBE) && !lastAction.startsWith(PracticeLoopRouter.OLD_PROBE + "(")
                    && !kind.startsWith(PracticeLoopRouter.Kind.SHORT.label)) {
                // 고르기만 하면 되는 쉬운 질문(파고들기(쉬운))의 답은 이유가 아니다 — "무서워할 쪽이요"가 요약에 올라갔다.
                // 버릇이 언제·왜 나오는지에 대한 배우의 마지막 답.
                probe = text;
                probeIndex = i;
            }
        }
        if (selfLine == null) {
            selfLine = askedLine;
            selfIndex = askedIndex;
        }
        String reason = choice != null ? choice : probe;
        int reasonIndex = choice != null ? choiceIndex : probeIndex;
        return new Round(selfLine, selfIndex, reason, reasonIndex, List.copyOf(corrections), goal(statuses, design));
    }

    /** 이번 목표. 마지막 상태 칸의 이번 목표 줄, 없으면 설계의 이번 목표. "없음"이나 빈 값이면 {@code null}. */
    static String goal(JsonNode statuses, String design) {
        if (statuses != null && statuses.isArray()) {
            for (int i = statuses.size() - 1; i >= 0; i--) {
                String value = PracticeLoopRouter.statusField(LenientJson.asText(statuses.get(i), ""), "이번 목표");
                if (!value.isEmpty() && !value.startsWith("없음")) return value;
            }
        }
        String designed = PracticeLoopRouter.statusField(design, "이번 목표");
        return designed.isEmpty() || designed.startsWith("없음") ? null : designed;
    }

    /** 상태 칸이 분류한 요청·반박·종료. 분류가 없던 옛 대화는 요청을 나타내는 낱말로 가른다. */
    private static final Pattern REQUEST_WORDS = Pattern.compile(
            "평가|장점|단점|방법|예시|설명해|어떻게 해야|부족한|짚어 ?주|(?i:how (?:do|should) i|feedback|example)");

    private static boolean request(String kind, String text) {
        if (kind.startsWith(PracticeLoopRouter.Kind.EVALUATION.label) || kind.startsWith(PracticeLoopRouter.Kind.METHOD.label)
                || kind.startsWith(PracticeLoopRouter.Kind.PUSHBACK.label) || kind.startsWith(PracticeLoopRouter.Kind.CORRECTION.label)
                || kind.startsWith(PracticeLoopRouter.Kind.STOP.label)) return true;
        return kind.isEmpty() && REQUEST_WORDS.matcher(text).find();
    }

    private static final Pattern NEXT_TAKE_PREFIX = Pattern.compile("^(?:지키며|반대로)\\s*:\\s*");

    /** 마지막으로 상태 칸에 적힌 다음 테이크("지키며: …", "반대로: …"). 없거나 "없음"이면 빈 문자열. */
    static String closingNextTake(JsonNode statuses) {
        if (statuses == null || !statuses.isArray()) return "";
        for (int i = statuses.size() - 1; i >= 0; i--) {
            String value = PracticeLoopRouter.statusField(LenientJson.asText(statuses.get(i), ""), "다음 테이크");
            if (value.isEmpty() || value.startsWith("없음")) continue;
            return NEXT_TAKE_PREFIX.matcher(value).replaceFirst("").strip();
        }
        return "";
    }

    /** "없음"·"모름"으로 시작하는 칸 값은 빈 값으로 본다. */
    static String noneAsBlank(String value) {
        if (value == null) return "";
        String v = value.strip();
        return v.startsWith("없음") || v.startsWith("모름") ? "" : v;
    }

    /** 설계의 다음 테이크(버릇의 반대쪽). 없으면 빈 문자열. */
    static String designNextTake(String design) {
        return first(DESIGN_NEXT, design == null ? "" : design);
    }

    private static String shorten(String text, int max) {
        String value = text.strip().replaceAll("[.。]+$", "");
        if (value.codePointCount(0, value.length()) <= max) return value;
        int cut = value.offsetByCodePoints(0, max);
        int space = value.lastIndexOf(' ', cut);
        return (space > max / 2 ? value.substring(0, space) : value.substring(0, cut)).strip() + "…";
    }

    private static final Pattern HABIT_CATEGORY = Pattern.compile("소리\\s*(?:빠르기|말끝|크기|쉬는\\s*곳|강조)|몸");

    /** 설계의 버릇. 모델이 설명 대신 항목 이름("소리 빠르기")을 적었으면 그 항목 줄의 설명을 쓴다. */
    static String habit(String design) {
        String habit = first(DESIGN_HABIT, design);
        if (!HABIT_CATEGORY.matcher(habit).matches()) return habit;
        Matcher line = Pattern.compile("(?m)^\\s*" + Pattern.quote(habit) + "\\s*:\\s*\\[?([^\\]\\n]+)").matcher(design);
        if (!line.find()) return habit;
        String described = line.group(1).split("[.\"“]", 2)[0].strip();
        return described.isBlank() || described.equals("없음") ? habit : described;
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1).strip() : "";
    }
}
