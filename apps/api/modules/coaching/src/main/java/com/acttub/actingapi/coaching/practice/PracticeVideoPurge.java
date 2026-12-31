package com.acttub.actingapi.coaching.practice;

import java.time.Clock;

import com.acttub.actingapi.coaching.practice.PracticeJpaRepository.VideoPurge;
import com.acttub.actingapi.library.video.VideoService;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.web.ApiException;

/**
 * 「분석 끝나면 영상 바로 지우기」를 고르고 시작한 회차의 영상 파일을 지운다 (practice.start). 분석 정리 주기(60초)가 부른다.
 *
 * <p>앱이 화면을 열 때 지우던 일이다. 앱을 지우거나 폰을 바꿔도 지켜지도록 서버가 맡는다. 지우는 방법은 배우가 직접 누르는
 * 「파일만 파기」와 같다 — 회차·노트·대화는 남는다.
 */
public class PracticeVideoPurge {
    private final PracticeRepository practices;
    private final VideoService videos;
    private final FailureReporter failures;
    private final Clock clock;

    public PracticeVideoPurge(PracticeRepository practices, VideoService videos, FailureReporter failures,
            Clock clock) {
        this.practices = practices;
        this.videos = videos;
        this.failures = failures;
        this.clock = clock;
    }

    /** 하나가 실패해도 나머지는 지운다. 실패한 것은 다음 주기에 다시 고른다. */
    public void run() {
        for (VideoPurge due : practices.dueVideoPurges(clock.instant())) {
            try {
                videos.purgeFile(due.ownerId(), due.videoId());
                practices.videoPurged(due.practiceId());
            } catch (ApiException changed) {
                // 고른 뒤에 공개 참여작이 됐거나 주인이 바뀌었다. 다음 주기에 지금 상태로 다시 고른다.
            } catch (RuntimeException failure) {
                failures.report(failure, new FailureContext("PracticeVideoPurge.run"));
            }
        }
    }
}
