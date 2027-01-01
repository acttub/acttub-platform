package com.acttub.actingapi.coaching.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.PracticeRepository.Quota;
import com.acttub.actingapi.coaching.practice.PracticeRepository.StartOutcome;
import com.acttub.actingapi.coaching.practice.PracticeRepository.Started;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 무료 코칭 하루 3회(SOMA-818) — 플래그가 켜지고 Pro 가 아닐 때만 회차 한도를 건다. */
class FreeCoachingLimitTest {
    final PracticeRepository practices = mock(PracticeRepository.class);
    final MutableClock clock = new MutableClock(Instant.parse("2026-10-23T05:00:00Z"));
    final UUID user = UUID.randomUUID();

    PracticeService service(CoachingPlan plan) {
        return service(plan, mock(RewardedCoachingService.class), AnalysisQueue.NONE);
    }

    private PracticeService service(CoachingPlan plan, RewardedCoachingService bonus, AnalysisQueue queue) {
        return new PracticeService(practices, mock(PracticePosters.class), true,
                plan, clock, ReadingVoice.OFF, null, bonus, queue);
    }

    PracticeService.Draft talk() {
        return new PracticeService.Draft(UUID.randomUUID(), null, null, null, null, null, null, null, null, "concern", null, null);
    }

    @Test
    @DisplayName("한도가 걸리면 오늘 0시(KST) 이후 회차 3개 한도를 넘겨 429 free_daily_coaching_limit")
    void limited() {
        when(practices.startWithoutVideo(eq(user), any(), any(), any())).thenReturn(new Started(StartOutcome.QUOTA, null));
        assertThatThrownBy(() -> service(id -> true).start(user, false, talk()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("free_daily_coaching_limit"));
        ArgumentCaptor<Quota> quota = ArgumentCaptor.forClass(Quota.class);
        verify(practices).startWithoutVideo(eq(user), any(), quota.capture(), any());
        assertThat(quota.getValue().kind()).isEqualTo(Quota.Kind.SESSIONS);
        assertThat(quota.getValue().limit()).isEqualTo(3);
        assertThat(quota.getValue().since().atOffset(ZoneOffset.ofHours(9)).getHour()).isZero();
    }

    @Test
    @DisplayName("보상형 광고로 받은 회차(SOMA-1067)가 있으면 그만큼 오늘 한도가 늘고, 한도 비대상에게는 묻지도 않는다")
    void rewardedSessionsRaiseTodaysLimit() {
        when(practices.startWithoutVideo(eq(user), any(), any(), any())).thenReturn(new Started(StartOutcome.QUOTA, null));
        var bonus = mock(RewardedCoachingService.class);
        when(bonus.extraSessions(eq(user), any())).thenReturn(1);
        assertThatThrownBy(() -> service(id -> true, bonus, AnalysisQueue.NONE).start(user, false, talk()))
                .isInstanceOf(ApiException.class);
        ArgumentCaptor<Quota> quota = ArgumentCaptor.forClass(Quota.class);
        verify(practices).startWithoutVideo(eq(user), any(), quota.capture(), any());
        assertThat(quota.getValue().limit()).isEqualTo(4);
        verify(bonus).extraSessions(user, quota.getValue().since());

        assertThatThrownBy(() -> service(CoachingPlan.UNLIMITED, bonus, AnalysisQueue.NONE).start(user, false, talk()))
                .isInstanceOf(ApiException.class);
        verifyNoMoreInteractions(bonus);
    }

    @Test
    @DisplayName("다시 분석도 새 회차와 같은 한도를 넘긴다 — 다 썼으면 429 free_daily_coaching_limit")
    void reanalysisUsesTheSameLimit() {
        when(practices.retryAnalysis(eq(user), any(), any(), any(), any(), any())).thenReturn(new Started(StartOutcome.QUOTA, null));
        assertThatThrownBy(() -> service(id -> true).retryAnalysis(user, false, UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("free_daily_coaching_limit"));
        ArgumentCaptor<Quota> quota = ArgumentCaptor.forClass(Quota.class);
        verify(practices).retryAnalysis(eq(user), any(), any(), any(), quota.capture(), any());
        assertThat(quota.getValue().kind()).isEqualTo(Quota.Kind.SESSIONS);
        assertThat(quota.getValue().limit()).isEqualTo(3);
    }

    @Test
    @DisplayName("회차를 새로 만들었을 때만 분석 워커를 깨운다 — 한도에 걸렸거나 같은 요청이 다시 오면 깨우지 않는다")
    void onlyANewPracticeWakesTheAnalysisWorker() {
        java.util.concurrent.atomic.AtomicInteger woken = new java.util.concurrent.atomic.AtomicInteger();
        PracticeService service = service(id -> true, mock(RewardedCoachingService.class), woken::incrementAndGet);
        for (StartOutcome outcome : java.util.List.of(StartOutcome.QUOTA, StartOutcome.REPLAYED, StartOutcome.CREATED)) {
            when(practices.startWithoutVideo(eq(user), any(), any(), any())).thenReturn(new Started(outcome, null));
            try {
                service.start(user, false, talk());
            } catch (RuntimeException refusedOrEmpty) {
                // 회차 내용이 없는 가짜 답이라 화면에 줄 답은 만들지 못한다. 깨웠는지만 본다.
            }
            assertThat(woken).as(outcome.name()).hasValue(outcome == StartOutcome.CREATED ? 1 : 0);
        }
    }

    @Test
    @DisplayName("플래그가 꺼져 있거나 Pro 면 한도를 넘기지 않는다")
    void unlimited() {
        when(practices.startWithoutVideo(eq(user), any(), any(), any())).thenReturn(new Started(StartOutcome.QUOTA, null));
        assertThatThrownBy(() -> service(CoachingPlan.UNLIMITED).start(user, false, talk()))
                .hasMessageContaining("guest_daily_analysis_limit");
        verify(practices).startWithoutVideo(eq(user), any(), eq(null), any());
    }
}
