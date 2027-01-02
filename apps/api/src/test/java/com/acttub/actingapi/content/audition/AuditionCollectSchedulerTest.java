package com.acttub.actingapi.content.audition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 오디션 수집 예약: 정해진 시각 수집과 시작 직후 오래된 경우의 수집 모두 실패를 보고만 한다. */
class AuditionCollectSchedulerTest {
    final AuditionService auditions = mock(AuditionService.class);
    final RecordingFailureReporter failures = new RecordingFailureReporter();
    final AuditionCollectScheduler scheduler = new AuditionCollectScheduler(auditions, failures);

    @Test void bothCollectionsReportTheirOwnFailure() {
        doThrow(new IllegalStateException("source down")).when(auditions).collect();
        doThrow(new IllegalStateException("source down")).when(auditions).collectIfStale();
        scheduler.collect();
        scheduler.collectAfterStartupIfStale();
        assertThat(failures.contexts()).containsExactly(
                "AuditionCollectScheduler.collect", "AuditionCollectScheduler.collectAfterStartupIfStale");
    }

    @Test void itRunsUnlessSwitchedOff() {
        var runner = new ApplicationContextRunner().withUserConfiguration(AuditionCollectScheduler.class)
                .withBean(AuditionService.class, () -> auditions)
                .withBean(FailureReporter.class, () -> failures);
        runner.run(context -> assertThat(context).hasSingleBean(AuditionCollectScheduler.class));
        runner.withPropertyValues("AUDITION_ENABLED=false")
                .run(context -> assertThat(context).doesNotHaveBean(AuditionCollectScheduler.class));
    }

    @Test void successfulCollectionsReportNothing() {
        scheduler.collect();
        scheduler.collectAfterStartupIfStale();
        assertThat(failures.reports()).isEmpty();
    }
}
