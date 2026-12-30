package com.acttub.actingapi.community.challenge.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Pattern;
import com.acttub.actingapi.community.challenge.app.EntryRepository.ShareFrameSource;
import com.acttub.actingapi.community.challenge.domain.ShareFrames;
import com.acttub.actingapi.library.video.app.VideoObjectCleanup;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.ApiValidationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

/** 프레임 영상 요청의 상태(만드는 중·준비·실패)와 캐시, 미리보기 (challenge.entry 공유 프레임, SOMA-1156). */
class EntryShareFrameServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-25T03:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID ENTRY = UUID.randomUUID();
    private static final String ORIGINAL = "videos/u/r.mp4";
    private static final String MOSAIC = "videos/u/r.mosaic-e.mp4";

    private final EntryRepository entries = mock(EntryRepository.class);
    private final EntryShareFrames frames = mock(EntryShareFrames.class);
    private final EntryMedia media = mock(EntryMedia.class);
    private final VideoObjectCleanup cleanup = mock(VideoObjectCleanup.class);
    private final FailureReporter failures = mock(FailureReporter.class);
    private final List<Runnable> queued = new ArrayList<>();
    private boolean full;
    private final Executor executor = task -> {
        if (full) throw new RejectedExecutionException("full");
        queued.add(task);
    };
    private final EntryShareFrameService service = new EntryShareFrameService(entries, frames, media, cleanup, failures, executor,
            Clock.fixed(NOW, ZoneOffset.UTC));

    /** 이 이름에 새 id 를 붙인 키. */
    private static String freshOf(String name) {
        int dot = name.lastIndexOf('.');
        return ArgumentMatchers.matches("^" + Pattern.quote(name.substring(0, dot)) + "-[0-9a-f-]{36}" + Pattern.quote(name.substring(dot)) + "$");
    }

    @Test void aMadeFrameIsReadyAtOnce() {
        String key = ShareFrames.videoKey(ORIGINAL, ENTRY, ShareFrames.Frame.WHITE, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of(key)));
        when(media.playbackUrl(key)).thenReturn("https://get/" + key);
        var video = service.video(OWNER, ENTRY, "white");
        assertThat(video.status()).isEqualTo("ready");
        assertThat(video.videoUrl()).isEqualTo("https://get/" + key);
        assertThat(queued).isEmpty();
        verify(frames, never()).renderVideo(any(), any(), any());
    }

    @Test void theFirstRequestStartsOneRenderAndPollsSeeRenderingUntilItIsAttached() {
        String key = ShareFrames.videoKey(ORIGINAL, ENTRY, ShareFrames.Frame.BLUE, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        when(entries.attachShareFrame(any(), freshOf(key), any(), eq(NOW))).thenReturn(List.of());
        assertThat(service.video(OWNER, ENTRY, "blue").status()).isEqualTo("rendering");
        assertThat(service.video(OWNER, ENTRY, "blue").status()).isEqualTo("rendering");
        assertThat(queued).as("같은 프레임은 한 번만 맡긴다").hasSize(1);
        verify(frames, times(2)).requireConfigured();

        queued.removeFirst().run();
        var card = new ShareFrames.Card(ShareFrames.Frame.BLUE, "괜찮아", 2, "WooYoung", "2026.11.02");
        var made = ArgumentCaptor.forClass(String.class);
        verify(frames).renderVideo(eq(card), eq(ORIGINAL), made.capture());
        verify(entries).attachShareFrame(eq(source(false, List.of())), freshOf(key), any(), eq(NOW));
        verify(cleanup).attemptObjectDelete(List.of());

        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of(made.getValue())));
        when(media.playbackUrl(made.getValue())).thenReturn("https://get/made");
        assertThat(service.video(OWNER, ENTRY, "blue").videoUrl()).isEqualTo("https://get/made");
    }

    @Test void aFailedRenderIsReportedToldOnceAndThenRetried() {
        String key = ShareFrames.videoKey(ORIGINAL, ENTRY, ShareFrames.Frame.BLACK, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        doThrow(new IllegalStateException("ffmpeg")).when(frames).renderVideo(any(), any(), freshOf(key));
        service.video(OWNER, ENTRY, "black");
        queued.removeFirst().run();
        verify(failures).report(any(IllegalStateException.class), eq(new FailureContext("EntryShareFrameService.render", ENTRY)));
        verify(entries, never()).attachShareFrame(any(), any(), any(), any());

        var failed = service.video(OWNER, ENTRY, "black");
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.videoUrl()).isNull();
        assertThat(service.video(OWNER, ENTRY, "black").status()).isEqualTo("rendering");
        assertThat(queued).as("다음 요청이 다시 맡긴다").hasSize(1);
    }

    @Test void aFullQueueIsTriedAgainOnTheNextRequest() {
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        full = true;
        assertThat(service.video(OWNER, ENTRY, "white").status()).isEqualTo("rendering");
        full = false;
        assertThat(service.video(OWNER, ENTRY, "white").status()).isEqualTo("rendering");
        assertThat(queued).hasSize(1);
    }

    @Test void aReadyMosaicIsWhatGetsFramed() {
        String key = ShareFrames.videoKey(ORIGINAL, ENTRY, ShareFrames.Frame.WHITE, true);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(true, List.of()));
        service.video(OWNER, ENTRY, "white");
        queued.removeFirst().run();
        verify(frames).renderVideo(any(), eq(MOSAIC), freshOf(key));
    }

    @Test void unknownFramesAreRejectedBeforeAnythingIsRead() {
        assertThatThrownBy(() -> service.video(OWNER, ENTRY, "none")).isInstanceOf(ApiValidationException.class);
        assertThatThrownBy(() -> service.video(OWNER, ENTRY, "red")).isInstanceOf(ApiValidationException.class);
        assertThatThrownBy(() -> service.preview(OWNER, ENTRY, "red")).isInstanceOf(ApiValidationException.class);
        verify(entries, never()).shareFrameSource(any(), any());
    }

    @Test void someoneElsesEntryIsNotFound() {
        when(entries.shareFrameSource(OWNER, ENTRY)).thenThrow(new ApiException(404, "entry_not_found"));
        assertThatThrownBy(() -> service.video(OWNER, ENTRY, "white")).isInstanceOf(ApiException.class);
        assertThat(queued).isEmpty();
    }

    @Test void thePreviewIsMadeOnceInTheRequestAndThenServedFromItsKey() {
        String key = ShareFrames.previewKey(ORIGINAL, ENTRY, ShareFrames.Frame.WHITE, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        when(entries.attachShareFrame(any(), freshOf(key), any(), eq(NOW))).thenReturn(List.of());
        when(media.playbackUrl(freshOf(key))).thenReturn("https://get/made");
        assertThat(service.preview(OWNER, ENTRY, "white").imageUrl()).isEqualTo("https://get/made");
        verify(frames).renderPreview(any(), eq(ORIGINAL), freshOf(key));
        verify(entries).attachShareFrame(any(), freshOf(key), any(), eq(NOW));

        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of(key)));
        service.preview(OWNER, ENTRY, "white");
        verify(frames, times(1)).renderPreview(any(), any(), any());
    }

    @Test void previewsAskedForTogetherAreMadeOnceAndAtMostTwoAtATime() throws Exception {
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        when(media.playbackUrl(any())).thenAnswer(call -> "https://get/" + call.getArgument(0));
        var running = new java.util.concurrent.atomic.AtomicInteger();
        var most = new java.util.concurrent.atomic.AtomicInteger();
        var started = new java.util.concurrent.Semaphore(0);
        var release = new java.util.concurrent.CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            started.release();
            assertThat(release.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            running.decrementAndGet();
            return null;
        }).when(frames).renderPreview(any(), any(), any());
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var asked = new ArrayList<java.util.concurrent.Future<String>>();
            for (String frame : List.of("white", "white", "blue", "blue", "black", "black")) {
                asked.add(pool.submit(() -> service.preview(OWNER, ENTRY, frame).imageUrl()));
            }
            assertThat(started.tryAcquire(2, 20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            // 여섯 요청이 모두 원본을 읽고 자리나 앞의 결과를 기다릴 때까지. 만드는 둘은 자리를 얻은 뒤 한 번 더 읽는다.
            verify(entries, org.mockito.Mockito.timeout(20_000).times(8)).shareFrameSource(OWNER, ENTRY);
            Thread.sleep(200);
            release.countDown();
            for (int i = 0; i < asked.size(); i += 2) {
                assertThat(asked.get(i).get(20, java.util.concurrent.TimeUnit.SECONDS))
                        .isEqualTo(asked.get(i + 1).get(20, java.util.concurrent.TimeUnit.SECONDS));
            }
        }
        verify(frames, times(3)).renderPreview(any(), any(), any());
        assertThat(most).hasValue(EntryShareFrameService.PREVIEWS_AT_ONCE);
    }

    @Test void aFailedPreviewIsToldAndTheNextRequestTriesAgain() {
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        for (int i = 0; i < EntryShareFrameService.PREVIEWS_AT_ONCE + 1; i++) {
            doThrow(new IllegalStateException("ffmpeg")).when(frames).renderPreview(any(), any(), any());
            assertThatThrownBy(() -> service.preview(OWNER, ENTRY, "white")).isInstanceOf(IllegalStateException.class).hasMessage("ffmpeg");
        }
        org.mockito.Mockito.doNothing().when(frames).renderPreview(any(), any(), any());
        service.preview(OWNER, ENTRY, "white");
        verify(entries, times(1)).attachShareFrame(any(), any(), any(), any());
    }

    @Test void theNonePreviewHasNoFrame() {
        String key = ShareFrames.previewKey(ORIGINAL, ENTRY, null, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(source(false, List.of()));
        service.preview(OWNER, ENTRY, "none");
        verify(frames).renderPreview(eq(new ShareFrames.Card(null, "괜찮아", 2, "WooYoung", "2026.11.02")), eq(ORIGINAL), freshOf(key));
    }

    @Test void aFaceBlurThatIsNotReadyYetIsNotFramedOnTheOriginal() {
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(pending(List.of()));
        assertThatThrownBy(() -> service.video(OWNER, ENTRY, "white"))
                .isInstanceOf(ApiException.class).hasMessage("mosaic_not_ready");
        assertThatThrownBy(() -> service.preview(OWNER, ENTRY, "blue"))
                .isInstanceOf(ApiException.class).hasMessage("mosaic_not_ready");
        assertThat(queued).isEmpty();
        verify(frames, never()).renderPreview(any(), any(), any());
    }

    @Test void theNonePreviewDoesNotWaitForTheFaceBlur() {
        String key = ShareFrames.previewKey(ORIGINAL, ENTRY, null, false);
        when(entries.shareFrameSource(OWNER, ENTRY)).thenReturn(pending(List.of()));
        service.preview(OWNER, ENTRY, "none");
        verify(frames).renderPreview(any(), eq(ORIGINAL), freshOf(key));
    }

    @Test void aMemberChallengeHasNoEpisodeOnTheCard() {
        var member = new ShareFrameSource(ENTRY, OWNER, ORIGINAL, ORIGINAL, false, false, "괜찮아", null, "WooYoung",
                Instant.parse("2026-11-01T16:00:00Z"), List.of());
        var card = EntryShareFrameService.card(member, ShareFrames.Frame.WHITE);
        assertThat(card.title()).isEqualTo("대사 챌린지");
        assertThat(card.badge()).isNull();
        assertThat(card.scene()).isNull();
    }

    private static ShareFrameSource source(boolean mosaic, List<String> rendered) {
        return new ShareFrameSource(ENTRY, OWNER, ORIGINAL, mosaic ? MOSAIC : ORIGINAL, mosaic, mosaic, "괜찮아", 2, "WooYoung",
                Instant.parse("2026-11-01T16:00:00Z"), rendered);
    }

    /** 얼굴 가림을 켰고 모자이크본은 아직 없다. */
    private static ShareFrameSource pending(List<String> rendered) {
        return new ShareFrameSource(ENTRY, OWNER, ORIGINAL, ORIGINAL, true, false, "괜찮아", 2, "WooYoung",
                Instant.parse("2026-11-01T16:00:00Z"), rendered);
    }
}
