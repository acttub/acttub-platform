package com.acttub.actingapi.coaching.practice;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.PracticeJpaRepository.RetainedVideo;
import com.acttub.actingapi.library.video.GroupVideo;
import com.acttub.actingapi.library.video.SharedVideos;
import com.acttub.actingapi.library.video.VideoObjectCleanup;
import org.springframework.stereotype.Repository;

/**
 * 지운 연습에서 보관 동의로 남긴 영상({@code deleted_practice_videos})과 무료 횟수 표시({@code practice_deletion_marks})의
 * 뒤처리 (practice.library 「연습 삭제」, SOMA-985).
 *
 * <p>영상 행을 고치는 것은 video 다({@link SharedVideos}). 여기는 어느 영상을 파기할지 고르고 객체 삭제를 장부에 올린다.
 * <b>트랜잭션을 열지 않는다</b> — 탈퇴의 트랜잭션이나 매일 정리가 여는 트랜잭션에 참여한다.
 */
@Repository
class DeletedPracticeVideoPurge {

    private static final Duration MARK_RETENTION = Duration.ofDays(40);

    private final PracticeJpaRepository practices;
    private final SharedVideos videos;
    private final VideoObjectCleanup cleanups;

    DeletedPracticeVideoPurge(PracticeJpaRepository practices, SharedVideos videos, VideoObjectCleanup cleanups) {
        this.practices = practices;
        this.videos = videos;
        this.cleanups = cleanups;
    }

    /**
     * 보관하던 지운 영상의 파일을 파기한다 — 지운 날부터 3년이 지났거나({@code deletedBefore}) 원래 주인의 보관 동의 현재 버전
     * 결정이 동의가 아니면(거절로 바꿈·새 버전에 아직 답하지 않음·탈퇴하며 거절). 함께 40일 지난 무료 횟수 표시를 지운다.
     *
     * @return 장부에 올린 객체 삭제들
     */
    List<UUID> purgeExpired(Instant deletedBefore, Instant now) {
        practices.forgetOldMarks(now.minus(MARK_RETENTION));
        return purge(practices.lockExpiredVideos(deletedBefore.atOffset(ZoneOffset.UTC)), now);
    }

    /** 보관 동의 없이 탈퇴하면 시한과 관계없이 원래 주인의 영상을 모두 파기한다. */
    List<UUID> purgeAllOf(UUID userId, Instant now) {
        return purge(practices.lockRetainedVideos(userId), now);
    }

    void forgetMarksOf(UUID userId) {
        practices.forgetMarksOf(userId);
    }

    private List<UUID> purge(List<RetainedVideo> rows, Instant now) {
        List<UUID> scheduled = new ArrayList<>();
        for (RetainedVideo row : rows) {
            if (row.purgedAt() == null) {
                GroupVideo video = new GroupVideo(row.id(), row.objectKey(), row.posterKey(), false);
                videos.purgeFile(video.id(), now);
                scheduled.add(cleanups.scheduleObjectDelete(row.userId(), video.objectKeys(), now, now));
            }
            practices.forgetRetainedVideo(row.id());
        }
        return List.copyOf(scheduled);
    }
}
