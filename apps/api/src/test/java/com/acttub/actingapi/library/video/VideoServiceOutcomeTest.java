package com.acttub.actingapi.library.video;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.library.video.VideoRepository.Intent;
import com.acttub.actingapi.library.video.VideoShelf.CompleteOutcome;
import com.acttub.actingapi.library.video.VideoShelf.Completed;
import com.acttub.actingapi.library.video.VideoShelf.RemoveOutcome;
import com.acttub.actingapi.library.video.VideoShelf.Removed;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.MutableClock;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/**
 * practice.record·practice.library: 저장소가 마무리·파일 파기 사이의 경합 끝에 낸 결과를 응답으로 옮긴다 — 다른 요청이 먼저
 * 확정했으면 같은 영상, 사라진 예약은 404, 시한이 지난 예약은 422 다.
 */
class VideoServiceOutcomeTest {
    final VideoRepository videos = mock(VideoRepository.class);
    final VideoShelf shelf = mock(VideoShelf.class);
    final VideoStorage storage = mock(VideoStorage.class);
    final VideoObjectCleanup cleanup = mock(VideoObjectCleanup.class);
    final MutableClock clock = new MutableClock(Instant.parse("2026-10-20T00:00:00Z"));
    final VideoService service = new VideoService(videos, shelf, storage, cleanup, clock, VideoUploadWarmup.NONE);
    final UUID user = UUID.randomUUID();
    final UUID intent = UUID.randomUUID();
    final UUID copyCleanup = UUID.randomUUID();

    VideoView video(String posterKey, Instant purgedAt) {
        return new VideoView(UUID.randomUUID(), "videos/u/r.mp4", "video/mp4", 100, 9000, false, purgedAt, clock.instant(), 0, 0, null,
                null, null, posterKey, null);
    }

    Intent intent(boolean pending, UUID videoId) {
        return new Intent(intent, user, "videos/u/r.mp4", "video/mp4", 100, 9000, clock.instant().plusSeconds(60),
                pending ? "pending" : "finalized", videoId, null);
    }

    /** 기기가 올린 파일. */
    static VideoStorage.Uploaded uploaded(long byteSize, String start) {
        return new VideoStorage.Uploaded(new VideoStorage.Stored(byteSize, "etag"), "video/mp4", start.getBytes(StandardCharsets.ISO_8859_1));
    }

    static final VideoStorage.Uploaded MP4 = uploaded(100, "\0\0\0\u0018ftypisom");

    void completesWith(CompleteOutcome outcome, VideoView video) {
        when(videos.findIntent(user, intent)).thenReturn(intent(true, null));
        when(storage.open("videos/u/r.mp4")).thenReturn(MP4);
        when(shelf.scheduleCopyCleanup(any(), any(), any())).thenReturn(copyCleanup);
        when(storage.copy(any(), any(), any())).thenReturn(new VideoStorage.Stored(100, "copied"));
        when(shelf.complete(eq(user), eq(intent), any(), anyLong(), any())).thenReturn(new Completed(outcome, video, List.of()));
    }

