package com.acttub.actingapi.integration.observation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class GeminiSdkWarmupTest {

    @Test
    void coachingCallsAreAnsweredInsideTheProcess() throws Exception {
        assertThat(GeminiSdkWarmup.runCoachingCalls()).isEqualTo("답");
    }

    @Test
    void aClassThatCannotBeLoadedIsReportedAndDoesNotStopStartup() {
        var missing = new NoClassDefFoundError("okhttp3/Missing");
        List<Throwable> reported = new ArrayList<>();

        new GeminiSdkWarmup(() -> { throw missing; }, (failure, kind, context) -> reported.add(failure))
                .afterSingletonsInstantiated();

        assertThat(reported).containsExactly(missing);
    }
}
