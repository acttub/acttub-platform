package com.acttub.actingapi.community.challenge.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;

/** 챌린지 AI 리포트의 모델 호출이 계량 기록으로 Langfuse 에 간다(SOMA-1331). */
class ChallengeReportWorkerTelemetryTest {
    private static final Instant NOW = Instant.parse("2026-12-18T03:00:00Z");
    private final AiJobLedger ledger = mock(AiJobLedger.class);
    private final AiReportRepository reports = mock(AiReportRepository.class);
    private final ChallengeReportModel model = mock(ChallengeReportModel.class);
    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final ChallengeReportWorker worker = new ChallengeReportWorker(ledger, reports, model,
            Clock.fixed(NOW, ZoneOffset.UTC), mock(FailureReporter.class), telemetry);
    private final UUID user = UUID.randomUUID();
    private final AiReportRepository.Video mine = new AiReportRepository.Video("videos/u/mine.mp4", "video/mp4", 20_000);

    private void claimed() {
        UUID job = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        when(ledger.claimNext(eq(ChallengeReportWorker.KIND), any(), eq(ChallengeReportWorker.LEASE), eq(NOW), anyBoolean()))
                .thenReturn(new AiJobLedger.Claimed(job, user, entry, 1, null));
        when(reports.material(job, entry)).thenReturn(new AiReportRepository.Material("가지 마", mine, List.of()));
    }

    @Test void theModelCallIsMeteredWithTheRequesterForTheProTag() {
        claimed();
        when(model.generate(eq(mine), any(), anyString()))
                .thenReturn(new ChallengeReportModel.Output("{}", "gemini-3-flash-preview", LlmTokens.of(20000, 900, 20900)));

        worker.runOnce(NOW);

        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.CHALLENGE_AI_REPORT);
            assertThat(call.userId()).isEqualTo(user);
            assertThat(call.model()).isEqualTo("gemini-3-flash-preview");
            assertThat(call.tokens()).isEqualTo(LlmTokens.of(20000, 900, 20900));
            assertThat(call.input()).isEmpty();
            assertThat(call.output()).isEmpty();
            assertThat(call.failed()).isFalse();
        });
    }

    @Test void aFailedModelCallIsMeteredWithItsKind() {
        claimed();
        when(model.generate(eq(mine), any(), anyString())).thenThrow(new IllegalStateException("video processing timed out"));

        worker.runOnce(NOW);

        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.CHALLENGE_AI_REPORT);
            assertThat(call.errorMessage()).isEqualTo("IllegalStateException");
        });
    }
}
