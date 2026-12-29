package com.acttub.actingapi.community.community.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.account.auth.app.AccountFacts;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class FeedbackRequestServiceTest {
    private static final UUID AUTHOR = UUID.randomUUID();
    private static final UUID VIEWER = UUID.randomUUID();
    private static final UUID VIDEO = UUID.randomUUID();
    private static final UUID POST = UUID.randomUUID();

    CommunityService community = mock(CommunityService.class);
    FeedbackRequests requests = mock(FeedbackRequests.class);
    FeedbackVideos videos = mock(FeedbackVideos.class);
    AccountFacts accounts = mock(AccountFacts.class);
    FeedbackRequestService service = new FeedbackRequestService(
            community, new CommunityWrites(mock(CommunityRepository.class), new CanonicalJson(new ObjectMapper())), requests, videos, accounts);

    @BeforeEach
    void wire() {
        when(accounts.active(AUTHOR)).thenReturn(true);
        when(requests.createWithVideo(any(), anyInt(), any())).thenAnswer(call -> {
            Supplier<CommunityPost> create = call.getArgument(2);
            return create.get();
        });
    }

    private static int anyInt() {
        return org.mockito.ArgumentMatchers.anyInt();
    }

    private static CommunityPost post(boolean mine) {
        OffsetDateTime now = OffsetDateTime.parse("2026-12-22T00:00:00Z");
        return new CommunityPost(POST, AUTHOR, false, "question", "질문", "배우", "제목", "본문", 0, 0, 0, false, mine,
                now, now, "visible", List.of());
    }

    @Test
    void createPostsAQuestionWithTheDefaultTitleAndReferencesTheVideoWithoutAttachments() {
        when(videos.requireShareable(AUTHOR, VIDEO)).thenReturn(42_000);
        CommunityRepository.NewPost expected = new CommunityRepository.NewPost(
                "question", "연습 영상 피드백 부탁드려요", "어깨가 굳어 보이나요?", false, List.of(), null);
        when(community.insertPost(AUTHOR, expected, null)).thenReturn(post(true));

        assertThat(service.create(AUTHOR, VIDEO, "  ", "어깨가 굳어 보이나요?", null)).isEqualTo(new Written<>(post(true), true));

        verify(requests).createWithVideo(eq(VIDEO), eq(42_000), any());
    }

    @Test
    void createStopsBeforeAnyPostWhenTheVideoCannotBeShared() {
        when(videos.requireShareable(AUTHOR, VIDEO)).thenThrow(new ApiException(404, "video_not_found"));

        assertThatThrownBy(() -> service.create(AUTHOR, VIDEO, "제목", "질문", null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("video_not_found"));
        verify(community, never()).insertPost(any(), any(), any());
    }

    @Test
    void playbackIssuesAFreshUrlOnlyWhileTheLinkIsLive() {
        Instant expires = Instant.parse("2026-12-22T00:10:00Z");
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(List.of(POST))).thenReturn(Map.of(POST, new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(videos.playable(AUTHOR, VIDEO)).thenReturn(Optional.of(new FeedbackVideos.Playable("https://play/x", expires)));

        var playback = service.playback(POST, VIEWER);

        assertThat(playback.status()).isEqualTo("available");
        assertThat(playback.playbackUrl()).isEqualTo("https://play/x");
        assertThat(playback.durationMs()).isEqualTo(42_000);
    }

    @Test
    void withdrawnRequestsNeverAskTheLibraryForAnUrl() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(List.of(POST))).thenReturn(Map.of(POST, new FeedbackRequests.Link(POST, VIDEO, 42_000, true)));

        var playback = service.playback(POST, VIEWER);

        assertThat(playback.status()).isEqualTo("withdrawn");
        assertThat(playback.playbackUrl()).isNull();
        verify(videos, never()).playable(any(), any());
    }

    @Test
    void deletedOriginalOrPurgedFileIsUnavailable() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(List.of(POST))).thenReturn(Map.of(POST, new FeedbackRequests.Link(POST, null, 42_000, false)));
        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");

        when(requests.find(List.of(POST))).thenReturn(Map.of(POST, new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(videos.playable(AUTHOR, VIDEO)).thenReturn(Optional.empty());
        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");
    }

    @Test
    void aWithdrawnAuthorsVideoIsUnavailableEvenWhenTheFileIsKept() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(List.of(POST))).thenReturn(Map.of(POST, new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(accounts.active(AUTHOR)).thenReturn(false);

        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");
        verify(videos, never()).playable(any(), any());
    }

    @Test
    void anOrdinaryPostHasNoVideoAndAHiddenOrBlockedPostStaysNotFound() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(List.of(POST))).thenReturn(Map.of());
        assertThatThrownBy(() -> service.playback(POST, VIEWER)).isInstanceOf(ApiException.class);

        when(community.visiblePost(POST, VIEWER)).thenThrow(new ApiException(404, "post_not_found"));
        assertThatThrownBy(() -> service.playback(POST, VIEWER)).isInstanceOf(ApiException.class);
        verify(videos, never()).playable(any(), any());
    }

    @Test
    void onlyTheAuthorCanWithdraw() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        assertThatThrownBy(() -> service.withdraw(POST, VIEWER))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("not_author"));
        verify(requests, never()).withdraw(any());

        when(community.visiblePost(POST, AUTHOR)).thenReturn(post(true));
        when(requests.withdraw(POST)).thenReturn(true);
        service.withdraw(POST, AUTHOR);
        verify(requests).withdraw(POST);
    }
}
