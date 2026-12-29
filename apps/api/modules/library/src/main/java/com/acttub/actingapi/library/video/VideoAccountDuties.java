package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.profile.VideoRetention;
import com.acttub.actingapi.account.transfer.VideoOwnership;
import org.springframework.stereotype.Component;

/** 계정 닫기, 보관 기한 만료, 게스트 이관에서 영상이 맡는 일. 계정 쪽이 연 트랜잭션에 참여한다. */
@Component
class VideoAccountDuties implements AccountErasure, VideoRetention, VideoOwnership {
    private final VideoRepository videos;
    private final VideoObjectCleanup cleanup;

    VideoAccountDuties(VideoRepository videos, VideoObjectCleanup cleanup) {
        this.videos = videos;
        this.cleanup = cleanup;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return Set.of(AccountErasureStep.VIDEO_FILES);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        // 보관 동의가 있어도 먼저 잠근다. 회차 시작도 같은 영상 행을 잠근다.
        videos.lockAll(account.userId());
        return account.retainMedia() ? List.of() : purgeFilesOf(account.userId(), account.now());
    }

    @Override
    public List<UUID> purgeFilesOf(UUID userId, Instant now) {
        // 파기 표시 전에 미확정 예약·영상·포스터의 키를 모은다. 받아쓰기는 남긴다.
        List<String> keys = videos.filesOf(userId);
        List<UUID> scheduled = keys.isEmpty() ? List.of() : List.of(cleanup.scheduleObjectDelete(userId, keys, now, now));
        videos.purgeAll(userId, now);
        return scheduled;
    }

    @Override
    public void reassign(UUID from, UUID to) {
        // 마무리는 예약 행을 잡고 영상을 만든다. 예약부터 옮겨야 그 사이에 확정된 영상까지 함께 넘어온다.
        videos.clearDuplicateRequests(from, to);
        videos.moveIntents(from, to);
        videos.moveVideos(from, to);
    }
}
