package com.acttub.actingapi.coaching.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.ActorProfile;
import com.acttub.actingapi.coaching.coach.CoachProfile;
import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 0.1.0 기억 갱신 워커가 실패를 어떻게 넘기는지 (practice.memory 「예외」, CONTRACT §5-7). */
class ActorMemoryUpdateWorkerTest {
    private static final Instant NOW = Instant.parse("2026-10-20T03:00:00Z");
    private static final UUID JOB = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID PRACTICE = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    private final ActorMemoryUpdates updates = mock(ActorMemoryUpdates.class);
    private final List<Map<String, String>> completed = new ArrayList<>();
    private final RecordingFailureReporter reporter = new RecordingFailureReporter();
    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final List<String> prompts = new ArrayList<>();
    private final CoachProfile profiles = userId ->
            new ActorProfile("김배우", "선택 안 함", 25, List.of("연극"), "5년 이상", "전문 배우");
    private String generated = MemoryExtractorFilterTest.said("{\"goal\":\"문 앞에서 멈추지 않기\"}");
    private String generatedProfile = "{}";

    private ActorMemoryUpdateWorker worker(MutableClock clock) {
        return new ActorMemoryUpdateWorker(updates, new MemoryExtractor(reporter), profiles, (system, user) -> {
            prompts.add(user);
            return new GeneratedText(CoachingProfileWriter.SYSTEM_PROMPT.equals(system) ? generatedProfile : generated,
                    null, "test-model");
        }, clock, reporter, telemetry);
    }

    private ActorMemoryUpdateWorker worker() {
        return worker(new MutableClock(NOW));
    }

    private void claim(MemoryUpdateMaterial material) {
        when(updates.claim(any(), any(), any()))
                .thenReturn(new ActorMemoryUpdates.Claimed(JOB, USER, PRACTICE, 0)).thenReturn(null);
        when(updates.material(PRACTICE)).thenReturn(material);
        when(updates.complete(any(), any(), any(), any())).thenAnswer(call -> {
            Map<String, String> values = call.getArgument(2);
            completed.add(new LinkedHashMap<>(values));
            return List.copyOf(values.keySet());
        });
    }

    private void failCompletion(RuntimeException failure) {
        claim(material());
        doThrow(failure).when(updates).complete(any(), any(), any(), any());
    }

    private void assertReleased(String... expected) {
        var reasons = ArgumentCaptor.forClass(String.class);
        verify(updates, times(expected.length)).release(any(), any(), reasons.capture(), any());
        assertThat(reasons.getAllValues()).containsExactly(expected);
    }

    @Test
    void idleSweepRunsAtMostEveryTenMinutesAndOneFailingRoundDoesNotStopTheOthers() {
        UUID broken = UUID.randomUUID();
        when(updates.idle(any())).thenReturn(List.of(
                new ActorMemoryUpdates.Idle(USER, broken), new ActorMemoryUpdates.Idle(USER, PRACTICE)));
        when(updates.appendAvoid(eq(USER), eq(broken), any())).thenThrow(new IllegalStateException("avoid failed"));
        MutableClock clock = new MutableClock(NOW);
        ActorMemoryUpdateWorker worker = worker(clock);

        int first = worker.sweepIdle();
        clock.advance(Duration.ofMinutes(9));
        int tooSoon = worker.sweepIdle();
        clock.advance(Duration.ofMinutes(1));
        int afterInterval = worker.sweepIdle();

        assertThat(first).isEqualTo(2);
        assertThat(tooSoon).isZero();
        assertThat(afterInterval).isEqualTo(2);
        var scheduled = ArgumentCaptor.forClass(UUID.class);
        verify(updates, times(2)).schedule(eq(USER), scheduled.capture(), any());
        assertThat(scheduled.getAllValues()).containsExactly(PRACTICE, PRACTICE);
        assertThat(reporter.contexts()).containsExactly(
                "ActorMemoryUpdateWorker.sweepIdle operation_id=" + broken,
                "ActorMemoryUpdateWorker.sweepIdle operation_id=" + broken);
    }

    @Test
    void jobWhosePracticeIsGoneCompletesWithNothingWithoutCallingTheModel() {
        claim(null);

        boolean ran = worker().runOnce(NOW);

        assertThat(ran).isTrue();
        assertThat(completed).containsExactly(Map.of());
        assertThat(prompts).isEmpty();
        assertThat(worker().runOnce(NOW)).isFalse();
    }

