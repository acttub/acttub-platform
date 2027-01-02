package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import com.acttub.actingapi.account.consent.ReadingConsents;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.VoiceEngine.Voiced;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class CloudVoiceServiceTest {
    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private final FakeRepository repository = new FakeRepository();
    private final FakeStorage storage = new FakeStorage();
    private final RecordingLlmTelemetry telemetry = new RecordingLlmTelemetry();
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private final BiFunction<String, String, byte[]> synthesizer = (text, voice) -> {
        calls.incrementAndGet();
        asked.add(text);
        return new byte[] {1, 2, 3, 4};
    };

    @Test
    void cacheKeySkipsFilesSavedBeforeWavFix() {
        String before = com.acttub.actingapi.platform.web.Hashing.sha256Hex(VoiceEngine.MODEL + "\nvoice\n안녕");
        assertThat(CloudVoiceService.hash("voice", "안녕")).isNotEqualTo(before);
    }

    @Test
    void statusReflectsConsentAndUsage() {
        repository.consent = "granted";
        repository.daily = 12;
        var status = service(settings()).status(USER, null, null);
        assertThat(status.available()).isTrue();
        assertThat(status.consent()).isEqualTo("granted");
        assertThat(status.dailyUsed()).isEqualTo(12);
    }

    @Test
    void reading_cast_theVoiceListEngineIsCloudOnlyWhenUsableGrantedWithRoomAndSwitchedOn() {
        repository.consent = "granted";
        repository.daily = 299;
        CloudVoiceService service = service(settings());
        assertThat(service.status(USER, null, null).engine(false)).isEqualTo(CloudVoiceService.Engine.CLOUD);
        assertThat(service.status(USER, null, null).engine(true)).as("앱 스위치를 끈 cloud_voice=off").isEqualTo(CloudVoiceService.Engine.DEVICE);

        repository.daily = 300;
        assertThat(service.status(USER, null, null).engine(false)).as("남은 한도가 없다").isEqualTo(CloudVoiceService.Engine.DEVICE);
        repository.daily = 0;
        repository.consent = "undecided";
        assertThat(service.status(USER, null, null).engine(false)).as("동의 전").isEqualTo(CloudVoiceService.Engine.DEVICE);
        repository.consent = "granted";
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        assertThat(service(ended).status(USER, null, null).engine(false)).as("무료 기간이 끝난 무료 배우").isEqualTo(CloudVoiceService.Engine.DEVICE);
    }

    @Test
    void missingConsentIsForbidden() {
        assertDetail(service(settings()), 403, "cloud_voice_consent_required");
    }

    @Test
    void cacheHitDoesNotSynthesizeOrIncrementEvenAtDailyLimit() {
        repository.consent = "granted";
        repository.daily = 300;
        repository.cached = true;
        var result = service(settings()).synthesize(USER, " hello ", "F1", null);
        assertThat(result.cached()).isTrue();
        assertThat(calls).hasValue(0);
        assertThat(repository.increments).isZero();
    }

    @Test
    void dailyLimitRejectsCacheMiss() {
        repository.consent = "granted";
        repository.daily = 300;
        assertDetail(service(settings()), 429, "cloud_voice_daily_limit");
    }

    @Test
    void cacheMissSynthesizesOnceStoresWavAndIncrementsUsage() {
        repository.consent = "granted";
        var result = service(settings()).synthesize(USER, " hello ", "F1", null);
        assertThat(result.cached()).isFalse();
        assertThat(calls).hasValue(1);
        assertThat(repository.increments).isEqualTo(1);
        assertThat(storage.lastKey).startsWith("reading-voice/").endsWith(".wav");
        assertThat(storage.lastBytes).startsWith(new byte[] {'R', 'I', 'F', 'F'});
    }

    @Test
    void longLineIsSynthesizedInSentenceChunksAndJoinedIntoOneWav() {
        repository.consent = "granted";
        String sentence = "가".repeat(79) + ". ";
        String text = sentence.repeat(5).trim();
        var result = service(settings()).synthesize(USER, text, "F1", null);
        assertThat(result.cached()).isFalse();
        assertThat(asked).hasSize(3).allSatisfy(part -> assertThat(part).hasSizeBetween(1, VoiceChunks.CHARS).endsWith("."));
        assertThat(String.join(" ", asked)).isEqualTo(text);
        assertThat(repository.increments).isEqualTo(1);
        assertThat(storage.lastBytes).hasSize(44 + 3 * 4);
        // 크기를 맞춘 뒤라 값은 달라도 같은 조각 셋이 차례로 이어져 있다.
        byte[] piece = java.util.Arrays.copyOfRange(storage.lastBytes, 44, 48);
        assertThat(piece).isNotEqualTo(new byte[4]);
        assertThat(java.util.Arrays.copyOfRange(storage.lastBytes, 48, 52)).isEqualTo(piece);
        assertThat(java.util.Arrays.copyOfRange(storage.lastBytes, 52, 56)).isEqualTo(piece);
    }

    @Test
    void rejectsEmptyOrOverMaxLine() {
        repository.consent = "granted";
        var target = service(settings());
        for (String text : List.of("  ", "가".repeat(CloudVoiceService.MAX_CHARS + 1))) {
            assertThatThrownBy(() -> target.synthesize(USER, text, "F1", null))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).isEqualTo("invalid_voice_request"));
        }
        assertThat(calls).hasValue(0);
    }

    @Test
    void unavailableWithoutAVoiceKeyFreePeriodEndedOrMonthlyCapReached() {
        repository.consent = "granted";
        assertDetail(new CloudVoiceService(repository, storage, new VoiceEngine(List.of(), Clock.systemUTC()), settings(),
                Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), VoicePlan.NONE, NO_SESSION, null, telemetry), 503, "cloud_voice_unavailable");
        assertDetail(service(new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000)), 503, "cloud_voice_unavailable");
        repository.monthly = 75_000;
        assertDetail(service(settings()), 503, "cloud_voice_unavailable");
    }

    @Test
    void afterFreePeriodOnlyProCanUseAndStatusHidesFreeDate() {
        repository.consent = "granted";
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        CloudVoiceService free = new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> false, NO_SESSION, null, telemetry);
        assertThat(free.status(USER, null, null).available()).isFalse();
        assertThat(free.status(USER, null, null).freeUntil()).isNull();
        assertDetail(free, 503, "cloud_voice_unavailable");

        CloudVoiceService pro = new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> true, NO_SESSION, null, telemetry);
        assertThat(pro.status(USER, null, null).available()).isTrue();
        assertThat(pro.status(USER, null, null).freeUntil()).isNull();
        assertThat(pro.synthesize(USER, "안녕하세요.", "F1", null)).isNotNull();
    }

    @Test
    void duringFreePeriodEveryoneCanUseAndStatusShowsFreeDate() {
        CloudVoiceService target = new CloudVoiceService(repository, storage, engine(synthesizer), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> false, NO_SESSION, null, telemetry);
        assertThat(target.status(USER, null, null).available()).isTrue();
        assertThat(target.status(USER, null, null).freeUntil()).isEqualTo(OffsetDateTime.parse("2026-11-30T23:59:59+09:00"));
    }

    @Test
    void proIsNotBlockedByServiceWideMonthlyCap() {
        repository.monthly = 75_000;
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        CloudVoiceService pro = new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> true, NO_SESSION, null, telemetry);
        assertThat(pro.status(USER, null, null).available()).isTrue();
    }

    private CloudVoiceService pro() {
        return new CloudVoiceService(repository, storage, engine(synthesizer), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), id -> true, NO_SESSION, null, telemetry);
    }

    @Test
    void proUsesAccountMonthEvenDuringFreePeriodAndIgnoresDailyAndGlobalCaps() {
        repository.consent = "granted";
        repository.daily = 300;
        repository.monthly = 90_000;
        repository.accountMonthly = 1_234;
        var status = pro().status(USER, null, null);
        assertThat(status.available()).isTrue();
        assertThat(status.dailyLimit()).isEqualTo(10_000);
        assertThat(status.dailyUsed()).isEqualTo(1_234);
        assertThat(pro().synthesize(USER, "새 대사", "F1", null).cached()).isFalse();
        assertThat(repository.accountMonthly).isEqualTo(1_235);
    }

    @Test
    void proAllowsTenThousandthLineButRejectsTheNextOne() {
        repository.consent = "granted";
        repository.accountMonthly = 9_999;
        assertThat(pro().synthesize(USER, "마지막 한 줄", "F1", null).cached()).isFalse();
        assertThat(repository.accountMonthly).isEqualTo(10_000);
        assertDetail(pro(), 429, "cloud_voice_monthly_limit");
        assertThat(calls).hasValue(1);
    }

    @Test
    void proCacheHitDoesNotChargeEvenAtMonthlyCap() {
        repository.consent = "granted";
        repository.accountMonthly = 10_000;
        repository.cached = true;
        assertThat(pro().synthesize(USER, "이미 만든 줄", "F1", null).cached()).isTrue();
        assertThat(calls).hasValue(0);
        assertThat(repository.increments).isZero();
    }

    @Test
    void proMonthlyRaceAtFinalRecordReturns429Not503() {
        repository.consent = "granted";
        repository.loseMonthlyRace = true;
        assertDetail(pro(), 429, "cloud_voice_monthly_limit");
        assertThat(repository.increments).isZero();
    }

    @Test
    void proMonthStartsAtKoreanMidnightOnTheFirst() {
        var target = new CloudVoiceService(repository, storage, engine(synthesizer), settings(), Clock.fixed(Instant.parse("2026-10-31T15:00:00Z"), ZoneId.of("UTC")), id -> true, NO_SESSION, null, telemetry);
        target.status(USER, null, null);
        assertThat(repository.queriedMonth).isEqualTo(java.time.YearMonth.of(2026, 11));
    }

    private CloudVoiceService endedFree() {
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        return new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> false, NO_SESSION, null, telemetry);
    }

    @Test
    void freeActorGetsTheFirstReadingOfAScriptOnly() {
        repository.consent = "granted";
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        repository.firstSessions.add(first);
        var firstStatus = endedFree().status(USER, null, first);
        assertThat(firstStatus.available()).isTrue();
        assertThat(firstStatus.reason()).isEqualTo("first_reading");
        assertThat(firstStatus.proOnly()).isFalse();
        assertThat(endedFree().synthesize(USER, "안녕하세요.", "F1", first)).isNotNull();

        var secondStatus = endedFree().status(USER, null, second);
        assertThat(secondStatus.available()).isFalse();
        assertThat(secondStatus.reason()).isNull();
        assertThat(secondStatus.proOnly()).isTrue();
        assertThatThrownBy(() -> endedFree().synthesize(USER, "처음 듣는 줄.", "F1", second))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
    }

    // ── SOMA-1056: 무료 재연습 회차는 이미 만든 목소리만으로 연다 ──

    private CloudVoiceService endedFreeWith(UpcomingVoiceLines upcoming) {
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        return new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                userId -> false, upcoming, Runnable::run, telemetry);
    }

    private void saved(String text, String preset) {
        String hash = CloudVoiceService.hash(VoiceEngine.voice(preset), text);
        repository.rows.put(hash, new CloudVoices.CacheEntry(hash, "reading-voice/" + hash + ".wav"));
    }

    @Test
    void replayOpensWhenEveryPartnerLineIsAlreadySaved() {
        repository.consent = "granted";
        repository.daily = 300;
        saved("하나", "M1");
        saved("둘", "F1");
        var service = endedFreeWith(session(line("하나", "M1"), line("둘", "F1")));
        UUID again = UUID.randomUUID();

        var status = service.status(USER, null, again);
        assertThat(status.available()).isTrue();
        assertThat(status.reason()).isEqualTo("replay");
        assertThat(status.proOnly()).isFalse();
        // 하루 한도를 다 썼어도 앱이 회차를 끝까지 읽을 수 있다고 판단하도록 쓴 양은 0으로 알린다.
        assertThat(status.dailyUsed()).isZero();
        assertThat(status.dailyLimit()).isGreaterThanOrEqualTo(2);

        assertThat(service.synthesize(USER, " 하나 ", "M1", again).cached()).isTrue();
        assertThat(calls).hasValue(0);
        assertThat(repository.increments).isZero();
    }

    @Test
    void replayStaysClosedWhenAnyLineIsMissing() {
        repository.consent = "granted";
        saved("하나", "M1");
        var service = endedFreeWith(session(line("하나", "M1"), line("둘", "F1")));
        var status = service.status(USER, null, UUID.randomUUID());
        assertThat(status.available()).isFalse();
        assertThat(status.proOnly()).isTrue();

        // 목소리를 바꾸면 저장본이 없다.
        var changed = endedFreeWith(session(line("하나", "M2")));
        assertThat(changed.status(USER, null, UUID.randomUUID()).available()).isFalse();
        // 없는 회차·상대 대사 없는 회차·조회 실패도 열지 않는다.
        assertThat(endedFreeWith(NO_SESSION).status(USER, null, UUID.randomUUID()).available()).isFalse();
        assertThat(endedFreeWith(session()).status(USER, null, UUID.randomUUID()).available()).isFalse();
        var broken = endedFreeWith(brokenSession());
        assertThat(broken.status(USER, null, UUID.randomUUID()).proOnly()).isTrue();
    }

    @Test
    void replayPlaybackFailureIsUnavailable() {
        repository.consent = "granted";
        saved("하나", "M1");
        CloudVoiceStorage down = new CloudVoiceStorage() {
            public boolean configured() { return true; }
            public void upload(String key, byte[] wav) {}
            public String playbackUrl(String key, int expiresInSeconds) { throw new IllegalStateException("s3 down"); }
        };
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        var service = new CloudVoiceService(repository, down, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                userId -> false, session(line("하나", "M1")), Runnable::run, telemetry);
        assertThatThrownBy(() -> service.synthesize(USER, "하나", "M1", UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(503);
                    assertThat(error.getMessage()).isEqualTo("cloud_voice_temporarily_unavailable");
                });
    }

    @Test
    void replaySessionNeverSynthesizesNewLines() {
        repository.consent = "granted";
        var service = endedFreeWith(session(line("둘", "F1")));
        assertThatThrownBy(() -> service.synthesize(USER, "둘", "F1", UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(503);
                    assertThat(error.getMessage()).isEqualTo("cloud_voice_unavailable");
                });
        assertThat(calls).hasValue(0);
        assertThat(repository.increments).isZero();
    }

    @Test
    void replayStillNeedsConsentAndIgnoresOldAppsWithoutSession() {
        saved("하나", "M1");
        var service = endedFreeWith(session(line("하나", "M1")));
        UUID again = UUID.randomUUID();
        assertThat(service.status(USER, null, again).consent()).isEqualTo("undecided");
        assertThatThrownBy(() -> service.synthesize(USER, "하나", "M1", again))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).isEqualTo("cloud_voice_consent_required"));
        repository.consent = "granted";
        assertThat(service.status(USER, null, null).available()).isFalse();
        assertThatThrownBy(() -> service.synthesize(USER, "하나", "M1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
    }

    @Test
    void scriptWithoutAnySessionYetCountsAsFirstReadingForStatus() {
        UUID script = UUID.randomUUID();
        repository.freshScripts.add(script);
        assertThat(endedFree().status(USER, script, null).reason()).isEqualTo("first_reading");
        assertThat(endedFree().status(USER, UUID.randomUUID(), null).available()).isFalse();
    }

    @Test
    void oldAppRequestsWithoutScriptInfoBehaveAsBefore() {
        repository.firstSessions.add(UUID.randomUUID());
        var status = endedFree().status(USER, null, null);
        assertThat(status.available()).isFalse();
        assertThat(status.reason()).isNull();
        assertDetail(endedFree(), 503, "cloud_voice_unavailable");
    }

    @Test
    void firstReadingStillNeedsConsentAndRespectsLimits() {
        UUID first = UUID.randomUUID();
        repository.firstSessions.add(first);
        assertThatThrownBy(() -> endedFree().synthesize(USER, "안녕하세요.", "F1", first))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getMessage()).isEqualTo("cloud_voice_consent_required"));
        repository.consent = "granted";
        repository.daily = 300;
        assertThatThrownBy(() -> endedFree().synthesize(USER, "안녕하세요.", "F1", first))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(429));
        repository.monthly = 75_000;
        assertThat(endedFree().status(USER, null, first).available()).isFalse();
        assertThat(endedFree().status(USER, null, first).proOnly()).isFalse();
    }

    @Test
    void reasonIsProOrFreePeriod() {
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        var pro = new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), userId -> true, NO_SESSION, null, telemetry);
        assertThat(pro.status(USER, null, null).reason()).isEqualTo("pro");
        assertThat(pro.status(USER, null, null).proOnly()).isFalse();
        assertThat(service(settings()).status(USER, null, null).reason()).isEqualTo("free_period");
    }

    // ── SOMA-949: 회차의 다음 상대 대사를 서버가 미리 만들고, 같은 줄은 한 번만 만든다 ──

    private CloudVoiceService withUpcoming(UpcomingVoiceLines upcoming, java.util.concurrent.Executor executor) {
        return new CloudVoiceService(repository, storage, engine(synthesizer), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, upcoming, executor, telemetry);
    }

    @Test
    void requestWithSessionPreparesNextThreeLinesInBackground() {
        repository.consent = "granted";
        UUID session = UUID.randomUUID();
        var service = withUpcoming(session(line("하나", "F1"), line("둘", "M1"), line("셋", "F1"), line("넷", "M1"), line("다섯", "F1")), Runnable::run);

        var first = service.synthesize(USER, "하나", "F1", session);

        assertThat(first.cached()).isFalse();
        assertThat(asked).containsExactly("하나", "둘", "셋", "넷");
        assertThat(repository.increments).isEqualTo(4);
        // 앱이 다음 줄을 요청하면 미리 만든 것을 바로 준다 — 다시 만들지도, 사용량을 다시 세지도 않는다.
        var second = service.synthesize(USER, "둘", "M1", session);
        assertThat(second.cached()).isTrue();
        assertThat(asked).as("그 뒤로 한 줄만 더 미리 만든다").containsExactly("하나", "둘", "셋", "넷", "다섯");
    }

    @Test
    void cachedLinesAreNotPreparedAgain() {
        repository.consent = "granted";
        UUID session = UUID.randomUUID();
        var service = withUpcoming(session(line("하나", "F1"), line("둘", "M1")), Runnable::run);
        service.synthesize(USER, "하나", "F1", session);
        service.synthesize(USER, "하나", "F1", session);
        assertThat(asked).containsExactly("하나", "둘");
    }

    @Test
    void requestsWithoutSessionDoNotLookAhead() {
        repository.consent = "granted";
        FakeSession lines = session(line("하나", "F1"), line("둘", "M1"));
        withUpcoming(lines, Runnable::run).synthesize(USER, "하나", "F1", null);
        assertThat(lines.loads).hasValue(0);
        assertThat(asked).containsExactly("하나");
    }

    @Test
    void startedSessionKeepsItsVoicePastTheDailyLimitButNewSessionsDoNot() {
        repository.consent = "granted";
        UUID started = UUID.randomUUID();
        var service = withUpcoming(session(line("하나", "F1"), line("둘", "M1"), line("셋", "F1"), line("넷", "M1"), line("(웃으며) 다섯", "M1")),
                Runnable::run);
        service.synthesize(USER, "하나", "F1", started);
        // 리딩 도중 하루 한도에 닿아도 이 회차는 끝까지 고품질 목소리다 — 미리 만들기도, 다음 요청도.
        repository.daily = 300;
        assertThat(asked).containsExactly("하나", "둘", "셋", "넷");
        // 새 회차·회차 없는 요청은 한도를 지킨다.
        assertThatThrownBy(() -> service.synthesize(USER, "다섯", "M1", UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(429));
        assertThatThrownBy(() -> service.synthesize(USER, "다섯", "M1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(429));
        assertThat(service.synthesize(USER, "다섯", "M1", started).cached()).isFalse();
        assertThat(asked).containsExactly("하나", "둘", "셋", "넷", "다섯");
        // 그 회차에 없는 글은 회차를 적어 보내도 한도를 지킨다.
        assertThatThrownBy(() -> service.synthesize(USER, "대본에 없는 말", "M1", started))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(429));
    }

    @Test
    void reading_cloudVoice_linesBeingMadeAtTheSameTimeCountTowardTheLimit() throws Exception {
        repository.consent = "granted";
        repository.daily = 299;
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        BiFunction<String, String, byte[]> slow = (text, voice) -> {
            entered.countDown();
            try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new byte[] {1, 2, 3, 4};
        };
        var service = new CloudVoiceService(repository, storage, engine(slow), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, NO_SESSION, null, telemetry);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var last = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> service.synthesize(USER, "둘", "F1", null))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error).hasMessage("cloud_voice_daily_limit"));
            release.countDown();
            assertThat(last.get().cached()).isFalse();
        }
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void reading_cloudVoice_aLineThatCostMoneyIsCountedEvenWhenItFails() {
        repository.consent = "granted";
        BiFunction<String, String, byte[]> secondPieceFails = (text, voice) -> {
            if (text.startsWith("나")) throw new IllegalStateException("stage down");
            return new byte[] {1, 2, 3, 4};
        };
        var service = new CloudVoiceService(repository, storage, engine(secondPieceFails, true), settings(),
                Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), VoicePlan.NONE, NO_SESSION, null, telemetry);
        assertThatThrownBy(() -> service.synthesize(USER, "가".repeat(199) + "." + "나".repeat(100), "F1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error).hasMessage("cloud_voice_temporarily_unavailable"));
        assertThat(repository.spent).isEqualTo(1);
        assertThat(repository.increments).as("저장본은 없다").isZero();
        assertThatThrownBy(() -> service.synthesize(USER, "나", "F1", null)).isInstanceOf(ApiException.class);
        assertThat(repository.spent).as("한 조각도 만들지 못했으면 세지 않는다").isEqualTo(1);
    }

    @Test
    void sessionStartedYesterdayChecksTheLimitAgainToday() {
        repository.consent = "granted";
        UUID session = UUID.randomUUID();
        java.util.concurrent.atomic.AtomicReference<Instant> now = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        Clock moving = new Clock() {
            public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        var service = new CloudVoiceService(repository, storage, engine(synthesizer), settings(), moving, VoicePlan.NONE, NO_SESSION, null, telemetry);
        service.synthesize(USER, "하나", "F1", session);
        now.set(NOW.plus(java.time.Duration.ofDays(1)));
        repository.daily = 300;
        assertThatThrownBy(() -> service.synthesize(USER, "둘", "F1", session))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(429));
    }

    @Test
    void lookaheadFollowsTheSameAccessAsTheRequest() {
        repository.consent = "granted";
        repository.monthly = 0;
        UUID first = UUID.randomUUID();
        repository.firstSessions.add(first);
        // 무료 기간이 끝났고 Pro 가 아니어도 첫 리딩 회차는 쓴다 — 미리 만들기도 같은 조건을 따른다.
        CloudVoiceSettings ended = new CloudVoiceSettings(OffsetDateTime.parse("2026-09-30T23:59:59+09:00"), 300, 75_000, 10_000);
        var service = new CloudVoiceService(repository, storage, engine(synthesizer), ended, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, session(line("하나", "F1"), line("둘", "M1")), Runnable::run, telemetry);
        service.synthesize(USER, "하나", "F1", first);
        assertThat(asked).containsExactly("하나", "둘");
    }

    @Test
    void lookaheadFailureDoesNotAffectTheRequest() {
        repository.consent = "granted";
        var service = withUpcoming(brokenSession(), Runnable::run);
        assertThat(service.synthesize(USER, "하나", "F1", UUID.randomUUID()).cached()).isFalse();
        assertThat(asked).containsExactly("하나");
    }

    @Test
    void sameLineRequestedTwiceAtOnceIsSynthesizedOnce() throws Exception {
        repository.consent = "granted";
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger made = new AtomicInteger();
        BiFunction<String, String, byte[]> slow = (text, voice) -> {
            made.incrementAndGet();
            entered.countDown();
            try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new byte[] {1, 2, 3, 4};
        };
        var service = new CloudVoiceService(repository, storage, engine(slow), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), VoicePlan.NONE, NO_SESSION, null, telemetry);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var b = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            Thread.sleep(100);
            release.countDown();
            assertThat(a.get().audioUrl()).isEqualTo(b.get().audioUrl());
            assertThat(a.get().cached()).isFalse();
            assertThat(b.get().cached()).isTrue();
        }
        assertThat(made).hasValue(1);
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void waitingRequestGetsUnavailableWhenTheSharedSynthesisFails() throws Exception {
        repository.consent = "granted";
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        BiFunction<String, String, byte[]> failing = (text, voice) -> {
            entered.countDown();
            try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new IllegalStateException("stage down");
        };
        var service = new CloudVoiceService(repository, storage, engine(failing), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), VoicePlan.NONE, NO_SESSION, null, telemetry);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var b = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            Thread.sleep(100);
            release.countDown();
            for (var f : List.of(a, b)) {
                assertThatThrownBy(f::get).hasCauseInstanceOf(ApiException.class)
                        .satisfies(e -> assertThat(((ApiException) e.getCause()).status()).isEqualTo(503))
                        .hasMessageContaining("cloud_voice_temporarily_unavailable");
            }
        }
        assertThat(repository.increments).isZero();
    }

    @Test
    void lookaheadIgnoresLinesItCannotSpeak() {
        repository.consent = "granted";
        var service = withUpcoming(session(line("하나", "F1"), line("(문을 닫는다)", "M1"),
                line("가".repeat(CloudVoiceService.MAX_CHARS + 1), "M1")), Runnable::run);
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(asked).containsExactly("하나");
    }

    @Test
    void failedLookaheadLineIsLeftForTheApp() {
        repository.consent = "granted";
        BiFunction<String, String, byte[]> picky = (text, voice) -> {
            if (text.equals("둘")) throw new IllegalStateException("stage down");
            asked.add(text);
            return new byte[] {1, 2, 3, 4};
        };
        var service = new CloudVoiceService(repository, storage, engine(picky), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, session(line("하나", "F1"), line("둘", "M1"), line("셋", "M1")), Runnable::run, telemetry);
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(asked).containsExactly("하나", "셋");
    }

    @Test
    void closedExecutorDoesNotBreakTheRequest() {
        repository.consent = "granted";
        var service = withUpcoming(session(line("하나", "F1"), line("둘", "M1")),
                command -> { throw new java.util.concurrent.RejectedExecutionException("shutting down"); });
        assertThat(service.synthesize(USER, "하나", "F1", UUID.randomUUID()).cached()).isFalse();
        assertThat(asked).containsExactly("하나");
    }

    @Test
    void defaultBackgroundRunsLookaheadOffTheRequestThread() throws Exception {
        repository.consent = "granted";
        java.util.concurrent.CountDownLatch prepared = new java.util.concurrent.CountDownLatch(1);
        BiFunction<String, String, byte[]> counting = (text, voice) -> {
            if (text.equals("둘")) prepared.countDown();
            return new byte[] {1, 2, 3, 4};
        };
        var service = new CloudVoiceService(repository, storage, engine(counting), settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, session(line("하나", "F1"), line("둘", "M1")), null, telemetry);
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(prepared.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    }

    /** 글과 목소리로 {@code make} 가 준 PCM 을 쓰는 단계 하나짜리 엔진. */
    private static VoiceEngine engine(BiFunction<String, String, byte[]> make) {
        return engine(make, false);
    }

    private static VoiceEngine engine(BiFunction<String, String, byte[]> make, boolean paid) {
        return new VoiceEngine(List.of(new VoiceStage(VoiceStage.BASE, paid ? "openrouter_paid" : "openrouter_free", "", paid, "", null, null) {
            @Override
            byte[] synthesize(String text, String voice, Duration timeout) { return make.apply(text, voice); }
        }), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")));
    }

    private CloudVoiceSettings settings() {
        return new CloudVoiceSettings(OffsetDateTime.parse("2026-11-30T23:59:59+09:00"), 300, 75_000, 10_000);
    }

    private CloudVoiceService service(CloudVoiceSettings settings) {
        return new CloudVoiceService(repository, storage, engine(synthesizer), settings, Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), VoicePlan.NONE, NO_SESSION, null, telemetry);
    }

    // ── SOMA-1000: 지금 읽는 줄보다 너무 앞선 줄은 읽는 사람이 다가올 때까지 만들지 않는다 ──

    /**
     * 요청할 줄이 지금 줄에서 상대 대사 몇 줄 앞인지가 볼 때마다 {@code aheads} 차례로 바뀌는 회차. 마지막 값은 계속 간다.
     * {@code null} 은 지금 줄이 없는(끝난) 회차다.
     */
    private static FakeSession aheadSequence(String requested, List<SessionLines.Line> next, Integer... aheads) {
        List<SessionLines.Line> lines = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) lines.add(line("지나온 줄 " + i, "M1"));
        lines.add(line(requested, "F1"));
        lines.addAll(next);
        return new FakeSession(lines, 40, aheads);
    }

    private static FakeSession session(SessionLines.Line... partners) {
        return new FakeSession(List.of(partners), 0, 0);
    }

    private static SessionLines.Line line(String text, String preset) {
        return new SessionLines.Line(text, preset);
    }

    private static final UpcomingVoiceLines NO_SESSION = mock(UpcomingVoiceLines.class);

    private static UpcomingVoiceLines brokenSession() {
        var broken = mock(UpcomingVoiceLines.class);
        when(broken.load(any(), any())).thenThrow(new IllegalStateException("db down"));
        when(broken.currentLine(any(), any())).thenThrow(new IllegalStateException("db down"));
        return broken;
    }

    /** 상대 대사로만 이뤄진 회차. 대사 줄과 지금 줄을 몇 번 읽었는지 센다. */
    private static final class FakeSession extends UpcomingVoiceLines {
        final AtomicInteger loads = new AtomicInteger();
        final AtomicInteger currentReads = new AtomicInteger();
        final List<UUID> lineIds;
        private final List<SessionLines.Line> lines;
        private final int requested;
        private final Integer[] aheads;

        FakeSession(List<SessionLines.Line> lines, int requested, Integer... aheads) {
            super(mock(ReadingSessionJpaRepository.class), mock(ScriptCharacterJpaRepository.class), mock(ScriptLineJpaRepository.class));
            this.lines = lines;
            this.requested = requested;
            this.aheads = aheads;
            this.lineIds = lines.stream().map(line -> UUID.randomUUID()).toList();
        }

        private UUID current() {
            Integer ahead = aheads[Math.min(loads.get() + currentReads.get() - 1, aheads.length - 1)];
            return ahead == null || lineIds.isEmpty() ? null : lineIds.get(requested - ahead);
        }

        @Override
        public SessionLines load(UUID userId, UUID sessionId) {
            loads.incrementAndGet();
            Map<String, UUID> roleOf = new java.util.LinkedHashMap<>();
            for (SessionLines.Line line : lines) roleOf.computeIfAbsent(line.preset(), preset -> UUID.randomUUID());
            List<SessionLines.Dialogue> dialogues = new java.util.ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                dialogues.add(new SessionLines.Dialogue(lineIds.get(i), roleOf.get(lines.get(i).preset()), lines.get(i).text(), null));
            }
            return SessionLines.of(roleOf.entrySet().stream()
                    .map(role -> new SessionLines.Role(role.getValue(), role.getKey(), null, List.of())).toList(),
                    dialogues, List.of(), current());
        }

        @Override
        public UUID currentLine(UUID userId, UUID sessionId) {
            currentReads.incrementAndGet();
            return current();
        }
    }

    @Test
    void lineWithinTenOfTheReaderIsMadeAtOnce() {
        repository.consent = "granted";
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withUpcoming(aheadSequence("하나", List.of(), CloudVoiceService.MAX_AHEAD_LINES), Runnable::run).pausingWith(slept::add);
        var result = service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(result.cached()).isFalse();
        assertThat(slept).isEmpty();
        assertThat(asked).containsExactly("하나");
    }

    @Test
    void lineFarAheadWaitsUntilTheReaderComesCloser() {
        repository.consent = "granted";
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withUpcoming(aheadSequence("하나", List.of(), 14, 12, 10), Runnable::run).pausingWith(slept::add);
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(slept).containsExactly(1_000L, 1_000L);
        assertThat(asked).containsExactly("하나");
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void lineThatStaysFarAheadIsRejectedWithoutMakingIt() {
        repository.consent = "granted";
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withUpcoming(aheadSequence("하나", List.of(), 30), Runnable::run).pausingWith(slept::add);
        assertThatThrownBy(() -> service.synthesize(USER, "하나", "F1", UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(409);
                    assertThat(error.getMessage()).isEqualTo("cloud_voice_too_far_ahead");
                });
        assertThat(slept).hasSize((int) (CloudVoiceService.HOLD_MILLIS / CloudVoiceService.HOLD_POLL_MILLIS));
        assertThat(asked).isEmpty();
        assertThat(repository.increments).isZero();
    }

    @Test
    void savedLineIsGivenRightAwayEvenFarAhead() {
        repository.consent = "granted";
        var maker = withUpcoming(NO_SESSION, Runnable::run);
        maker.synthesize(USER, "하나", "F1", null);
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withUpcoming(aheadSequence("하나", List.of(), 30), Runnable::run).pausingWith(slept::add);
        var result = service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(result.cached()).isTrue();
        assertThat(slept).isEmpty();
    }

    @Test
    void unknownPositionOrNoSessionIsNotHeld() {
        repository.consent = "granted";
        List<Long> slept = new CopyOnWriteArrayList<>();
        var unknown = withUpcoming(aheadSequence("하나", List.of(), (Integer) null), Runnable::run).pausingWith(slept::add);
        unknown.synthesize(USER, "하나", "F1", UUID.randomUUID());
        var failing = withUpcoming(brokenSession(), Runnable::run).pausingWith(slept::add);
        failing.synthesize(USER, "둘", "F1", UUID.randomUUID());
        var noSession = withUpcoming(aheadSequence("셋", List.of(), 30), Runnable::run).pausingWith(slept::add);
        noSession.synthesize(USER, "셋", "F1", null);
        assertThat(slept).isEmpty();
        assertThat(asked).containsExactly("하나", "둘", "셋");
    }

    @Test
    void reading_cloudVoice_oneRequestReadsTheSessionLinesOnceAndThenOnlyTheCurrentLine() {
        repository.consent = "granted";
        List<SessionLines.Line> next = List.of(line("둘", "M1"));
        FakeSession fresh = aheadSequence("하나", next, 0);
        withUpcoming(fresh, Runnable::run).synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(fresh.loads).as("새 줄").hasValue(1);
        assertThat(fresh.currentReads).as("미리 만들 때 지금 줄만 다시 본다").hasValue(1);

        FakeSession saved = aheadSequence("하나", next, 0);
        withUpcoming(saved, Runnable::run).synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(saved.loads).as("저장본이 있는 줄").hasValue(1);
        assertThat(saved.currentReads).hasValue(0);

        FakeSession held = aheadSequence("셋", List.of(), 14, 13, 12, 11, 10);
        withUpcoming(held, Runnable::run).pausingWith(millis -> {}).synthesize(USER, "셋", "F1", UUID.randomUUID());
        assertThat(held.loads).as("붙드는 동안 대사 줄을 다시 읽지 않는다").hasValue(1);
        assertThat(held.currentReads).hasValue(4);
    }

    // ── 줄 id 로 요청 ──

    @Test
    void reading_cloudVoice_aLineIdIsReadWithTheTextAndVoiceOfTheServersScript() {
        repository.consent = "granted";
        UUID session = UUID.randomUUID();
        FakeSession lines = session(line("(웃으며) \"하나\"", "F1"), line("둘", "M1"));
        var service = withUpcoming(lines, Runnable::run);

        assertThat(service.synthesizeLine(USER, session, lines.lineIds.getFirst(), 0).cached()).isFalse();
        assertThat(asked).as("앱과 같은 글로 만들고 다음 줄도 미리 만든다").containsExactly("하나", "둘");
        // 글로 요청하는 옛 앱도 같은 저장본을 받는다.
        assertThat(service.synthesize(USER, "하나", "F1", session).cached()).isTrue();
        assertThat(lines.loads).hasValue(2);
    }

    @Test
    void reading_cloudVoice_aRepeatedLineIsPlacedByItsIdNotByItsText() {
        repository.consent = "granted";
        FakeSession lines = new FakeSession(List.of(line("네", "F1"), line("하나", "M1"), line("네", "F1"), line("둘", "M1")), 0, 0);
        UUID session = UUID.randomUUID();
        // 지금 줄은 첫 줄이다. 글만 보면 첫 「네」로 읽어 「하나」부터 미리 만든다.
        withUpcoming(lines, Runnable::run).synthesizeLine(USER, session, lines.lineIds.get(2), 0);
        assertThat(asked).containsExactly("네", "둘");
    }

    @Test
    void reading_cloudVoice_aLineOrPartOutsideTheSessionIsInvalid() {
        repository.consent = "granted";
        FakeSession lines = session(line("하나", "F1"), line("(문을 닫는다)", "F1"));
        var service = withUpcoming(lines, Runnable::run);
        UUID session = UUID.randomUUID();
        UUID known = lines.lineIds.getFirst();
        List<org.assertj.core.api.ThrowableAssert.ThrowingCallable> requests = List.of(
                () -> service.synthesizeLine(USER, session, UUID.randomUUID(), 0),
                () -> service.synthesizeLine(USER, session, known, 1),
                () -> service.synthesizeLine(USER, session, known, -1),
                () -> service.synthesizeLine(USER, session, lines.lineIds.get(1), 0),
                () -> withUpcoming(NO_SESSION, Runnable::run).synthesizeLine(USER, session, known, 0));
        for (var request : requests) {
            assertThatThrownBy(request).isInstanceOfSatisfying(ApiException.class, error -> {
                assertThat(error.status()).isEqualTo(400);
                assertThat(error.getMessage()).isEqualTo("invalid_voice_request");
            });
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void lookaheadStopsAtTheTenLineWindow() {
        repository.consent = "granted";
        List<SessionLines.Line> next = List.of(line("둘", "M1"),
                line("셋", "M1"), line("넷", "M1"));
        // 요청한 줄이 9줄 앞이면 다음 줄(10줄 앞)까지만 미리 만든다.
        var service = withUpcoming(aheadSequence("하나", next, 9), Runnable::run).pausingWith(millis -> {});
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(asked).containsExactly("하나", "둘");
    }

    // ── SOMA-1266: 엔진이 만든 단계를 적고, 거절한 문장은 400, 미리 만들 줄은 무료 단계가 열릴 때까지 붙든다 ──

    /** 엔진의 바깥에서 보이는 것(받은 글·목적·마감)을 남기고 정해 준 대로 답하는 가짜. */
    private static final class ScriptedEngine extends VoiceEngine {
        record Call(String text, Purpose purpose, Instant deadline) {}

        final List<Call> calls = new CopyOnWriteArrayList<>();
        volatile BiFunction<String, Purpose, Voiced> answer =
                (text, purpose) -> new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_free", "fish-audio/s3-pro:free", false);

        ScriptedEngine() { super(List.of(), Clock.systemUTC()); }

        @Override
        boolean configured() { return true; }

        @Override
        Voiced synthesize(String text, String voice, Purpose purpose, Instant deadline) {
            calls.add(new Call(text, purpose, deadline));
            return answer.apply(text, purpose);
        }

        List<Purpose> purposes() { return calls.stream().map(Call::purpose).toList(); }
    }

    private CloudVoiceService withEngine(VoiceEngine engine, UpcomingVoiceLines upcoming, java.util.concurrent.Executor executor) {
        return new CloudVoiceService(repository, storage, engine, settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")),
                VoicePlan.NONE, upcoming, executor, telemetry);
    }

    private String savedStage(String text, String preset) {
        return repository.stages.get(CloudVoiceService.hash(VoiceEngine.voice(preset), text));
    }

    @Test
    void reading_cloudVoice_theSavedLineRemembersTheStageThatMadeIt() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        withEngine(s3, NO_SESSION, Runnable::run).synthesize(USER, "하나", "F1", null);
        assertThat(savedStage("하나", "F1")).isEqualTo("openrouter_paid");

        // Pro 는 월 한도 안의 기록으로 같은 칸을 적는다.
        s3.answer = (text, purpose) -> new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_free", "fish-audio/s3-pro:free", false);
        new CloudVoiceService(repository, storage, s3, settings(), Clock.fixed(NOW, ZoneId.of("Asia/Seoul")), id -> true,
                NO_SESSION, null, telemetry).synthesize(USER, "둘", "F1", null);
        assertThat(savedStage("둘", "F1")).isEqualTo("openrouter_free");
    }

    @Test
    void reading_cloudVoice_eachMadeLineIsMeteredByCharactersAndFreeStagesCostNothing() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        CloudVoiceService service = withEngine(s3, NO_SESSION, Runnable::run);
        service.synthesize(USER, "안녕 hi", "F1", null);
        s3.answer = (text, purpose) -> new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_free", "fish-audio/s3-pro:free", false);
        service.synthesize(USER, "둘", "F1", null);
        // 저장본을 준 줄은 엔진을 부르지 않았으니 남기지 않는다.
        service.synthesize(USER, "둘", "F1", null);

        assertThat(telemetry.calls()).hasSize(2).allSatisfy(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.VOICE);
            assertThat(call.userId()).isEqualTo(USER);
            assertThat(call.input()).isEmpty();
            assertThat(call.output()).isEmpty();
        });
        var paid = telemetry.calls().get(0);
        assertThat(paid.tokens()).isEqualTo(LlmTokens.ofText("안녕 hi"));
        assertThat(paid.tokens().inputCharacters()).isEqualTo(5);
        assertThat(paid.cost()).isNull();
        assertThat(paid.metadata()).containsEntry("stage", "openrouter_paid");
        assertThat(paid.model()).isEqualTo("fish-audio/s3-pro");
        var free = telemetry.calls().get(1);
        assertThat(free.cost()).isZero();
        assertThat(free.metadata()).containsEntry("stage", "openrouter_free");
        assertThat(free.model()).isEqualTo("fish-audio/s3-pro:free");
        assertThat(savedStage("둘", "F1")).as("저장본 열쇠의 모델은 단계와 상관없이 같다").isEqualTo("openrouter_free");
    }

    @Test
    void reading_cloudVoice_aFailedLineIsMeteredWithItsKindButALineNotMadeYetIsNot() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> { throw new SpeechCall.Failure(503, null); };
        // 이 줄만 못 만든 것이라 「이 회차는 못 쓴다」(cloud_voice_unavailable)와 코드가 다르다.
        assertThatThrownBy(() -> withEngine(s3, NO_SESSION, Runnable::run).synthesize(USER, "하나", "F1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(503);
                    assertThat(error.getMessage()).isEqualTo("cloud_voice_temporarily_unavailable");
                });
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.step()).isEqualTo(LlmStep.VOICE);
            assertThat(call.errorMessage()).isEqualTo("Failure");
        });
    }

    @Test
    void reading_cloudVoice_aLineNoStageCanMakeIsRecordedAsAnError() {
        repository.consent = "granted";
        VoiceEngine down = engine((text, voice) -> { throw new SpeechCall.Failure(503, null); }, true);
        assertThatThrownBy(() -> withEngine(down, NO_SESSION, Runnable::run).synthesize(USER, "하나", "F1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(telemetry.calls()).singleElement().satisfies(call -> {
            assertThat(call.errorMessage()).isEqualTo("Exhausted");
            assertThat(call.model()).isEqualTo("fish-audio/s3-pro");
            assertThat(call.cost()).isNull();
        });
    }

    @Test
    void reading_cloudVoice_aLineTheEngineRejectsIs400AndUncounted() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> { throw new VoiceEngine.Rejected(new SpeechCall.Failure(400, null)); };
        assertThatThrownBy(() -> withEngine(s3, NO_SESSION, Runnable::run).synthesize(USER, "하나", "F1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(400);
                    assertThat(error.getMessage()).isEqualTo("invalid_voice_request");
                });
        assertThat(repository.increments).isZero();
        assertThat(storage.lastKey).isNull();
    }

    @Test
    void reading_cloudVoice_eachRequestGetsTwentyFiveSecondsFromWhenItArrived() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        withEngine(s3, NO_SESSION, Runnable::run).synthesize(USER, "하나", "F1", null);
        assertThat(s3.calls).singleElement().extracting(ScriptedEngine.Call::deadline).isEqualTo(NOW.plusSeconds(25));
    }

    @Test
    void reading_cloudVoice_linesZeroOrOneAheadOrWithUnknownPositionAreHeardNow() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        withEngine(s3, aheadSequence("영", List.of(), 0), Runnable::run).synthesize(USER, "영", "F1", UUID.randomUUID());
        withEngine(s3, aheadSequence("하나", List.of(), 1), Runnable::run).synthesize(USER, "하나", "F1", UUID.randomUUID());
        withEngine(s3, aheadSequence("모름", List.of(), (Integer) null), Runnable::run).synthesize(USER, "모름", "F1", UUID.randomUUID());
        withEngine(s3, aheadSequence("둘", List.of(), 2), Runnable::run).synthesize(USER, "둘", "F1", null);
        assertThat(s3.purposes()).containsExactly(VoiceEngine.Purpose.NOW, VoiceEngine.Purpose.NOW, VoiceEngine.Purpose.NOW,
                VoiceEngine.Purpose.NOW);

        withEngine(s3, aheadSequence("셋", List.of(), 2), Runnable::run).synthesize(USER, "셋", "F1", UUID.randomUUID());
        // 미리 만들 줄의 시도는 12초 안에 끝난다 — 같은 줄을 기다리던 지금 들을 줄이 유료 단계를 부를 시간이 남는다.
        assertThat(s3.calls.getLast()).isEqualTo(new ScriptedEngine.Call("셋", VoiceEngine.Purpose.AHEAD, NOW.plusSeconds(12)));
    }

    @Test
    void reading_cloudVoice_anAheadLineWithNoOpenFreeStageWaitsAndIsMadeWhenOneOpens() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        AtomicInteger tries = new AtomicInteger();
        s3.answer = (text, purpose) -> {
            if (tries.incrementAndGet() <= 2) throw new VoiceEngine.NotYet(null);
            return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_free", "fish-audio/s3-pro:free", false);
        };
        List<Long> slept = new CopyOnWriteArrayList<>();
        var result = withEngine(s3, aheadSequence("하나", List.of(), 4), Runnable::run).pausingWith(slept::add)
                .synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(result.cached()).isFalse();
        assertThat(slept).containsExactly(1_000L, 1_000L);
        assertThat(s3.purposes()).containsOnly(VoiceEngine.Purpose.AHEAD).hasSize(3);
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void reading_cloudVoice_anAheadLineIsMadeWithPaidStagesOnceTheReaderComesClose() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> {
            if (purpose == VoiceEngine.Purpose.AHEAD) throw new VoiceEngine.NotYet(null);
            return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        };
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withEngine(s3, aheadSequence("하나", List.of(), 3, 2, 1), Runnable::run).pausingWith(slept::add);
        assertThat(service.synthesize(USER, "하나", "F1", UUID.randomUUID()).cached()).isFalse();
        assertThat(s3.purposes()).containsExactly(VoiceEngine.Purpose.AHEAD, VoiceEngine.Purpose.AHEAD, VoiceEngine.Purpose.NOW);
        assertThat(slept).containsExactly(1_000L, 1_000L);
        assertThat(savedStage("하나", "F1")).isEqualTo("openrouter_paid");
    }

    /** 쉬는 만큼 흐르는 시계. 붙든 시간이 요청 마감에 닿는 길을 본다. */
    private static final class MovingClock extends Clock {
        final java.util.concurrent.atomic.AtomicReference<Instant> now = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now.get(); }
        void pass(long millis) { now.set(now.get().plusMillis(millis)); }
    }

    private CloudVoiceService withEngine(VoiceEngine engine, UpcomingVoiceLines upcoming, MovingClock clock) {
        return new CloudVoiceService(repository, storage, engine, settings(), clock, VoicePlan.NONE, upcoming, Runnable::run, telemetry)
                .pausingWith(clock::pass);
    }

    /** 미리 만들 줄은 무료 단계만 시도하다 실패하고, 지금 들을 줄(유료까지)은 openrouter_paid 로 만든다. */
    private static ScriptedEngine freeClosed() {
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> {
            if (purpose == VoiceEngine.Purpose.AHEAD) throw new VoiceEngine.NotYet(null);
            return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        };
        return s3;
    }

    @Test
    void reading_cloudVoice_anAheadLineThatGetsNoFreeStageIsMadeWithPaidStagesThirteenSecondsBeforeTheDeadline() {
        repository.consent = "granted";
        ScriptedEngine s3 = freeClosed();
        MovingClock clock = new MovingClock();
        var result = withEngine(s3, aheadSequence("하나", List.of(), 5), clock).synthesize(USER, "하나", "F1", UUID.randomUUID());
        // 409 로 끝내면 앱이 그 줄을 기기 목소리로 만들어 두고 다시 묻지 않는다 — 한 배역의 목소리가 그 줄만 바뀐다.
        assertThat(result.cached()).isFalse();
        assertThat(s3.purposes()).containsOnly(VoiceEngine.Purpose.AHEAD, VoiceEngine.Purpose.NOW).endsWith(VoiceEngine.Purpose.NOW);
        assertThat(s3.calls.getLast().deadline()).isEqualTo(NOW.plusSeconds(25));
        assertThat(clock.instant()).isEqualTo(NOW.plusSeconds(25).minus(CloudVoiceService.PAID_RESERVE));
        assertThat(savedStage("하나", "F1")).isEqualTo("openrouter_paid");
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void reading_cloudVoice_aLineThatStaysMoreThanTenAheadIsStill409AfterTwentySeconds() {
        repository.consent = "granted";
        ScriptedEngine s3 = freeClosed();
        MovingClock clock = new MovingClock();
        assertThatThrownBy(() -> withEngine(s3, aheadSequence("하나", List.of(), 11), clock).synthesize(USER, "하나", "F1", UUID.randomUUID()))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(409);
                    assertThat(error.getMessage()).isEqualTo("cloud_voice_too_far_ahead");
                });
        assertThat(s3.calls).isEmpty();
        assertThat(repository.increments).isZero();
    }

    @Test
    void reading_cloudVoice_waitingFarAheadCountsTowardTheTimeLeftBeforeThePaidStage() {
        repository.consent = "granted";
        ScriptedEngine s3 = freeClosed();
        MovingClock clock = new MovingClock();
        // 5초 동안 10줄 넘게 앞서 있다가 다가오면 무료 단계를 기다리고, 마감 13초 전에 유료로 만든다.
        Integer[] aheads = new Integer[30];
        java.util.Arrays.fill(aheads, 0, 5, 12);
        java.util.Arrays.fill(aheads, 5, 30, 4);
        withEngine(s3, aheadSequence("하나", List.of(), aheads), clock).synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(s3.purposes()).hasSize(8).endsWith(VoiceEngine.Purpose.NOW);
        assertThat(clock.instant()).isEqualTo(NOW.plusSeconds(12));
    }

    @Test
    void reading_cloudVoice_aSlowFreeAttemptStillLeavesTheRequestTimeForThePaidStage() {
        repository.consent = "granted";
        MovingClock clock = new MovingClock();
        ScriptedEngine s3 = new ScriptedEngine();
        // 무료 단계가 시간 제한(11초)까지 끌다 실패한다. 엔진은 받은 마감까지 2초가 안 남으면 단계를 부르지 않는다.
        s3.answer = (text, purpose) -> {
            if (purpose == VoiceEngine.Purpose.NOW) return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
            if (java.time.Duration.between(clock.instant(), s3.calls.getLast().deadline()).toMillis() >= 2_000) clock.pass(11_000);
            throw new VoiceEngine.NotYet(null);
        };
        withEngine(s3, aheadSequence("하나", List.of(), 4), clock).synthesize(USER, "하나", "F1", UUID.randomUUID());
        // 무료 단계가 못 만든 미리 만들기(NotYet)는 남기지 않는다 — 지금 들을 줄 하나만 남는다(SOMA-1331).
        assertThat(telemetry.calls()).singleElement().satisfies(call -> assertThat(call.failed()).isFalse());
        assertThat(s3.calls).extracting(ScriptedEngine.Call::purpose, ScriptedEngine.Call::deadline).containsExactly(
                org.assertj.core.groups.Tuple.tuple(VoiceEngine.Purpose.AHEAD, NOW.plusSeconds(12)),
                org.assertj.core.groups.Tuple.tuple(VoiceEngine.Purpose.NOW, NOW.plusSeconds(25)));
        assertThat(java.time.Duration.between(clock.instant(), NOW.plusSeconds(25))).isEqualTo(CloudVoiceService.PAID_RESERVE);
    }

    @Test
    void reading_cloudVoice_theServersLookaheadUsesFreeStagesOnlyAndDoesNotWait() {
        repository.consent = "granted";
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> {
            if (purpose == VoiceEngine.Purpose.AHEAD) throw new VoiceEngine.NotYet(null);
            return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        };
        List<Long> slept = new CopyOnWriteArrayList<>();
        var service = withEngine(s3, session(line("하나", "F1"), line("둘", "M1"), line("셋", "M1")),
                Runnable::run).pausingWith(slept::add);
        service.synthesize(USER, "하나", "F1", UUID.randomUUID());
        assertThat(s3.calls).extracting(ScriptedEngine.Call::text, ScriptedEngine.Call::purpose).containsExactly(
                org.assertj.core.groups.Tuple.tuple("하나", VoiceEngine.Purpose.NOW),
                org.assertj.core.groups.Tuple.tuple("둘", VoiceEngine.Purpose.AHEAD),
                org.assertj.core.groups.Tuple.tuple("셋", VoiceEngine.Purpose.AHEAD));
        assertThat(slept).isEmpty();
        assertThat(repository.increments).isEqualTo(1);
    }

    @Test
    void reading_cloudVoice_whenTheLookaheadForThisLineCannotUseAFreeStageTheWaitingRequestMakesItItself() throws Exception {
        repository.consent = "granted";
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> {
            if (purpose == VoiceEngine.Purpose.AHEAD) {
                entered.countDown();
                try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                throw new VoiceEngine.NotYet(null);
            }
            return new Voiced(new byte[] {'R', 'I', 'F', 'F'}, "openrouter_paid", "fish-audio/s3-pro", true);
        };
        UUID session = UUID.randomUUID();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var service = withEngine(s3, session(line("하나", "F1"), line("둘", "M1")), pool).pausingWith(millis -> {});
            service.synthesize(USER, "하나", "F1", session);
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var waiting = pool.submit(() -> service.synthesize(USER, "둘", "M1", session));
            Thread.sleep(100);
            release.countDown();
            var result = waiting.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(result.cached()).isFalse();
        }
        assertThat(s3.calls).filteredOn(call -> call.text().equals("둘")).extracting(ScriptedEngine.Call::purpose)
                .containsExactly(VoiceEngine.Purpose.AHEAD, VoiceEngine.Purpose.NOW);
        assertThat(savedStage("둘", "M1")).isEqualTo("openrouter_paid");
        assertThat(repository.increments).isEqualTo(2);
    }

    @Test
    void reading_cloudVoice_aRequestWaitingOnARejectedLineIs400() throws Exception {
        repository.consent = "granted";
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ScriptedEngine s3 = new ScriptedEngine();
        s3.answer = (text, purpose) -> {
            entered.countDown();
            try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new VoiceEngine.Rejected(new SpeechCall.Failure(400, null));
        };
        var service = withEngine(s3, NO_SESSION, (java.util.concurrent.Executor) null);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var b = pool.submit(() -> service.synthesize(USER, "하나", "F1", null));
            Thread.sleep(100);
            release.countDown();
            for (var f : List.of(a, b)) {
                assertThatThrownBy(f::get).hasCauseInstanceOf(ApiException.class)
                        .satisfies(e -> assertThat(((ApiException) e.getCause()).status()).isEqualTo(400));
            }
        }
        assertThat(s3.calls).hasSize(1);
        assertThat(repository.increments).isZero();
    }

    private void assertDetail(CloudVoiceService target, int status, String detail) {
        assertThatThrownBy(() -> target.synthesize(USER, "hello", "F1", null))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(status);
                    assertThat(error.getMessage()).isEqualTo(detail);
                });
    }

    private static final class FakeRepository extends CloudVoices {
        FakeRepository() {
            super(mock(ReadingVoiceUsageJpaRepository.class), mock(ReadingVoiceCacheJpaRepository.class),
                    mock(ReadingSessionJpaRepository.class), mock(PlatformTransactionManager.class), mock(ReadingConsents.class));
        }

        @Override
        boolean allCached(Collection<String> hashes) {
            return !hashes.isEmpty() && hashes.stream().allMatch(hash -> findCache(hash) != null);
        }

        String consent = "undecided";
        int daily;
        int monthly;
        int accountMonthly;
        boolean loseMonthlyRace;
        java.time.YearMonth queriedMonth;
        boolean cached;
        int increments;
        int spent;
        final Map<String, CacheEntry> rows = new java.util.concurrent.ConcurrentHashMap<>();
        /** 캐시 열쇠 → 저장한 단계. */
        final Map<String, String> stages = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.Set<UUID> firstSessions = new java.util.HashSet<>();
        final java.util.Set<UUID> freshScripts = new java.util.HashSet<>();
        public boolean firstReadingSession(UUID userId, UUID sessionId) { return firstSessions.contains(sessionId); }
        public boolean firstReadingScript(UUID userId, UUID scriptId, LocalDate today) { return freshScripts.contains(scriptId); }
        public String consent(UUID userId) { return consent; }
        public int dailyUsage(UUID userId, LocalDate day) { return daily; }
        public int monthlyUsage(java.time.YearMonth month) { return monthly; }
        public int monthlyUsage(UUID userId, java.time.YearMonth month) { queriedMonth = month; return accountMonthly; }
        public boolean recordSuccessWithinMonthlyCap(UUID userId, LocalDate day, CacheEntry entry, String model, String voice, String stage, int byteSize, Instant now, int cap) {
            if (loseMonthlyRace || accountMonthly >= cap) return false;
            recordSuccess(userId, day, entry, model, voice, stage, byteSize, now); accountMonthly++; return true;
        }
        public void recordSpent(UUID userId, LocalDate day) { spent++; }
        public CacheEntry findCache(String hash) { return cached ? new CacheEntry(hash, "reading-voice/" + hash + ".wav") : rows.get(hash); }
        public synchronized void recordSuccess(UUID userId, LocalDate day, CacheEntry entry, String model, String voice, String stage, int byteSize, Instant now) { rows.put(entry.hash(), entry); stages.put(entry.hash(), stage); increments++; }
    }

    private static final class FakeStorage implements CloudVoiceStorage {
        String lastKey;
        byte[] lastBytes;
        public boolean configured() { return true; }
        public void upload(String key, byte[] wav) { lastKey = key; lastBytes = wav; }
        public String playbackUrl(String key, int expiresInSeconds) { return "https://example.test/" + key; }
    }
}
