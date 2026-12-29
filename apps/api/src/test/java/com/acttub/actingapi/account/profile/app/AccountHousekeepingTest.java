package com.acttub.actingapi.account.profile.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.IdleGuests;
import com.acttub.actingapi.account.auth.app.StaleRefreshTokens;
import com.acttub.actingapi.account.portfolio.app.AbandonedPortfolioPhotos;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class AccountHousekeepingTest {
    private final AccountClosure closure = mock(AccountClosure.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SignupAttributionRepository attributions = mock(SignupAttributionRepository.class);
    private final ProfileService accounts = mock(ProfileService.class);
    private final StaleRefreshTokens refreshTokens = mock(StaleRefreshTokens.class);
    private final IdleGuests idleGuests = mock(IdleGuests.class);
    private final StaleTransferCodes transferCodes = mock(StaleTransferCodes.class);
    private final DeletedPracticePurge deletedPractices = mock(DeletedPracticePurge.class);
    private final AbandonedPortfolioPhotos portfolioPhotos = mock(AbandonedPortfolioPhotos.class);
    private final AccountCleanupLedger cleanup = mock(AccountCleanupLedger.class);
    private final YearOldRecords jobs = mock(YearOldRecords.class);
    private final YearOldRecords reminders = mock(YearOldRecords.class);
    private final RecordingFailureReporter failures = new RecordingFailureReporter();
    private final AccountHousekeeping housekeeping = new AccountHousekeeping(
            closure, profiles, attributions, accounts, refreshTokens, idleGuests, transferCodes, deletedPractices,
            portfolioPhotos, cleanup, List.of(jobs, reminders), failures,
            Clock.fixed(Instant.parse("2026-10-02T19:30:00Z"), ZoneOffset.UTC));

    @Test
    @DisplayName("account.withdraw: 매일 도는 일은 한 가지가 실패해도 나머지가 돌고, 실패는 보고된다")
    void oneFailingStepDoesNotStopTheRest() {
        UUID broken = UUID.randomUUID();
        UUID fine = UUID.randomUUID();
        when(refreshTokens.deleteStale(any())).thenThrow(new IllegalStateException("db is busy"));
        when(idleGuests.find(any())).thenReturn(List.of(broken, fine));
        when(jobs.deleteBefore(any())).thenThrow(new IllegalStateException("db is busy"));
        doThrow(new IllegalStateException("storage is down")).when(accounts).withdraw(broken);
        when(closure.purgeRetained(any(), any())).thenReturn(List.of());

        housekeeping.runDaily();

        verify(accounts).withdraw(fine);
        Instant yesterday = Instant.parse("2026-10-01T19:30:00Z");
        Instant now = Instant.parse("2026-10-02T19:30:00Z");
        InOrder uploadsThenLedger = inOrder(profiles, portfolioPhotos, cleanup);
        uploadsThenLedger.verify(profiles).discardAbandonedPhotoUploads(yesterday, now);
        uploadsThenLedger.verify(portfolioPhotos).discardAbandoned(yesterday, now);
        uploadsThenLedger.verify(cleanup).runDue();
        verify(transferCodes).deleteStale(any());
        verify(attributions).deleteExpiredWebAttributions(any());
        verify(reminders).deleteBefore(Instant.parse("2025-10-02T19:30:00Z"));
        assertThat(failures.contexts())
                .containsExactly("AccountHousekeeping.refreshTokens", "AccountHousekeeping.idleGuest",
                        "AccountHousekeeping.yearOldRecords");
    }

    @Test
    @DisplayName("account.withdraw: 3년은 달력의 3년이다 — 한국 시간으로 3년 전 같은 시각보다 앞선 탈퇴만 고른다")
    void threeYearsAreCalendarYears() {
        when(idleGuests.find(any())).thenReturn(List.of());
        when(closure.purgeRetained(any(), any())).thenReturn(List.of());

        housekeeping.runDaily();

        verify(closure).purgeRetained(Instant.parse("2023-10-02T19:30:00Z"), Instant.parse("2026-10-02T19:30:00Z"));
        verify(attributions).deleteExpiredWebAttributions(Instant.parse("2025-08-02T19:30:00Z"));
    }
}
