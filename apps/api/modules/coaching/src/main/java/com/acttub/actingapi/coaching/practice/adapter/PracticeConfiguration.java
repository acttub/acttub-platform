package com.acttub.actingapi.coaching.practice.adapter;

import java.time.Clock;
import java.util.Set;

import com.acttub.actingapi.coaching.practice.app.CoachingPlan;
import com.acttub.actingapi.coaching.practice.app.CoachingRewardRepository;
import com.acttub.actingapi.coaching.practice.app.PracticePosters;
import com.acttub.actingapi.coaching.practice.app.PracticeRepository;
import com.acttub.actingapi.coaching.practice.app.PracticeService;
import com.acttub.actingapi.coaching.practice.app.PracticeVideoPurge;
import com.acttub.actingapi.coaching.practice.app.PreviousConversations;
import com.acttub.actingapi.coaching.practice.app.RewardedCoachingService;
import com.acttub.actingapi.library.video.app.VideoService;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 0.1.0 회차 서비스의 조립.
 */
@Configuration
class PracticeConfiguration {

    @Bean
    PracticeService practiceService(
            PracticeRepository practices,
            PreviousConversations previousConversations,
            PracticePosters posters,
            @Value("${ACTTUB_GUEST_DAILY_ANALYSIS_LIMIT_ENABLED:true}") boolean guestDailyAnalysisLimitEnabled,
            ObjectProvider<CoachingPlan> plan,
            ObjectProvider<com.acttub.actingapi.coaching.practice.app.ReadingVoice> readingVoice,
            ObjectProvider<com.acttub.actingapi.coaching.practice.app.PracticeGroupErasure> groupErasure,
            RewardedCoachingService rewardedCoaching,
            ObjectProvider<com.acttub.actingapi.coaching.practice.app.AnalysisQueue> analysisQueue,
            Clock clock) {
        // 무료 코칭 한도(SOMA-818)는 결제 도메인이 구현한다. 그 빈이 없는 조립(좁은 테스트 등)에서는 한도가 없다.
        // 리딩 녹음으로 시작하는 코칭(SOMA-791)은 리딩 도메인이 확인한다. 스위치가 꺼졌으면 그 빈이 없고 시작은 404 다.
        // 보상형 광고로 받은 1회(SOMA-1067)는 스위치가 꺼져 있으면 0 을 더한다.
        return new PracticeService(practices, previousConversations, posters, guestDailyAnalysisLimitEnabled,
                plan.getIfAvailable(() -> CoachingPlan.UNLIMITED), clock)
                .withReadingVoice(readingVoice.getIfAvailable(() -> com.acttub.actingapi.coaching.practice.app.ReadingVoice.OFF))
                .withGroupErasure(groupErasure.getIfAvailable())
                .withCoachingBonus(rewardedCoaching)
                // 스케줄러는 이 서비스보다 늦게 만들어질 수 있어 부를 때 찾는다. 워커를 끈 서버에는 없다.
                .withAnalysisQueue(() -> analysisQueue.ifAvailable(com.acttub.actingapi.coaching.practice.app.AnalysisQueue::added));
    }

    @Bean
    PracticeVideoPurge practiceVideoPurge(
            PracticeRepository practices, VideoService videos, FailureReporter failures, Clock clock) {
        return new PracticeVideoPurge(practices, videos, failures, clock);
    }

    /**
     * 무료 코칭 한도 뒤 「광고 보고 1회 더」(SOMA-1067). 기본은 꺼짐이고 하루 1회다. 장부 빈이 없는 조립(좁은 테스트 등)에서는
     * 스위치와 상관없이 꺼진다 — 꺼진 서비스는 장부를 읽지 않는다.
     */
    @Bean
    RewardedCoachingService rewardedCoachingService(
            @Value("${COACHING_REWARDED_AD_ENABLED:false}") boolean enabled,
            @Value("${COACHING_REWARDED_AD_DAILY_LIMIT:1}") int dailyLimit,
            @Value("${COACHING_REWARDED_AD_UNITS:}") Set<String> adUnits,
            ObjectProvider<CoachingPlan> plan,
            ObjectProvider<CoachingRewardRepository> rewards,
            Clock clock) {
        CoachingRewardRepository repository = rewards.getIfAvailable();
        return new RewardedCoachingService(enabled && repository != null, dailyLimit, adUnits,
                plan.getIfAvailable(() -> CoachingPlan.UNLIMITED), repository, clock);
    }
}