    void rejects(ThrowingCallable call, int status, String detail) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(status)).hasMessage(detail);
    }

    @Test void aCompletionRacedByAnotherRequestReturnsTheSameVideoWithoutCreating() {
        VideoView already = video(null, null);
        completesWith(CompleteOutcome.REPLAYED, already);
        when(storage.presignPlayback(eq("videos/u/r.mp4"), anyInt())).thenReturn(null);
        var completion = service.completeIntent(user, false, intent, false);
        assertThat(completion.created()).isFalse();
        assertThat(completion.video()).isEqualTo(already);
    }

    @Test void anIntentThatVanishedOrExpiredDuringCompletionIsRejected() {
        completesWith(CompleteOutcome.NOT_FOUND, null);
        rejects(() -> service.completeIntent(user, false, intent, false), 404, "upload_intent_not_found");
        completesWith(CompleteOutcome.EXPIRED, null);
        rejects(() -> service.completeIntent(user, false, intent, false), 422, "upload_expired");
    }

    @Test void aFileThatIsNotAVideoIsNotCompleted() {
        completesWith(CompleteOutcome.CREATED, video(null, null));
        for (String head : List.of("<?xml version=", "#EXTM3U\n#EXT", "", "\0\0\0")) {
            when(storage.open("videos/u/r.mp4")).thenReturn(uploaded(100, head));
            rejects(() -> service.completeIntent(user, false, intent, false), 422, "video_not_ready");
        }
        verify(shelf, never()).complete(any(), any(), any(), anyLong(), any());
        // 폰이 찍은 mp4·mov 와, ftyp 상자가 없는 옛 QuickTime 파일은 받는다.
        for (String box : List.of("ftypqt  ", "ftypmp42", "moov", "mdat", "wide", "free", "skip")) {
            when(storage.open("videos/u/r.mp4")).thenReturn(uploaded(100, "\0\0\0\u0014" + box));
            assertThat(service.completeIntent(user, false, intent, false).created()).isTrue();
        }
    }

    @Test void aClosedIntentIsNeitherReadNorCopied() {
        // 닫힌 예약, 그리고 영상을 지운 예약이다.
        for (UUID gone : java.util.Arrays.asList(null, UUID.randomUUID())) {
            when(videos.findIntent(user, intent)).thenReturn(intent(false, gone));
            rejects(() -> service.completeIntent(user, false, intent, false), 422, "upload_expired");
        }
        verify(storage, never()).open(any());
        verify(storage, never()).copy(any(), any(), any());
    }

    /** 응답을 못 받은 기기가 다시 올린 뒤다. 올린 자리에 무엇이 있든 처음 만든 영상 그대로다. */
    @Test void aReplayReturnsTheVideoWithoutLookingAtTheStorage() {
        for (VideoView finished : List.of(video(null, null), video(null, clock.instant()))) {
            when(videos.findIntent(user, intent)).thenReturn(intent(false, finished.id()));
            when(videos.find(user, finished.id())).thenReturn(finished);
            assertThat(service.completeIntent(user, false, intent, false)).isEqualTo(new VideoService.Completion(false, finished));
        }
        verify(storage, never()).open(any());
    }

    @Test void theVideoIsACopyWhoseCleanupWasScheduledFirst() {
        completesWith(CompleteOutcome.CREATED, video(null, null));
        service.completeIntent(user, false, intent, false);
        var key = org.mockito.ArgumentCaptor.forClass(String.class);
        var copy = org.mockito.ArgumentCaptor.forClass(VideoShelf.Copy.class);
        var order = org.mockito.Mockito.inOrder(shelf, storage);
        order.verify(shelf).scheduleCopyCleanup(eq(user), key.capture(), eq(clock.instant()));
        order.verify(storage).copy("videos/u/r.mp4", MP4, key.getValue());
        order.verify(shelf).complete(eq(user), eq(intent), copy.capture(), anyLong(), any());
        assertThat(copy.getValue()).isEqualTo(new VideoShelf.Copy(
                copy.getValue().videoId(), key.getValue(), new VideoStorage.Stored(100, "copied"), copyCleanup));
        assertThat(key.getValue()).isEqualTo("videos/" + copy.getValue().videoId() + ".mp4");
    }

    @Test void aFileOfAnotherSizeOrOneReplacedWhileCopyingIsNotCompleted() {
        completesWith(CompleteOutcome.CREATED, video(null, null));
        when(storage.copy(any(), any(), any())).thenReturn(null);
        rejects(() -> service.completeIntent(user, false, intent, false), 422, "video_not_ready");
        when(storage.open("videos/u/r.mp4")).thenReturn(uploaded(99, "\0\0\0\u0018ftypisom"));
        rejects(() -> service.completeIntent(user, false, intent, false), 422, "video_not_ready");
        verify(shelf, never()).complete(any(), any(), any(), anyLong(), any());
        verify(storage, times(1)).copy(any(), any(), any());
    }

    @Test void purgingAFileThatAPublicEntryUsesOrAMissingFileIsRejected() {
        UUID id = UUID.randomUUID();
        when(shelf.purgeFile(eq(user), eq(id), any())).thenReturn(new Removed(RemoveOutcome.IN_PUBLIC_ENTRY, null, List.of()));
        rejects(() -> service.purgeFile(user, id), 409, "video_in_public_entry");
        when(shelf.purgeFile(eq(user), eq(id), any())).thenReturn(new Removed(RemoveOutcome.NOT_FOUND, null, List.of()));
        rejects(() -> service.purgeFile(user, id), 404, "video_not_found");
    }

    @Test void aPosterIsOnlySignedForALiveVideoWhoseStorageAnswers() {
        UUID id = UUID.randomUUID();
        VideoView withPoster = video("videos/u/r.poster.jpg", null);
        when(videos.find(user, id)).thenReturn(withPoster);
        when(storage.presignPlayback(eq("videos/u/r.poster.jpg"), anyInt())).thenReturn(null);
        when(storage.presignPlayback(eq("videos/u/r.mp4"), anyInt())).thenReturn("https://storage.test/r.mp4");
        VideoView shown = service.find(user, id);
        assertThat(shown.posterUrl()).isNull();
        assertThat(shown.playbackUrl()).isEqualTo("https://storage.test/r.mp4");

        VideoView purged = video("videos/u/r.poster.jpg", clock.instant());
        when(videos.find(user, id)).thenReturn(purged);
        assertThat(service.find(user, id)).isEqualTo(purged);
    }

    // --- SOMA-780: 올리기가 끝나면 코칭이 첫 질문용 영상을 미리 준비한다 ---

    @Test void aNewUploadStartsTheCoachPreparationButAReplayDoesNot() {
        VideoUploadWarmup warmup = mock(VideoUploadWarmup.class);
        VideoService warming = new VideoService(videos, shelf, storage, cleanup, clock, warmup);
        completesWith(CompleteOutcome.CREATED, video(null, null));
        assertThat(warming.completeIntent(user, false, intent, false).created()).isTrue();
        verify(warmup).uploaded(eq(user), startsWith("videos/"), eq("copied"), eq("video/mp4"));

        completesWith(CompleteOutcome.REPLAYED, video(null, null));
        assertThat(warming.completeIntent(user, false, intent, false).created()).isFalse();
        verify(warmup, times(1)).uploaded(any(), any(), any(), any());
    }

    /** 얼굴 가리기를 켜고 올린 영상은 원본으로 미리 올리기를 하지 않는다 — 원본이 코치 AI 쪽으로 가지 않는다(practice.start). */
    @Test void aFaceMosaicUploadNeverStartsTheCoachPreparation() {
        VideoUploadWarmup warmup = mock(VideoUploadWarmup.class);
        VideoService warming = new VideoService(videos, shelf, storage, cleanup, clock, warmup);
        completesWith(CompleteOutcome.CREATED, video(null, null));
        assertThat(warming.completeIntent(user, false, intent, true).created()).isTrue();
        verify(warmup, never()).uploaded(any(), any(), any(), any());

        assertThat(warming.completeIntent(user, false, intent, false).created()).isTrue();
        verify(warmup).uploaded(eq(user), startsWith("videos/"), eq("copied"), eq("video/mp4"));
    }

    @Test void aFailingPreparationDoesNotBreakTheUpload() {
        VideoUploadWarmup warmup = mock(VideoUploadWarmup.class);
        doThrow(new IllegalStateException("gemini down")).when(warmup).uploaded(any(), any(), any(), any());
        completesWith(CompleteOutcome.CREATED, video(null, null));
        assertThat(new VideoService(videos, shelf, storage, cleanup, clock, warmup).completeIntent(user, false, intent, false).created()).isTrue();
        assertThat(new VideoService(videos, shelf, storage, cleanup, clock, null).completeIntent(user, false, intent, false).created()).isTrue();
    }
}
