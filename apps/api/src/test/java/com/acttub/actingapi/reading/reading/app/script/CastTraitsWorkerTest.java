package com.acttub.actingapi.reading.reading.app.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.ledger.LeaseOwnershipException;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.schema.CharacterAgeBand;
import com.acttub.actingapi.platform.schema.CharacterGender;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptDraft;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;

/** reading.script 「나누기 작업」: 나눈 대본의 성별을 물어 채우는 일이 끝나는 길 — 채움, 물을 것 없음, 취소, 모델 실패, lease 를 잃음, 서버 종료. */
class CastTraitsWorkerTest {
    final AiJobLedger ledger = mock(AiJobLedger.class);
    final ScriptImportRepository imports = mock(ScriptImportRepository.class);
    final RecordingFailureReporter failures = new RecordingFailureReporter();
    final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    final MutableClock clock = new MutableClock(Instant.parse("2026-10-20T00:00:00Z"));
    final List<Duration> pauses = new ArrayList<>();
    final UUID job = UUID.randomUUID();
    final UUID importId = UUID.randomUUID();
    final UUID user = UUID.randomUUID();
    final UUID jisu = UUID.randomUUID();
    final UUID minho = UUID.randomUUID();

    CastTraitsWorker worker(TextGenerator generator) {
        return new CastTraitsWorker(ledger, imports, generator, telemetry, failures, clock).pausingWith(pauses::add);
    }

    CastTraitsWorker answering(String answer) {
        return worker((instructions, input) -> new GeneratedText(answer, null, "test"));
    }

    void claimed(int attempts, ScriptImportRepository.Cast cast) {
        when(ledger.claimNext(eq(CastTraitsWorker.KIND), any(), eq(CastTraitsWorker.LEASE), any(), eq(true)))
                .thenReturn(new AiJobLedger.Claimed(job, user, importId, attempts, null));
        when(imports.cast(job, importId)).thenReturn(cast);
    }

    ScriptImportRepository.Cast cast(String first, CharacterTraits... traits) {
        return new ScriptImportRepository.Cast(List.of(jisu, minho), new ScriptDraft("", "", "", List.of(first, "민호"),
                List.of(new ScriptDraft.Line(1, "dialogue", 0, "왔어?"), new ScriptDraft.Line(2, "dialogue", 1, "응.")), List.of(traits)));
    }

    @Test void theAnswerFillsOnlyTheCharactersThatWereAsked() {
        claimed(1, cast("지수", CharacterTraits.UNKNOWN, new CharacterTraits(CharacterGender.MALE, null)));
        assertThat(answering("지수\tf\tyoung\n민호\tf\tsenior\n없는 배역\tm\tadult").runOnce()).isTrue();
        verify(imports).fillTraits(eq(job), any(), eq(user),
                eq(Map.of(jisu, new CharacterTraits(CharacterGender.FEMALE, CharacterAgeBand.YOUNG))), eq(clock.instant()));
        assertThat(telemetry.calls()).singleElement().satisfies(call -> assertThat(call.input()).contains("## 지수").doesNotContain("## 민호"));
        assertThat(failures.reports()).isEmpty();
    }

    @Test void aScriptWhoseGendersAreKnownIsClosedWithoutTheModel() {
        CharacterTraits known = new CharacterTraits(CharacterGender.MALE, null);
        claimed(1, cast("지수", known, known));
        assertThat(answering("").runOnce()).isTrue();
        verify(imports).fillTraits(eq(job), any(), eq(user), eq(Map.of()), any());
        assertThat(telemetry.calls()).isEmpty();
    }

    @Test void everyRecordedPromptIsTheSameFixedTemplateWhateverTheScriptSays() {
        for (String name : List.of("김비밀", "박비밀")) {
            claimed(1, cast(name, CharacterTraits.UNKNOWN, CharacterTraits.UNKNOWN));
            answering("").runOnce();
        }
        assertThat(telemetry.calls()).hasSize(2).allSatisfy(call -> {
            assertThat(call.input()).contains("비밀");
            assertThat(call.prompt().name()).isEqualTo("script.cast");
            assertThat(call.prompt().text()).doesNotContain("비밀");
        });
        assertThat(telemetry.calls()).extracting(call -> call.prompt()).containsOnly(telemetry.calls().getFirst().prompt());
    }

