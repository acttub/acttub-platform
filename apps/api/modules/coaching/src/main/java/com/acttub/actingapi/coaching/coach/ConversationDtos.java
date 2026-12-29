package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.ConversationRepository.ConversationView;
import com.acttub.actingapi.coaching.coach.ConversationRepository.NoteView;
import com.acttub.actingapi.coaching.report.PracticeNote;
import com.acttub.actingapi.coaching.report.PublicReport.AnalysisReport;
import com.acttub.actingapi.coaching.report.PublicReport.ExpressionReport;
import com.acttub.actingapi.coaching.report.PublicReport.PublicPracticeNote;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.json.JsonMapper;

final class ConversationDtos {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();
    private ConversationDtos() {
    }

    /** 대화 시작. 분석이 끝난 회차에서만 연다. */
    record CoachStartRequest(@NotNull UUID practiceId, @NotNull UUID requestId) {
    }

    /** 배우의 답. 300자까지이고 "그만"이라고 쓰면 언제든 마친다. */
    record CoachReplyRequest(
            @NotNull UUID conversationId,
            @NotNull UUID requestId,
            @NotBlank @Size(max = ConversationService.ACTOR_TEXT_MAX_CHARS) String text,
            @Schema(nullable = true) Long revision) {
    }

    /** 닫힌 대화를 이어 간다(SOMA-782). revision 을 주면 화면이 본 상태와 다를 때 409 conversation_conflict 다. */
    record CoachContinueRequest(@Schema(nullable = true) Long revision) {
    }

    /** 대화의 한 턴. 저장은 옛 값과 같은 {@code ai} 이고 화면에는 {@code coach} 로 보인다. */
    record CoachTurn(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int turnIndex,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String role,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String text,
            @Schema(nullable = true) Instant createdAt) {
    }

