package com.acttub.actingapi.community.community.app;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountFacts;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;

/**
 * 연습 영상 피드백 요청의 규칙(community.feedback, SOMA-1307). 요청 글은 분류 「질문」의 평범한 글이고, 영상은 복사하지 않고
 * 내 보관함 영상을 가리킨다. <b>재생할 때마다</b> 글을 볼 수 있는지(가려짐·차단)와 철회, 글쓴이의 탈퇴, 원본 삭제·파기 여부를 다시 확인하고
 * 짧은 서명 주소를 새로 내준다 — 주소를 글에 저장하지 않으므로 철회·삭제 뒤에는 기존 글과 링크에서도 볼 수 없다.
 * 대본·AI 코칭 대화·다른 연습 기록은 이 글에 닿는 길이 없다(연결은 영상 id 하나뿐이다).
 */
@Service
public class FeedbackRequestService {
    static final String CATEGORY = "question";
    static final String DEFAULT_TITLE = "연습 영상 피드백 부탁드려요";

    /** 재생 확인 결과. {@code status} 는 available·withdrawn·unavailable 이고 available 일 때만 주소가 있다. */
    public record Playback(String status, String playbackUrl, Instant playbackExpiresAt, Integer durationMs) {
        static Playback of(String status) {
            return new Playback(status, null, null, null);
        }
    }

    private final CommunityService community;
    private final FeedbackRequests requests;
    private final FeedbackVideos videos;
    private final AccountFacts accounts;

    public FeedbackRequestService(
            CommunityService community, FeedbackRequests requests, FeedbackVideos videos, AccountFacts accounts) {
        this.community = community;
        this.requests = requests;
        this.videos = videos;
        this.accounts = accounts;
    }

    /**
     * 내 영상으로 피드백 요청 글을 올린다. 제목을 비우면 기본 제목이 붙는다.
     *
     * @throws ApiException 404 video_not_found(없거나 남의 영상), 422 video_not_ready(파일이 파기됨), 422 community_contact_info
     */
    public CommunityPost create(UUID authorId, UUID videoId, String title, String question) {
        int durationMs = videos.requireShareable(authorId, videoId);
        String effectiveTitle = title == null || title.isBlank() ? DEFAULT_TITLE : title;
        return requests.createWithVideo(videoId, durationMs,
                () -> community.createPost(authorId, CATEGORY, effectiveTitle, question, false, List.of()));
    }

    /** 글이 피드백 요청이면 영상의 공개 상태(shared·withdrawn). 아니면 비어 있다. */
    public Optional<String> shareStatus(UUID postId) {
        return requests.find(postId).map(link -> link.withdrawn() ? "withdrawn" : "shared");
    }

    /**
     * 요청 글의 영상을 재생할 수 있는지 확인하고 짧은 서명 주소를 새로 낸다. 「영상·녹음 보관·활용」에 동의한 회원의 영상은 연습을
     * 지우면 보관 계정으로 옮겨지고 탈퇴하면 그 회원 이름으로 남는다. 둘 다 파일이 있어도 다른 회원에게는 내주지 않는다.
     *
     * @throws ApiException 404 post_not_found(글이 없거나 보이지 않거나 피드백 요청이 아님)
     */
    public Playback playback(UUID postId, UUID viewerId) {
        CommunityPost post = community.visiblePost(postId, viewerId);
        FeedbackRequests.Link link = requests.find(postId)
                .orElseThrow(() -> new ApiException(404, "post_not_found"));
        if (link.withdrawn()) {
            return Playback.of("withdrawn");
        }
        if (link.videoId() == null || !accounts.active(post.authorId())) {
            return Playback.of("unavailable");
        }
        return videos.playable(post.authorId(), link.videoId())
                .map(p -> new Playback("available", p.url(), p.expiresAt(), link.durationMs()))
                .orElseGet(() -> Playback.of("unavailable"));
    }

    /**
     * 공개를 철회한다. 글과 댓글은 남고 영상만 보이지 않는다. 이미 철회했어도 성공이다.
     *
     * @throws ApiException 404 post_not_found, 403 not_author
     */
    public void withdraw(UUID postId, UUID authorId) {
        CommunityPost post = community.visiblePost(postId, authorId);
        if (!post.mine()) {
            throw new ApiException(403, "not_author");
        }
        if (!requests.withdraw(postId)) {
            throw new ApiException(404, "post_not_found");
        }
    }
}