    @Test void nothingToClaimMeansNoWork() {
        assertThat(answering("").runOnce()).isFalse();
    }

    @Test void aScriptThatIsGoneClosesTheJob() {
        claimed(1, null);
        assertThat(answering("").runOnce()).isTrue();
        verify(imports).cancel(eq(job), any(), eq(clock.instant()));
        verify(imports, never()).fillTraits(any(), any(), any(), any(), any());
        assertThat(telemetry.calls()).isEmpty();
    }

    @Test void aModelThatKeepsFailingLeavesTheGendersUnknown() {
        claimed(1, cast("지수", CharacterTraits.UNKNOWN, CharacterTraits.UNKNOWN));
        worker((instructions, input) -> {
            throw new IllegalStateException("model down");
        }).runOnce();
        assertThat(pauses).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(telemetry.calls()).hasSize(3);
        verify(ledger).fail(eq(job), any(), eq("failed"), any());
        verify(imports, never()).fillTraits(any(), any(), any(), any(), any());
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.context()).startsWith("CastTraitsWorker.run");
        });
    }

    @Test void losingTheLeaseIsReportedOnly() {
        claimed(1, cast("지수", CharacterTraits.UNKNOWN, CharacterTraits.UNKNOWN));
        doThrow(new LeaseOwnershipException("lost")).when(imports).fillTraits(any(), any(), any(), any(), any());
        assertThat(answering("").runOnce()).isTrue();
        assertThat(failures.contexts()).singleElement().asString().startsWith("CastTraitsWorker.complete");
        verify(ledger, never()).fail(any(), any(), any(), any());

        failures.clear();
        doThrow(new IllegalStateException("db is down")).when(imports).fillTraits(any(), any(), any(), any(), any());
        doThrow(new LeaseOwnershipException("lost")).when(ledger).fail(any(), any(), any(), any());
        answering("").runOnce();
        assertThat(failures.contexts()).hasSize(2);
        assertThat(failures.contexts().get(0)).startsWith("CastTraitsWorker.run");
        assertThat(failures.contexts().get(1)).startsWith("CastTraitsWorker.release");
    }

    /** 배포로 서버가 꺼지며 끊긴 작업은 실패로 닫지 않고 대기로 돌려 다음 서버가 다시 묻게 한다(SOMA-930). */
    @Test void aJobCutOffByShutdownIsReleasedNotFailed() {
        claimed(1, cast("지수", CharacterTraits.UNKNOWN, CharacterTraits.UNKNOWN));
        assertThat(worker(CastTraitsWorkerTest::cutOff).runOnce()).isTrue();
        assertThat(Thread.interrupted()).as("인터럽트 표시는 되살린다").isTrue();
        verify(ledger).release(eq(job), any(), eq("shutdown"), any());
        verify(ledger, never()).fail(any(), any(), any(), any());
        assertThat(failures.reports()).isEmpty();
    }

    @Test void aJobCutOffOnItsLastAttemptIsClosedBecauseNobodyWouldClaimItAgain() {
        claimed(AiJobLedger.MAX_ATTEMPTS, cast("지수", CharacterTraits.UNKNOWN, CharacterTraits.UNKNOWN));
        worker(CastTraitsWorkerTest::cutOff).runOnce();
        assertThat(Thread.interrupted()).isTrue();
        verify(ledger, never()).release(any(), any(), any(), any());
        verify(ledger).fail(eq(job), any(), eq("failed"), any());
    }

    private static GeneratedText cutOff(String instructions, String input) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("OpenAI 호출이 중단됐습니다.", new InterruptedException());
    }
}
