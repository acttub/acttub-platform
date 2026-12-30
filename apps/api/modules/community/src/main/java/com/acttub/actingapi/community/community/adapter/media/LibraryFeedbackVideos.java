package com.acttub.actingapi.community.community.adapter.media;

import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.community.community.app.FeedbackVideos;
import com.acttub.actingapi.library.video.app.VideoService;
import com.acttub.actingapi.library.video.app.VideoViews.VideoView;
import org.springframework.stereotype.Component;

/** 보관함 서비스로 연습 영상을 확인하고 재생 주소를 받는다. 영상은 복사하지 않는다. */
@Component
class LibraryFeedbackVideos implements FeedbackVideos {
    private final VideoService videos;

    LibraryFeedbackVideos(VideoService videos) {
        this.videos = videos;
    }

    @Override
    public int requireShareable(UUID userId, UUID videoId) {
        return videos.requireShareable(userId, videoId).durationMs();
    }

    @Override
    public Optional<Playable> playable(UUID ownerId, UUID videoId) {
        VideoView video = videos.playbackForViewer(ownerId, videoId);
        return video == null ? Optional.empty() : Optional.of(new Playable(video.playbackUrl(), video.playbackExpiresAt()));
    }
}
