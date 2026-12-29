package com.acttub.actingapi.coaching.analysis.app;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DirectVideoPreparationTest {
    private final Path path = Path.of("original.mp4");

    @Test void nothingIsAnalyzedBecauseTheCoachWatchesTheVideoItself() {
        var result = new DirectVideoPreparation(DirectVideoWarmup.NONE).analyze(path, context());
        assertThat(result.durationMs()).isEqualTo(8000);
        assertThat(result.observationPack().observations()).isEmpty();
    }

    @Test void theDownloadedFileIsHandedToTheCoachWarmup() {
        var warmup = mock(DirectVideoWarmup.class);
        var context = context();
        new DirectVideoPreparation(warmup).analyze(path, context);
        verify(warmup).warm(context, path);
    }

    @Test void aFailingWarmupNeverChangesTheAnalysisResult() {
        DirectVideoWarmup broken = (context, file) -> { throw new IllegalStateException("gemini down"); };
        assertThat(new DirectVideoPreparation(broken).analyze(path, context()).durationMs()).isEqualTo(8000);
    }

    @Test void aVideoCheckedAtUploadNeedsNoFileAndTakesTheMeasuredLength() {
        var warmup = mock(DirectVideoWarmup.class);
        var context = context();
        assertThat(new DirectVideoPreparation(DirectVideoWarmup.NONE).checked(context)).isNull();
        when(warmup.checkedDuration(context)).thenReturn(7000);
        assertThat(new DirectVideoPreparation(warmup).checked(context).durationMs()).isEqualTo(7000);
        verify(warmup, never()).warm(any(), any());
    }

    private AnalysisContext context() {
        return new AnalysisContext(UUID.randomUUID(), UUID.randomUUID(), "original", "video/mp4", "etag", 8000,
                "", "", "", "그 외", "", "three_layers_v1", UUID.randomUUID());
    }
}