    @Test
    void extractionWithoutUsageIsRecordedWithUnknownTokens() {
        claim(material());

        worker().runOnce(NOW);

        assertThat(completed).containsExactly(Map.of("goal", "문 앞에서 멈추지 않기"));
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.tokens()).isEqualTo(LlmTokens.unknown());
            assertThat(call.model()).isEqualTo("test-model");
            assertThat(call.metadata()).containsEntry("operation_id", JOB.toString());
            assertThat(call.prompt()).isEqualTo(MemoryExtractor.TEMPLATE);
        });
    }

    @Test
    void theRecordHidesTheActorNameThatTheModelStillSees() {
        claim(material());
        generated = MemoryExtractorFilterTest.said("{\"goal\":\"김배우답게 문 앞에서 멈추지 않기\"}");

        worker().runOnce(NOW);

        assertThat(completed).containsExactly(Map.of("goal", "김배우답게 문 앞에서 멈추지 않기"));
        assertThat(telemetry.calls()).singleElement().satisfies(call ->
                assertThat(call.output()).contains("[redacted]답게 문 앞에서 멈추지 않기").doesNotContain("김배우"));
    }

    @Test
    void lostLeaseOnCompletionIsReportedAndNotReleased() {
        failCompletion(new LeaseOwnershipException("lease lost"));

        worker().runOnce(NOW);

        assertReleased();
        assertThat(reporter.reports()).singleElement().satisfies(report -> {
            assertThat(report.failure()).hasMessage("lease lost");
            assertThat(report.context()).isEqualTo("ActorMemoryUpdateWorker.complete operation_id=" + JOB);
        });
    }

    /** 서버가 꺼지며 끊긴 갱신은 실패가 아니다 — 보고 없이 사유 shutdown 으로 대기로 돌린다(SOMA-1332). */
    @Test
    void anUpdateCutOffByShutdownIsReleasedWithoutAReport() {
        failCompletion(new IllegalStateException("model call was interrupted", new InterruptedException()));

        worker().runOnce(NOW);

        assertReleased("shutdown");
        assertThat(reporter.reports()).isEmpty();
    }

    /** 모델 읽기 시간 초과는 InterruptedIOException 이지만 배포 종료가 아니다 — 실패로 보고한다. */
    @Test
    void aReadTimeoutIsReportedNotTakenForAShutdown() {
        failCompletion(new IllegalStateException("model call failed", new SocketTimeoutException("Read timed out")));

        worker().runOnce(NOW);

        assertReleased("memory_update_failed");
        assertThat(reporter.contexts()).containsExactly("ActorMemoryUpdateWorker.update operation_id=" + JOB);
    }

    /** OkHttp 의 호출 시한("timeout")처럼 SocketTimeoutException 이 아닌 InterruptedIOException 도 배포 종료가 아니다. */
    @Test
    void aCallTimeoutIsReportedNotTakenForAShutdown() {
        failCompletion(new IllegalStateException("model call failed", new InterruptedIOException("timeout")));

        worker().runOnce(NOW);

        assertReleased("memory_update_failed");
        assertThat(reporter.contexts()).containsExactly("ActorMemoryUpdateWorker.update operation_id=" + JOB);
    }

    /** 인터럽트된 스레드에 연결을 내주지 않는 DB 풀에서도 끊긴 갱신은 반납된다. 반납 뒤 인터럽트 표시는 되살아 있다. */
    @Test
    void aShutdownReleaseReachesAStoreThatRefusesInterruptedThreads() {
        failCompletion(new IllegalStateException("model call was interrupted", new InterruptedException()));
        doAnswer(call -> {
            // Hikari는 인터럽트 표시가 남아 있으면 연결을 내주지 않는다.
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("Interrupted during connection acquisition");
            }
            return null;
        }).when(updates).release(any(), any(), any(), any());

        boolean interruptedAfter;
        Thread.currentThread().interrupt();
        try {
            worker().runOnce(NOW);
        } finally {
            interruptedAfter = Thread.interrupted();
        }

        assertThat(interruptedAfter).isTrue();
        assertReleased("shutdown");
        assertThat(reporter.reports()).isEmpty();
    }

    @Test
    void failedUpdateIsReleasedAndALeaseLostWhileReleasingIsReportedToo() {
        failCompletion(new IllegalStateException("db down"));
        doThrow(new LeaseOwnershipException("lease lost while failing"))
                .when(updates).release(any(), any(), any(), any());

        worker().runOnce(NOW);

        assertReleased("memory_update_failed");
        assertThat(reporter.contexts()).containsExactly(
                "ActorMemoryUpdateWorker.update operation_id=" + JOB,
                "ActorMemoryUpdateWorker.release operation_id=" + JOB);
    }

    @Test
    void everyUpdateAlsoRewritesTheCoachingProfileWhenThereIsEnoughEvidence() {
        claim(material());
        when(updates.profileMaterial(USER, NOW)).thenReturn(evidence());
        generatedProfile = """
                {"length": 100, "summary": "이 배우는 이유를 함께 들을 때 납득했고, 질문만 이어질 때 \\"그래서 어떻게요?\\"라고 되물었다.",
                 "first_question": "첫 질문은 장면 전체에서 [인물]이 [상대]에게 바라는 것을 열어서 묻는다.",
                 "when_asked": "배우가 \\"어떻게요?\\"라고 물으면 질문으로 돌리지 않고 방법부터 한 문장으로 답한다.",
                 "never_say": ["좋은 질문이에요"]}
                """;

        worker().runOnce(NOW);

        assertThat(completed).singleElement().satisfies(written -> {
            assertThat(written).containsEntry("goal", "문 앞에서 멈추지 않기");
            var coaching = com.acttub.actingapi.coaching.coach.ActorCoaching.parse(written.get("coaching_profile"));
            assertThat(coaching.neverSay()).containsExactly("좋은 질문이에요");
            assertThat(coaching.summary()).startsWith("이 배우는 이유를 함께 들을 때");
            assertThat(coaching.personaText()).startsWith("[이 배우에게 맞춘 코칭]\n")
                    .contains("- 이 배우에게는 다음 말을 한 번도 쓰지 않는다: \"좋은 질문이에요\".");
        });
        assertThat(telemetry.calls()).extracting(call -> call.metadata().get("memory_part"))
                .containsExactly("fields", "coaching_profile");
    }

    /** 맞춤 코칭을 쓰다 끊겨도 맞춤 코칭 없이 완료로 닫지 않는다 — 보고 없이 대기로 돌려 다음 서버가 다시 갱신한다(SOMA-1332). */
    @Test
    void anUpdateCutOffWhileWritingTheCoachingProfileIsReleasedWithoutAReport() {
        claim(material());
        when(updates.profileMaterial(USER, NOW))
                .thenThrow(new IllegalStateException("model call was interrupted", new InterruptedException()));

        worker().runOnce(NOW);

        assertThat(completed).isEmpty();
        assertReleased("shutdown");
        assertThat(reporter.reports()).isEmpty();
    }

    @Test
    void aFailingCoachingProfileStillSavesTheFields() {
        claim(material());
        when(updates.profileMaterial(USER, NOW))
                .thenThrow(new IllegalStateException("profile read failed"));

        worker().runOnce(NOW);

        assertThat(completed).containsExactly(Map.of("goal", "문 앞에서 멈추지 않기"));
        assertThat(reporter.contexts()).containsExactly("ActorMemoryUpdateWorker.profile operation_id=" + JOB);
    }

    @Test
    void withoutEnoughEvidenceTheProfileModelIsNotCalled() {
        claim(material());
        when(updates.profileMaterial(USER, NOW)).thenReturn(
                new ProfileMaterial(USER, List.of(conversation(1, null, List.of())), Map.of(), null, List.of()));

        worker().runOnce(NOW);

        assertThat(completed).containsExactly(Map.of("goal", "문 앞에서 멈추지 않기"));
        assertThat(telemetry.calls()).hasSize(1);
    }

    private static ProfileMaterial evidence() {
        return new ProfileMaterial(USER, List.of(conversation(2, null, List.of()), conversation(3, "helpful", List.of())),
                Map.of("tone", "짧게 존댓말로 답한다"), null, List.of());
    }

    private static ProfileMaterial.Conversation conversation(int replies, String rating, List<String> corrections) {
        List<ProfileMaterial.Turn> turns = new ArrayList<>();
        turns.add(new ProfileMaterial.Turn("ai", "좋은 질문이에요. 이 장면에서 상대에게 무엇을 바라요?"));
        for (int i = 0; i < replies; i++) {
            turns.add(new ProfileMaterial.Turn("actor", "그래서 어떻게요?"));
        }
        return new ProfileMaterial.Conversation("2026-10-20", "user_ended", replies, turns, rating, null, corrections);
    }

    private static MemoryUpdateMaterial material() {
        return new MemoryUpdateMaterial(USER, PRACTICE, "목표", "분석", "캐릭터 분석", null,
                List.of(), List.of("문이 무거워요"), List.of());
    }
}
