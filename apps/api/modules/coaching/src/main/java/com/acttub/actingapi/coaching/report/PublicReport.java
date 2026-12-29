package com.acttub.actingapi.coaching.report;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * 옛 노트의 공개 스키마. 코치 응답은 실제로 {@code PracticeNote.publicView}가 만든 JSON을 싣는다.
 * 이 선언은 springdoc이 문서를 만들 때 읽고 {@code OpenApiSnapshotIT}가 그 결과를 대조한다.
 */
public final class PublicReport {

    private PublicReport() { }

    public record AnalysisNextTake(String direction, @Schema(_const = "false") boolean tested) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record AnalysisReport(@Schema(_const = "analysis") String reportType, String title, String actorDiscovery,
            String lineMeaning, String timingReason, String targetEffect, AnalysisNextTake nextTake,
            String actingCaution, List<String> evidence, List<String> uncertainties, String sourceHandoffId) { }

    public record EffectiveExperiment(String instruction, @Schema(_const = "true") boolean tested) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ActorTraining(String title, String purpose,
            @Schema(anyOf = {Integer.class, Double.class}) Number durationMinutes, List<String> steps, String focus,
            String successCheck, @Schema(_const = "false") boolean tested) { }

    public record SourceHandoffIds(@Schema(nullable = true) String analysis, String expression) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ExpressionReport(@Schema(_const = "expression") String reportType, String title, String blockedPoint,
            String expressionCore, String lineMeaning, String timingReason, String playableAction,
            EffectiveExperiment effectiveExperiment, String observedChange, String nextTake, String actingTrap,
            ActorTraining actorTraining, List<String> evidence, List<String> actorWords, List<String> uncertainties,
            SourceHandoffIds sourceHandoffIds) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record BlockedReport(@Schema(_const = "blocked") String reportType,
            @Schema(allowableValues = { "confirmed_analysis_handoff_required", "confirmed_expression_handoff_required" })
            String reason) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteRecordRef(String recordId, @Schema(minimum = "1", exclusiveMinimum = false) int version,
            @Schema(minimum = "1", exclusiveMinimum = false) long durationMs) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteDirection(String text,
            @Schema(allowableValues = {"actor_stated", "actor_selected", "coach_proposed"}) String origin) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteFocus(String label, @Schema(nullable = true) Long startMs,
            @Schema(nullable = true) Long endMs, @Schema(nullable = true) String quote) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNotePractice(String proposalId,
            @Schema(allowableValues = {"proposed", "selected"}) String selection, String instruction, String comparison,
            @Schema(nullable = true) String keep) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteResult(
            @Schema(allowableValues = {"closer", "further", "mixed", "same", "unclear"}) String direction,
            String statement, @Schema(_const = "actor_report") String basis) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteAttempt(String attemptId, String proposalId, String instruction,
            @Schema(allowableValues = {"unknown", "not_tried", "reported_tried"}) String execution,
            @Schema(nullable = true) PracticeNoteResult result) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PracticeNoteEvidence(String id,
            @Schema(allowableValues = {"video_utterance", "video_observation", "record_limitation"}) String kind,
            String text, @Schema(nullable = true) Long startMs, @Schema(nullable = true) Long endMs) { }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PublicPracticeNote(@Schema(_const = "acttub.public_practice_note.v1") String schemaVersion,
            @Schema(_const = "practice_note") String reportType, String noteId,
            @Schema(minimum = "1", exclusiveMinimum = false) int revision, String title,
            @Schema(nullable = true) String summary,
            @Schema(allowableValues = {"action", "observation", "record_only"}) String mode,
            @Schema(allowableValues = {"actor_finished", "turn_budget", "interrupted", "system_failure"})
            String endReason,
            @Schema(nullable = true) PracticeNoteRecordRef recordRef,
            @Schema(allowableValues = {"draft", "saved"}) String lifecycle,
            @Schema(nullable = true) PracticeNoteDirection direction, @Schema(nullable = true) PracticeNoteFocus focus,
            @Schema(nullable = true) String reading, @Schema(nullable = true) PracticeNotePractice practice,
            List<PracticeNoteAttempt> attempts, List<String> openPoints, List<PracticeNoteEvidence> evidence) { }
}
