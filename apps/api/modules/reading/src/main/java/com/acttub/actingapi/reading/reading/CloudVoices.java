package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.consent.ReadingConsents;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 목소리 합성 전 사용량을 확인하고, 합성과 업로드가 끝난 뒤 저장 기록과 차감을 같은 문장으로 처리한다. */
@Service
class CloudVoices {
    record CacheEntry(String hash, String objectKey) {
    }

    private final ReadingVoiceUsageJpaRepository usage;
    private final ReadingVoiceCacheJpaRepository cache;
    private final ReadingSessionJpaRepository sessions;
    private final TransactionTemplate transaction;
    private final ReadingConsents consents;

    CloudVoices(ReadingVoiceUsageJpaRepository usage,
            ReadingVoiceCacheJpaRepository cache, ReadingSessionJpaRepository sessions, PlatformTransactionManager manager,
            ReadingConsents consents) {
        this.consents = consents;
        this.usage = usage;
        this.cache = cache;
        this.sessions = sessions;
        this.transaction = new TransactionTemplate(manager);
    }

    String consent(UUID userId) {
        return consents.cloudVoice(userId);
    }

    int dailyUsage(UUID userId, LocalDate day) {
        return (int) usage.linesOn(userId, day);
    }

    int monthlyUsage(YearMonth month) {
        return (int) usage.linesBetween(month.atDay(1), month.plusMonths(1).atDay(1));
    }

    int monthlyUsage(UUID userId, YearMonth month) {
        return (int) usage.linesBetween(userId, month.atDay(1), month.plusMonths(1).atDay(1));
    }

    boolean firstReadingSession(UUID userId, UUID sessionId) {
        return sessions.firstStartedAt(userId, sessionId)
                .map(startedAt -> !usage.spokenBefore(userId, LocalDate.ofInstant(startedAt, SEOUL))).orElse(false);
    }

    boolean firstReadingScript(UUID userId, UUID scriptId, LocalDate today) {
        return sessions.noneYetFor(userId, scriptId) && !usage.spokenBefore(userId, today);
    }

    CacheEntry findCache(String hash) {
        return cache.find(hash).isPresent() ? new CacheEntry(hash, "reading-voice/" + hash + ".wav") : null;
    }

    boolean allCached(Collection<String> hashes) {
        var distinct = Set.copyOf(hashes);
        if (distinct.isEmpty()) return false;
        return cache.countIn(distinct) == distinct.size();
    }

    boolean recordSuccessWithinMonthlyCap(UUID userId, LocalDate day, CacheEntry entry, String model,
            String voice, String stage, int byteSize, Instant now, int cap) {
        return transaction.execute(status -> {
            // 외부 합성·업로드는 이 트랜잭션 전에 끝났다. 같은 계정의 최종 차감만 직렬화한다.
            cache.lockUntilCommit("reading_voice_monthly:" + userId);
            if (findCache(entry.hash()) != null) return true;
            if (monthlyUsage(userId, YearMonth.from(day)) >= cap) return false;
            recordSuccess(userId, day, entry, model, voice, stage, byteSize, now);
            return true;
        });
    }

    void recordSpent(UUID userId, LocalDate day) {
        transaction.executeWithoutResult(status -> usage.addLine(userId, day));
    }

    void recordSuccess(UUID userId, LocalDate day, CacheEntry entry, String model, String voice, String stage, int byteSize,
            Instant now) {
        transaction.executeWithoutResult(status ->
                cache.recordSuccess(entry.hash(), model, voice, stage, byteSize, now, userId, day));
    }
}
