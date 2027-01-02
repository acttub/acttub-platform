package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;

import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.support.RecordingFailureReporter;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 발음 보고서는 채점 서비스 주소가 있을 때만 켜진다(SOMA-606). */
class PronunciationConfigurationTest {
    final PronunciationConfiguration configuration = new PronunciationConfiguration();

    @Test
    void 채점_주소가_있으면_켜진다() {
        PronunciationSettings on = configuration.pronunciationSettings("http://pron:8000", 600, 3);
        assertThat(on.running()).isTrue();
        assertThat(on.lease()).isEqualTo(Duration.ofMinutes(10));
        assertThat(on.maxAttempts()).isEqualTo(3);

        assertThat(configuration.pronunciationSettings(" ", 600, 3).running()).isFalse();
    }

    @Test
    void 예약_일꾼은_채점_주소가_있을_때만_선다() {
        var runner = new ApplicationContextRunner().withUserConfiguration(PronunciationWorkerScheduler.class)
                .withBean(PronunciationWorker.class, () -> Mockito.mock(PronunciationWorker.class))
                .withBean(FailureReporter.class, RecordingFailureReporter::new);
        runner.withPropertyValues("PRON_SCORER_URL=http://pron:8000")
                .run(context -> assertThat(context).hasSingleBean(PronunciationWorkerScheduler.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(PronunciationWorkerScheduler.class));
        // 복구 절차는 값을 비워 끈다(DEPLOY-HOME §7).
        runner.withPropertyValues("PRON_SCORER_URL= ")
                .run(context -> assertThat(context).doesNotHaveBean(PronunciationWorkerScheduler.class));
    }

    @Test
    void 일꾼과_조회_서비스를_조립한다() {
        PronunciationSettings settings = configuration.pronunciationSettings("", 600, 3);
        PronunciationReports reports = Mockito.mock(PronunciationReports.class);
        var scorer = configuration.pronunciationScorer(settings, new ObjectMapper());
        assertThat(scorer).isNotNull();
        assertThat(configuration.pronunciationReportService(reports, settings,
                new StaticListableBeanFactory().getBeanProvider(VoicePlan.class), Clock.systemUTC(),
                10_000)).isNotNull();
        assertThat(configuration.pronunciationWorker(reports, scorer, (key, path) -> { }, settings, Clock.systemUTC(),
                new StaticListableBeanFactory().getBeanProvider(PronunciationReportListener.class),
                60, new io.micrometer.core.instrument.simple.SimpleMeterRegistry())).isNotNull();
    }
}
