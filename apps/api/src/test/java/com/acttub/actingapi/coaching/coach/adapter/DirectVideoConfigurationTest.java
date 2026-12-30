package com.acttub.actingapi.coaching.coach.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import com.acttub.actingapi.coaching.coach.app.CoachSessionSnapshot;
import com.acttub.actingapi.coaching.coach.app.CoachVideoSource;
import com.acttub.actingapi.coaching.coach.app.DirectVideoCoach;
import com.acttub.actingapi.coaching.coach.app.PriorContext;
import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.media.FaceMosaic;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.security.AccessGate;
import com.google.genai.Client;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class DirectVideoConfigurationTest {
    // 직접 영상 코치는 객체 저장소가 설정된 곳에서 선다(저장소 빈과 같은 조건). 저장소 자체는 아래 가짜다.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("S3_BUCKET=test-bucket", "AWS_REGION=ap-northeast-2")
            .withUserConfiguration(DirectVideoConfiguration.class)
            .withBean(Client.class, () -> mock(Client.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(FailureReporter.class, () -> mock(FailureReporter.class))
            .withBean(AccessGate.class, () -> mock(AccessGate.class))
            .withBean(com.acttub.actingapi.coaching.analysis.app.DurationResolver.class, () -> path -> 1_000)
            .withBean(com.acttub.actingapi.coaching.coach.app.CoachVideoSource.class,
                    () -> mock(com.acttub.actingapi.coaching.coach.app.CoachVideoSource.class))
            .withBean(com.acttub.actingapi.integration.storage.ObjectStorage.class,
                    () -> mock(com.acttub.actingapi.integration.storage.ObjectStorage.class))
            .withBean(com.acttub.actingapi.platform.observability.LlmTelemetry.class,
                    () -> mock(com.acttub.actingapi.platform.observability.LlmTelemetry.class));

    @Test void devAndProductionBuildTheSameDurableCoach() {
        for (String site : List.of("https://dev.acttub.com", "https://acttub.com")) {
            runner.withPropertyValues("SITE_URL=" + site).run(context -> {
                assertThat(context).hasSingleBean(com.acttub.actingapi.coaching.coach.app.DirectVideoCoach.class)
                        .hasSingleBean(com.acttub.actingapi.integration.observation.DirectVideoModel.class)
                        .doesNotHaveBean(jakarta.servlet.MultipartConfigElement.class);
            });
        }
    }

    @Test void coachLatencyPartsAreOnByDefaultAndTheHedgeCanBeTurnedOff() {
        runner.withPropertyValues("SITE_URL=https://acttub.com", "MONITORING_ENVIRONMENT=prod")
                .run(context -> {
                    assertThat(context).hasSingleBean(com.acttub.actingapi.coaching.analysis.app.DirectVideoWarmup.class);
                    var hedge = context.getBean(com.acttub.actingapi.integration.observation.GeminiDirectVideoModel.Hedge.class);
                    assertThat(hedge.classify()).isEqualTo(java.time.Duration.ofSeconds(6));
                    assertThat(hedge.reply()).isEqualTo(java.time.Duration.ofSeconds(20));
                    assertThat(hedge.stream()).as("스트리밍 다시 보내기는 첫 조각 12초").isEqualTo(java.time.Duration.ofSeconds(12));
                    assertThat(context).as("올리기가 끝나면 첫 질문용 영상을 미리 준비한다")
                            .hasSingleBean(com.acttub.actingapi.library.video.app.VideoUploadWarmup.class);
                    var cache = context.getBean(com.acttub.actingapi.coaching.coach.app.CoachVideoCache.class);
                    assertThat(cache.label(new com.acttub.actingapi.coaching.coach.app.CoachVideoCache.Key(
                            java.util.UUID.randomUUID(), "k", "e"))).startsWith("acttub-coach:prod:");
                });
        runner.withPropertyValues("SITE_URL=https://acttub.com",
                        "ACTTUB_COACH_HEDGE_REPLY_SECONDS=0", "ACTTUB_COACH_MODEL_B_SHARE=0")
                .run(context -> assertThat(context.getBean(
                        com.acttub.actingapi.integration.observation.GeminiDirectVideoModel.Hedge.class).reply()).isZero());
    }

    @Test void theCoachMasksFacesOnAPlatformThreadEvenWhenTheRequestIsVirtual() {
        List<Boolean> virtual = new CopyOnWriteArrayList<>();
        FaceMosaic recording = new FaceMosaic() {
            @Override public boolean available() { return true; }
            @Override public Path render(Path source) {
                virtual.add(Thread.currentThread().isVirtual());
                throw new IllegalStateException("stop here");
            }
        };
        runner.withBean(FaceMosaic.class, () -> recording).run(context -> {
            when(context.getBean(CoachVideoSource.class).find(any(), any()))
                    .thenReturn(new CoachVideoSource.Video("owned/video.mov", "video/quicktime", null, true));
            var coach = context.getBean(DirectVideoCoach.class);
            Thread request = Thread.ofVirtual().start(() -> catchThrowable(() -> coach.turn(session(), null, UUID.randomUUID(), null)));
            request.join();
            assertThat(virtual).containsExactly(false);
        });
    }

    private static CoachSessionSnapshot session() {
        return new CoachSessionSnapshot(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                StructuredJson.MAPPER.createObjectNode(), "", "", "", 8000, "그 외", "그 외", null, "open", "", List.of(),
                PriorContext.EMPTY, "legacy", 0, null, null).withCoachingState("three_layers_v1", 0, null, "open", "");
    }
}
