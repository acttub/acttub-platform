package com.acttub.actingapi.content.admin.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AdvisorFiles;
import com.acttub.actingapi.platform.web.NoCredentialsError;
import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.Test;

class AdminServiceTest {
    private static final AdvisorFiles NO_ADVISORS = new AdvisorFiles(java.nio.file.Path.of("없는 폴더"));

    @Test
    void challengePlaybackUsesMockSignerWithFixedTtlAndAllExclusions() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "Team@Acttub.com", NO_ADVISORS);
        UUID entryId = UUID.randomUUID();
        List<String> actors = List.of("1234abcd");
        when(metrics.challengeVideoObjectKey(entryId, new TeamFilter(List.of("Team@Acttub.com"), actors)))
                .thenReturn(Optional.of("challenge/take.mp4"));
        when(playback.requiredUrl("challenge/take.mp4", 600)).thenReturn("https://signed.test/video");

        assertThat(service.challengeVideoPlayback(entryId, actors))
                .isEqualTo(new AdminMetrics.AdminChallengePlayback("https://signed.test/video", 600));
        verify(playback).requiredUrl("challenge/take.mp4", 600);
    }

    @Test
    void challengePlaybackUsesTheSameNotFoundForMissingOrExcludedRows() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "team@acttub.com", NO_ADVISORS);
        UUID entryId = UUID.randomUUID();
        when(metrics.challengeVideoObjectKey(entryId, new TeamFilter(List.of("team@acttub.com"), List.of())))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.challengeVideoPlayback(entryId, List.of()))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(404);
                    assertThat(failure.getMessage()).isEqualTo("challenge_video_not_found");
                });
        verifyNoInteractions(playback);
    }

    @Test
    void challengePlaybackMapsStorageAbsenceToServiceUnavailable() {
        assertPlaybackUnavailable(new NoCredentialsError("storage is not configured"));
    }

    @Test
    void challengePlaybackMapsSigningFailureToServiceUnavailable() {
        assertPlaybackUnavailable(new IllegalStateException("signing failed"));
    }

    @Test
    void uploadOnlyPlaybackUsesRequiredSignerWithSixHundredSecondTtlAndAllExclusions() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "Team@Acttub.com", NO_ADVISORS);
        UUID uploadId = UUID.randomUUID();
        List<String> actors = List.of("1234abcd");
        when(metrics.uploadOnlyVideoObjectKey(uploadId, new TeamFilter(List.of("Team@Acttub.com"), actors)))
                .thenReturn(Optional.of("videos/u/take.mp4"));
        when(playback.requiredUrl("videos/u/take.mp4", 600)).thenReturn("https://signed.test/upload");

        assertThat(service.uploadOnlyVideoPlayback(uploadId, actors))
                .isEqualTo(new AdminMetrics.AdminUploadPlayback("https://signed.test/upload", 600));
    }

    @Test
    void uploadOnlyPlaybackHidesMissingRowsWithoutSigning() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "", NO_ADVISORS);
        UUID uploadId = UUID.randomUUID();
        when(metrics.uploadOnlyVideoObjectKey(uploadId, new TeamFilter(List.of(), List.of()))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.uploadOnlyVideoPlayback(uploadId, List.of()))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(404);
                    assertThat(failure.getMessage()).isEqualTo("upload_video_not_found");
                });
        verifyNoInteractions(playback);
    }

    @Test
    void readingPlaybackUsesRequiredSignerWithSixHundredSecondTtl() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "Team@Acttub.com", NO_ADVISORS);
        UUID recordingId = UUID.randomUUID();
        List<String> actors = List.of("1234abcd");
        when(metrics.readingRecordingObjectKey(recordingId, new TeamFilter(List.of("Team@Acttub.com"), actors)))
                .thenReturn(Optional.of("reading/session/line/take.m4a"));
        when(playback.requiredUrl("reading/session/line/take.m4a", 600))
                .thenReturn("https://signed.test/audio");

        assertThat(service.readingRecordingPlayback(recordingId, actors))
                .isEqualTo(new AdminMetrics.AdminReadingPlayback("https://signed.test/audio", 600));
        verify(playback).requiredUrl("reading/session/line/take.m4a", 600);
    }

    @Test
    void readingPlaybackUsesTheSameNotFoundForMissingOrExcludedRows() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "team@acttub.com", NO_ADVISORS);
        UUID recordingId = UUID.randomUUID();
        when(metrics.readingRecordingObjectKey(recordingId, new TeamFilter(List.of("team@acttub.com"), List.of())))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.readingRecordingPlayback(recordingId, List.of()))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(404);
                    assertThat(failure.getMessage()).isEqualTo("reading_recording_not_found");
                });
        verifyNoInteractions(playback);
    }

    @Test
    void readingPlaybackMapsSigningFailureToServiceUnavailable() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "", NO_ADVISORS);
        UUID recordingId = UUID.randomUUID();
        IllegalStateException cause = new IllegalStateException("signing failed");
        when(metrics.readingRecordingObjectKey(recordingId, new TeamFilter(List.of(), List.of())))
                .thenReturn(Optional.of("reading/session/line/take.m4a"));
        when(playback.requiredUrl("reading/session/line/take.m4a", 600)).thenThrow(cause);

        assertThatThrownBy(() -> service.readingRecordingPlayback(recordingId, List.of()))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(503);
                    assertThat(failure.getMessage()).isEqualTo("playback_unavailable");
                    assertThat(failure.getCause()).isSameAs(cause);
                });
    }

    private static void assertPlaybackUnavailable(RuntimeException cause) {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "", NO_ADVISORS);
        UUID entryId = UUID.randomUUID();
        when(metrics.challengeVideoObjectKey(entryId, new TeamFilter(List.of(), List.of())))
                .thenReturn(Optional.of("challenge/take.mp4"));
        when(playback.requiredUrl("challenge/take.mp4", 600)).thenThrow(cause);

        assertThatThrownBy(() -> service.challengeVideoPlayback(entryId, List.of()))
                .isInstanceOfSatisfying(ApiException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(503);
                    assertThat(failure.getMessage()).isEqualTo("playback_unavailable");
                    assertThat(failure.getCause()).isSameAs(cause);
                });
    }

    @Test
    void advisorSessionsWithoutAnAdvisorListReportZeroAccountsAndPassAnEmptySet() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminService service = new AdminService(metrics, mock(AdminPlayback.class), "", NO_ADVISORS);
        when(metrics.advisorSessions(100, java.util.Set.of())).thenReturn(List.of());

        AdminMetrics.AdminAdvisorSessions page = service.advisorSessions(100);

        assertThat(page.sessions()).isEmpty();
        assertThat(page.advisorAccounts()).isZero();
    }

    @Test
    void advisorSessionsSignOneHourPlaybackOnlyWhenAVideoRemains() {
        AdminMetricsRepository metrics = mock(AdminMetricsRepository.class);
        AdminPlayback playback = mock(AdminPlayback.class);
        AdminService service = new AdminService(metrics, playback, "", NO_ADVISORS);
        var turns = List.<AdminMetrics.AdminTurn>of();
        var at = java.time.OffsetDateTime.parse("2026-10-13T00:00:00Z");
        var withVideo = new AdminMetrics.AdminAdvisorSession("s1", at, "abcd1234", "h", "a", "closed", null,
                null, null, null, turns, null, "b");
        var purged = new AdminMetrics.AdminAdvisorSession("s2", at, "abcd1234", "h", null, "closed", null,
                null, null, null, turns, null, null);
        when(metrics.advisorSessions(50, java.util.Set.of())).thenReturn(List.of(
                new AdminMetricsRepository.AdvisorSessionRow(withVideo, "videos/x.mp4"),
                new AdminMetricsRepository.AdvisorSessionRow(purged, null)));
        when(playback.url("videos/x.mp4", 3600)).thenReturn("https://signed.test/x");

        AdminMetrics.AdminAdvisorSessions page = service.advisorSessions(50);

        assertThat(page.playbackExpiresInSec()).isEqualTo(3600);
        assertThat(page.sessions()).extracting(AdminMetrics.AdminAdvisorSession::videoUrl)
                .containsExactly("https://signed.test/x", null);
        assertThat(page.sessions().get(0)).usingRecursiveComparison().ignoringFields("videoUrl").isEqualTo(withVideo);
    }
}
