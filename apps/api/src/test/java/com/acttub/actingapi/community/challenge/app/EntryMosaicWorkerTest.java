package com.acttub.actingapi.community.challenge.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.domain.ChallengeRules;
import com.acttub.actingapi.library.video.app.VideoObjectCleanup;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 모자이크 워커의 갈래 — 얼굴을 못 찾으면 그 결과를 적고, 그 밖의 실패는 상한까지 다시, 성공은 붙이고 늦은 사본을 지운다. */
class EntryMosaicWorkerTest {
    private static final Instant NOW = Instant.parse("2026-10-22T09:00:00Z");
    private final EntryRepository entries = mock(EntryRepository.class);
    private final EntryMosaics mosaics = mock(EntryMosaics.class);
    private final VideoObjectCleanup cleanup = mock(VideoObjectCleanup.class);
    private final FailureReporter failures = mock(FailureReporter.class);
    private final EntryMosaicWorker worker =
            new EntryMosaicWorker(entries, mosaics, cleanup, failures, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID entry = UUID.randomUUID();

    private EntryRepository.MosaicJob job(int attempts) {
        var job = new EntryRepository.MosaicJob(entry, UUID.randomUUID(), "videos/u/r.mp4", attempts);
        when(mosaics.available()).thenReturn(true);
        when(entries.claimMosaic(ChallengeRules.MOSAIC_MAX_ATTEMPTS, NOW)).thenReturn(job);
        return job;
    }

    @Test void doesNothingWithoutStorageOrFfmpeg() {
        when(mosaics.available()).thenReturn(false);
        assertThat(worker.runOnce()).isFalse();
        verify(entries, never()).claimMosaic(anyInt(), any());
    }

    @Test void stopsWhenThereIsNoWork() {
        when(mosaics.available()).thenReturn(true);
        assertThat(worker.runOnce()).isFalse();
    }

    @Test void attachesTheRenderedMosaicBesideTheOriginal() {
        var job = job(1);
        UUID late = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        when(entries.holdRendered(eq(job.userId()), anyString(), eq(NOW))).thenReturn(hold);
        when(mosaics.render(eq("videos/u/r.mp4"), anyString())).thenReturn(true);
        when(entries.attachMosaic(eq(job), anyString(), eq(hold), eq(NOW))).thenReturn(List.of(late));
        assertThat(worker.runOnce()).isTrue();
        assertThat(worker.runOnce()).isTrue();
        var rendered = ArgumentCaptor.forClass(String.class);
        var attached = ArgumentCaptor.forClass(String.class);
        verify(mosaics, times(2)).render(eq("videos/u/r.mp4"), rendered.capture());
        verify(entries, times(2)).attachMosaic(eq(job), attached.capture(), eq(hold), eq(NOW));
        assertThat(attached.getAllValues()).as("만들 때마다 다른 파일이다").isEqualTo(rendered.getAllValues()).doesNotHaveDuplicates()
                .allMatch(key -> key.startsWith("videos/u/r.mosaic-" + entry + "-") && key.endsWith(".mp4"));
        var held = ArgumentCaptor.forClass(String.class);
        var order = inOrder(entries, mosaics);
        order.verify(entries).holdRendered(eq(job.userId()), held.capture(), eq(NOW));
        order.verify(mosaics).render(eq("videos/u/r.mp4"), eq(held.getValue()));
        verify(cleanup, times(2)).attemptObjectDelete(List.of(late));
        verify(entries, never()).failMosaic(any(), any());
    }

    @Test void aVideoWithoutAFaceIsRecordedAsSuchInsteadOfFailing() {
        var job = job(1);
        when(mosaics.render(anyString(), anyString())).thenReturn(false);
        assertThat(worker.runOnce()).isTrue();
        verify(entries).missFace(job, NOW);
        verify(entries, never()).failMosaic(any(), any());
        verify(entries, never()).attachMosaic(any(), anyString(), any(), any());
        verify(failures, never()).report(any(), any());
    }

    @Test void otherFailuresRetryUntilTheLastAttempt() {
        var first = job(1);
        when(mosaics.render(anyString(), anyString())).thenThrow(new IllegalStateException("ffmpeg"));
        assertThat(worker.runOnce()).isTrue();
        verify(failures).report(any(IllegalStateException.class), any(FailureContext.class));
        verify(entries, never()).failMosaic(eq(first), any());
        verify(entries, never()).missFace(any(), any());

        var last = job(ChallengeRules.MOSAIC_MAX_ATTEMPTS);
        assertThat(worker.runOnce()).isTrue();
        verify(entries).failMosaic(last, NOW);
    }

    @Test void mosaicKeysSitBesideTheOriginalPerEntry() {
        UUID made = UUID.randomUUID();
        String tail = ".mosaic-" + entry + "-" + made + ".mp4";
        assertThat(ChallengeRules.mosaicKey("videos/u/r.mp4", entry, made)).isEqualTo("videos/u/r" + tail);
        assertThat(ChallengeRules.mosaicKey("videos/u.d/r", entry, made)).isEqualTo("videos/u.d/r" + tail);
    }
}
