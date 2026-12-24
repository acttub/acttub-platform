package com.acttub.actingapi.community.community.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.account.auth.app.AccountFacts;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class FeedbackRequestServiceTest {
    private static final UUID AUTHOR = UUID.randomUUID();
    private static final UUID VIEWER = UUID.randomUUID();
    private static final UUID VIDEO = UUID.randomUUID();
    private static final UUID POST = UUID.randomUUID();

    CommunityService community = mock(CommunityService.class);
    FeedbackRequests requests = mock(FeedbackRequests.class);
    FeedbackVideos videos = mock(FeedbackVideos.class);
    AccountFacts accounts = mock(AccountFacts.class);
    FeedbackRequestService service = new FeedbackRequestService(community, requests, videos, accounts);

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
        OffsetDateTime now = OffsetDateTime.now();
        return new CommunityPost(POST, AUTHOR, false, "question", "질문", "배우", "제목", "본문", 0, 0, 0, false, mine,
                now, now, "visible", List.of());
    }

    @Test
    void createPostsAQuestionWithTheDefaultTitleAndReferencesTheVideoWithoutAttachments() {
        when(videos.requireShareable(AUTHOR, VIDEO)).thenReturn(42_000);
        when(community.createPost(eq(AUTHOR), eq("question"), anyString(), eq("어깨가 굳어 보이나요?"), anyBoolean(), any()))
                .thenReturn(post(true));

        service.create(AUTHOR, VIDEO, "  ", "어깨가 굳어 보이나요?");

        ArgumentCaptor<String> title = ArgumentCaptor.forClass(String.class);
        verify(community).createPost(eq(AUTHOR), eq("question"), title.capture(), eq("어깨가 굳어 보이나요?"), eq(false),
                eq(List.of()));
        assertThat(title.getValue()).isEqualTo("연습 영상 피드백 부탁드려요");
        verify(requests).createWithVideo(eq(VIDEO), eq(42_000), any());
    }

    @Test
    void createStopsBeforeAnyPostWhenTheVideoCannotBeShared() {
        when(videos.requireShareable(AUTHOR, VIDEO)).thenThrow(new ApiException(404, "video_not_found"));

        assertThatThrownBy(() -> service.create(AUTHOR, VIDEO, "제목", "질문"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("video_not_found"));
        verify(community, never()).createPost(any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    void playbackIssuesAFreshUrlOnlyWhileTheLinkIsLive() {
        Instant expires = Instant.parse("2026-12-22T00:10:00Z");
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(POST)).thenReturn(Optional.of(new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(videos.playable(AUTHOR, VIDEO)).thenReturn(Optional.of(new FeedbackVideos.Playable("https://play/x", expires)));

        var playback = service.playback(POST, VIEWER);

        assertThat(playback.status()).isEqualTo("available");
        assertThat(playback.playbackUrl()).isEqualTo("https://play/x");
        assertThat(playback.durationMs()).isEqualTo(42_000);
    }

    @Test
    void withdrawnRequestsNeverAskTheLibraryForAnUrl() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(POST)).thenReturn(Optional.of(new FeedbackRequests.Link(POST, VIDEO, 42_000, true)));

        var playback = service.playback(POST, VIEWER);

        assertThat(playback.status()).isEqualTo("withdrawn");
        assertThat(playback.playbackUrl()).isNull();
        verify(videos, never()).playable(any(), any());
    }

    @Test
    void deletedOriginalOrPurgedFileIsUnavailable() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(POST)).thenReturn(Optional.of(new FeedbackRequests.Link(POST, null, 42_000, false)));
        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");

        when(requests.find(POST)).thenReturn(Optional.of(new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(videos.playable(AUTHOR, VIDEO)).thenReturn(Optional.empty());
        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");
    }

    @Test
    void aWithdrawnAuthorsVideoIsUnavailableEvenWhenTheFileIsKept() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(POST)).thenReturn(Optional.of(new FeedbackRequests.Link(POST, VIDEO, 42_000, false)));
        when(accounts.active(AUTHOR)).thenReturn(false);

        assertThat(service.playback(POST, VIEWER).status()).isEqualTo("unavailable");
        verify(videos, never()).playable(any(), any());
    }

    @Test
    void anOrdinaryPostHasNoVideoAndAHiddenOrBlockedPostStaysNotFound() {
        when(community.visiblePost(POST, VIEWER)).thenReturn(post(false));
        when(requests.find(POST)).thenReturn(Optional.empty());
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
