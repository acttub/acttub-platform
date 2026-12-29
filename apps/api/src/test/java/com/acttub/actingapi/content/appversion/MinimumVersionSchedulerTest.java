package com.acttub.actingapi.content.appversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.Test;

class MinimumVersionSchedulerTest {

    private final RecordingFailureReporter failures = new RecordingFailureReporter();

    private static MinimumVersionService service(MinimumVersionStore store) {
        return new MinimumVersionService(platform -> Optional.of(new AppVersion(1, 2, 0)), store,
                (platform, from, to, live) -> { }, new RecordingFailureReporter(), Duration.ZERO, Clock.systemUTC());
    }

    @Test
    void 회차마다_서비스를_부르고_실패는_보고만_한다() {
        MinimumVersionStore broken = mock(MinimumVersionStore.class);
        when(broken.load()).thenThrow(new IllegalStateException("db down"));
        MinimumVersionScheduler scheduler = new MinimumVersionScheduler(service(broken), failures);

        scheduler.refresh();
        scheduler.check();

        assertThat(failures.contexts()).containsExactly(
                "MinimumVersionScheduler.refresh", "MinimumVersionScheduler.check");
    }
}
