package com.acttub.actingapi.account.profile.app;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.IdleGuests;
import com.acttub.actingapi.account.auth.app.StaleRefreshTokens;
import com.acttub.actingapi.account.portfolio.app.AbandonedPortfolioPhotos;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.stereotype.Service;

/**
 * 계정 영역에서 매일 도는 일 (SOMA-528 계정 스펙 「정해진 시각에 도는 일」).
 *
 * <ol>
 *   <li>만료되거나 폐기된 지 30일 지난 리프레시 토큰 행을 지운다. 그 전까지는 이미 바뀐 토큰이 다시 온
 *       것을 알아보는 일과 문제 추적에 쓴다 (account.login).</li>
 *   <li>마지막 활동 30일 지난 게스트를 <b>탈퇴와 같은 절차로</b> 파기한다 (account.guest). 옮겨진 게스트는
 *       이미 닫혀 있어 대상이 아니다. 마지막 활동에는 리딩의 쓰기(대본 등록·회차 시작·진행 저장·녹음 올리기·
 *       암기 갱신)도 든다(specs/reading).</li>
 *   <li>탈퇴 3년 지난 계정의 신원 해시 행과, 보관 동의로 남겨 두었던 영상 객체·리딩 녹음(행과 객체)을 파기한다
 *       (account.withdraw, ADR-029). 객체 삭제는 탈퇴와 같은 정리 장부로 간다.</li>
 *   <li>올리다 만 프로필·포트폴리오 사진을 시한이 하루 지난 뒤 정리 장부에 올린다. 다시 올리면 그때 치워지지만, 다시
 *       올리지 않는 회원의 사진은 탈퇴할 때까지 남는다.</li>
 *   <li>7일 지난 해제 재시도를 치우고 7일 넘게 실패한 객체 삭제를 알린다 — {@link AccountCleanupLedger#runDue} 가
 *       하는 일이고 5분마다도 돈다.</li>
 *   <li>쓰였거나 시한이 지난 지 30일 지난 이관 코드 행을 지운다. 쓰인 코드는 "옮겨진 게스트"의 표식이라
 *       그 게스트의 리프레시 토큰이 살 수 있는 30일 동안은 남겨야 한다.</li>
 *   <li>기록한 지 14개월 지난 웹 UTM을 지운다. Airbridge 설치 귀속의 보존 규칙은 바꾸지 않는다.</li>
 *   <li>1년 지난 작업·알림 기록을 지운다 ({@link YearOldRecords}).</li>
 * </ol>
 *
 * <p>한 가지가 실패해도 나머지는 돈다. 실패는 보고하고 다음 날 다시 시도한다 — 모두 멱등이다.
 */
@Service
public class AccountHousekeeping {
    static final Duration TOKEN_RETENTION = Duration.ofDays(30);
    static final Duration GUEST_IDLE = Duration.ofDays(30);
    static final Duration TRANSFER_CODE_RETENTION = Duration.ofDays(30);
    /** 올리기 주소가 죽기 직전에 시작한 올리기까지 끝나고도 남는 여유. */
    static final Duration ABANDONED_UPLOAD_GRACE = Duration.ofDays(1);
    static final int IDENTITY_HASH_YEARS = 3;

    private final AccountClosure closure;
    private final ProfileRepository profiles;
    private final SignupAttributionRepository attributions;
    private final ProfileService accounts;
    private final StaleRefreshTokens refreshTokens;
    private final IdleGuests idleGuests;
    private final StaleTransferCodes transferCodes;
    private final DeletedPracticePurge deletedPractices;
    private final AbandonedPortfolioPhotos portfolioPhotos;
    private final AccountCleanupLedger cleanup;
    private final List<YearOldRecords> yearOldRecords;
    private final FailureReporter failureReporter;
    private final Clock clock;

    public AccountHousekeeping(
            AccountClosure closure,
            ProfileRepository profiles,
            SignupAttributionRepository attributions,
            ProfileService accounts,
            StaleRefreshTokens refreshTokens,
            IdleGuests idleGuests,
            StaleTransferCodes transferCodes,
            DeletedPracticePurge deletedPractices,
            AbandonedPortfolioPhotos portfolioPhotos,
            AccountCleanupLedger cleanup,
            List<YearOldRecords> yearOldRecords,
            FailureReporter failureReporter,
            Clock clock) {
        this.closure = closure;
        this.profiles = profiles;
        this.attributions = attributions;
        this.accounts = accounts;
        this.refreshTokens = refreshTokens;
        this.idleGuests = idleGuests;
        this.transferCodes = transferCodes;
        this.deletedPractices = deletedPractices;
        this.portfolioPhotos = portfolioPhotos;
        this.cleanup = cleanup;
        this.yearOldRecords = yearOldRecords;
        this.failureReporter = failureReporter;
        this.clock = clock;
    }

    public void runDaily() {
        Instant now = clock.instant();
        step("refreshTokens", () -> refreshTokens.deleteStale(now.minus(TOKEN_RETENTION)));
        step("idleGuests", () -> {
            for (UUID guest : idleGuests.find(now.minus(GUEST_IDLE))) {
                step("idleGuest", () -> accounts.withdraw(guest));
            }
        });
        // 3년은 달력의 3년이다. 한국 시간의 날짜로 센다(탈퇴 시각의 3년 뒤 같은 시각).
        Instant threeYearsAgo = now.atZone(SEOUL).minusYears(IDENTITY_HASH_YEARS).toInstant();
        step("retention", () -> cleanup.attempt(closure.purgeRetained(threeYearsAgo, now)));
        // 지운 연습의 보관 영상은 지운 날부터 3년, 보관 동의를 거절로 바꾸면 다음 정리에서 파기한다(SOMA-985).
        step("deletedPractices", () -> cleanup.attempt(deletedPractices.purgeExpired(threeYearsAgo, now)));
        // 장부에 올리기만 한다. 바로 아래 cleanup 이 이번에 함께 지운다.
        Instant abandonedBefore = now.minus(ABANDONED_UPLOAD_GRACE);
        step("profilePhotoUploads", () -> profiles.discardAbandonedPhotoUploads(abandonedBefore, now));
        step("portfolioPhotoUploads", () -> portfolioPhotos.discardAbandoned(abandonedBefore, now));
        step("cleanup", cleanup::runDue);
        step("transferCodes", () -> transferCodes.deleteStale(now.minus(TRANSFER_CODE_RETENTION)));
        Instant fourteenMonthsAgo = now.atZone(SEOUL).minusMonths(14).toInstant();
        step("webAttributions", () -> attributions.deleteExpiredWebAttributions(fourteenMonthsAgo));
        Instant yearAgo = now.atZone(SEOUL).minusYears(1).toInstant();
        yearOldRecords.forEach(records -> step("yearOldRecords", () -> records.deleteBefore(yearAgo)));
    }

    private void step(String name, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException failure) {
            failureReporter.report(failure, new FailureContext("AccountHousekeeping." + name));
        }
    }
}
