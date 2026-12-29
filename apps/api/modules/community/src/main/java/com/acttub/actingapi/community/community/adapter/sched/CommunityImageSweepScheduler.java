package com.acttub.actingapi.community.community.adapter.sched;

import com.acttub.actingapi.community.community.app.CommunityImageService;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 글에 붙지 않은 채 24시간 지난 게시판 사진을 매시간 지우고(SOMA-873), 익명 글에 붙은 옛 키의 사진을 새 키로 옮긴다. 대본 원본 파일 정리
 * ({@code ScriptUploadSweepScheduler})와 같은 형태다. 테스트는 시계를 돌린 뒤 {@link CommunityImageService#sweepUnattached}
 * 를 직접 부른다.
 */
@Component
@ConditionalOnProperty(name = "COMMUNITY_IMAGE_SWEEP_ENABLED", havingValue = "true", matchIfMissing = true)
class CommunityImageSweepScheduler {
    private final CommunityImageService images;
    private final FailureReporter failures;

    CommunityImageSweepScheduler(CommunityImageService images, FailureReporter failures) {
        this.images = images;
        this.failures = failures;
    }

    /** 익명 글에 붙은 옛 키의 사진을 새 키로 옮긴다. 옮길 것이 없으면 조회 하나로 끝난다. */
    @Scheduled(initialDelayString = "${COMMUNITY_IMAGE_RENAME_INITIAL_DELAY_MS:10000}", fixedDelay = 60_000)
    void rename() {
        try {
            images.renameAnonymous();
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("CommunityImageSweepScheduler.rename"));
        }
    }

    @Scheduled(cron = "${COMMUNITY_IMAGE_SWEEP_CRON:0 25 * * * *}", zone = "Asia/Seoul")
    void run() {
        try {
            images.sweepUnattached();
        } catch (RuntimeException failure) {
            failures.report(failure, new FailureContext("CommunityImageSweepScheduler.run"));
        }
    }
}