    /**
     * 대화의 현재 상태. {@code coach_reply_count} 와 {@code reply_limit} 으로 화면이 남은 응답 수와 마무리
     * 예고를 그린다(상한은 시작 응답을 포함한다).
     */
    record CoachConversation(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(nullable = true) UUID practiceId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
            @Schema(nullable = true) String closeReason,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long revision,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int coachReplyCount,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int replyLimit,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CoachTurn> messages,
            @Schema(nullable = true) Instant createdAt,
            @Schema(nullable = true, description = "목적별 코칭(SOMA-719)의 버튼·장면·카드. 목적 없이 시작한 대화는 null")
            CoachPurpose purpose,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "목적 없는 질문 대화에서 지금 코치 질문 아래에 보일 예시 답(0~2개, 배우 말투). 목적별 코칭은 purpose.choices 를 쓰고 이 값은 빈 목록이다")
            List<String> answerExamples) {

        static CoachConversation of(ConversationService.Turn turn) {
            return new CoachConversation(
                    turn.conversationId(), null, turn.status(), turn.closeReason(), turn.revision(),
                    turn.coachReplyCount(), turn.replyLimit(),
                    turn.turns().stream()
                            .map(item -> new CoachTurn(item.turnIndex(), item.role(), item.text(), item.createdAt()))
                            .toList(),
                    null,
                    CoachPurpose.of(turn.purpose()),
                    turn.answerExamples());
        }

        static CoachConversation of(ConversationView view, int replyLimit) {
            int coachReplies = (int) view.turns().stream().filter(turn -> "coach".equals(turn.role())).count();
            return new CoachConversation(
                    view.id(), view.practiceId(), view.status(), view.closeReason(), view.revision(),
                    coachReplies, replyLimit,
                    view.turns().stream()
                            .map(item -> new CoachTurn(item.turnIndex(), item.role(), item.text(), item.createdAt()))
                            .toList(),
                    view.createdAt(),
                    CoachPurpose.of(view.purpose()),
                    view.answerExamples());
        }
    }

    /**
     * 목적별 코칭(SOMA-719). 화면은 서버가 준 것을 그대로 그린다. {@code choices} 는 이번 코치 답 아래의 답 버튼이고, 누르면
     * 그 {@code label} 을 배우 답으로 보낸다(직접 쓰기는 화면이 늘 함께 둔다). 정리 뒤에는 빈 목록이다.
     */
    record CoachPurpose(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"evaluate", "stuck", "character", "concern"}) String purpose,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "evaluate: card·method·wrap / stuck: reason·line·seen·method·wrap / character: view·cell·wrap"
                            + " / 영상 없이 말로(SOMA-745) stuck: reason·line·method·wrap, character: view·cell·wrap, concern: concern·need·wrap")
            String step,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CoachChoice> choices,
            @Schema(nullable = true, description = "AI가 영상에서 알아본 장면") CoachScene scene,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "AI가 받아 적은 대사와 영상 시간(초)")
            List<CoachLine> lines,
            @Schema(nullable = true, description = "평가 받기의 결과 카드") CoachResultCard card,
            @Schema(nullable = true, description = "인물 이해하기의 인물 카드") CoachCharacterCard characterCard) {

        static CoachPurpose of(PurposeView view) {
            if (view == null) return null;
            return new CoachPurpose(view.purpose(), view.step(),
                    view.choices().stream().map(c -> new CoachChoice(c.label(), c.at())).toList(),
                    view.scene() == null ? null
                            : new CoachScene(view.scene().situation(), view.scene().character(), view.scene().partner()),
                    view.lines().stream().map(l -> new CoachLine(l.at(), l.text())).toList(),
                    view.card() == null ? null : new CoachResultCard(CoachResultCardItem.of(view.card().good()),
                            CoachResultCardItem.of(view.card().issue()), CoachResultCardItem.of(view.card().next())),
                    view.characterCard() == null ? null : new CoachCharacterCard(view.characterCard().cells().stream()
                            .map(c -> new CoachCharacterCell(c.key(), c.label(), c.value(), c.source())).toList()));
        }
    }

    /** 답 버튼. {@code at} 은 그 버튼이 가리키는 영상 시간(초)이고 없으면 null 이다. */
    record CoachChoice(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
            @Schema(nullable = true) Integer at) {
    }

    /** 모르는 칸은 빈 문자열이다. */
    record CoachScene(String situation, String character, String partner) {
    }

    record CoachLine(int at, String text) {
    }

    /** 칸이 없으면 null 이다. */
    record CoachResultCard(
            @Schema(nullable = true, description = "잘 된 곳") CoachResultCardItem good,
            @Schema(nullable = true, description = "아쉬운 곳") CoachResultCardItem issue,
            @Schema(nullable = true, description = "다음 테이크") CoachResultCardItem next) {
    }

    record CoachResultCardItem(
            @Schema(nullable = true) Integer at,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String text) {

        static CoachResultCardItem of(PurposeView.CardItem item) {
            return item == null ? null : new CoachResultCardItem(item.at(), item.text());
        }
    }

    record CoachCharacterCard(List<CoachCharacterCell> cells) {
    }

    /** {@code key}: who·before·relation·want·obstacle·action. {@code source}: 내 말·같이 찾음·영상·대본. */
    record CoachCharacterCell(String key, String label, String value, String source) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record CoachNoteQuote(String quote, @Schema(allowableValues = {"actor", "observation"}) String kind,
            String sourceRef) { }

    /** Pro 「대사별로 본 것」 한 항목(SOMA-900). {@code line} 대사·순간, {@code seen} 코치가 본 것, {@code try} 다음 테이크에 해 볼 것. */
    @Schema(name = "CoachNoteLine")
    record LineNote(String line, String seen, @JsonProperty("try") @Schema(name = "try") String tryNext) { }

    /**
     * 연습 노트. {@code kind} 는 성공·실패 표시가 아니다 — 기존 갈래는 analysis·expression, 신형은
     * action·observation·record_only 다. 초점 없이 끝난 record_only 의 제목은 NULL 이다.
     *
     * @param report 저장한 원문에서 만든 공개 응답. 내부 출처 목록과 대화 상태는 노출하지 않는다
     * @param myRating 이 사람이 이 노트에 남긴 평가. 없으면 null. 노트 조회만 채운다 — 코치 응답에 실린 노트는
     *        방금 만든 것이라 언제나 null 이다
     */
    record CoachNote(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID conversationId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String format,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String kind,
            @Schema(nullable = true) String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CoachNoteQuote> summaryQuotes,
            @Schema(nullable = true) String nextTake,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> actorWords,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> corrections,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> tags,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean fallback,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sourceRevision,
            @Schema(nullable = true, anyOf = {AnalysisReport.class, ExpressionReport.class, PublicPracticeNote.class}) JsonNode report,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
            @Schema(nullable = true) NoteRatingDtos.NoteRating myRating,
            @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Pro 의 대사별로 본 것. 없으면 빈 배열") List<LineNote> lineNotes) {

        static CoachNote of(NoteView view) {
            return of(view, null);
        }

        static CoachNote of(NoteView view, NoteRatingDtos.NoteRating myRating) {
            return view == null
                    ? null
                    : new CoachNote(
                            view.id(), view.conversationId(), view.format(), view.kind(), view.title(),
                            JSON.convertValue(view.summaryQuotes(), new TypeReference<List<CoachNoteQuote>>() { }),
                            view.nextTake(), strings(view.actorWords()), strings(view.corrections()),
                            strings(view.tags()), view.fallback(), view.sourceRevision(),
                            PracticeNote.publicView(view.legacyReport()),
                            view.createdAt(),
                            myRating,
                            lineNotes(view.lineNotes()));
        }

        private static List<LineNote> lineNotes(JsonNode value) {
            if (value == null || !value.isArray()) return List.of();
            return JSON.convertValue(value, new TypeReference<List<LineNote>>() { });
        }

        private static List<String> strings(JsonNode value) {
            return JSON.convertValue(value, new TypeReference<List<String>>() { });
        }
    }

    /** 한 턴의 결과 — 대화의 현재 상태, 이번 코치 응답, 그리고 종료라면 노트. */
    record CoachTurnResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) CoachConversation conversation,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String message,
            @Schema(nullable = true) CoachNote note) {

        static CoachTurnResult of(ConversationService.Turn turn) {
            return new CoachTurnResult(
                    CoachConversation.of(turn), turn.coachMessage(), CoachNote.of(turn.note()));
        }
    }
}
