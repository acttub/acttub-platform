package com.acttub.actingapi.reading.reading;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.reading.reading.PronunciationRules.Report;
import com.acttub.actingapi.reading.reading.PronunciationRules.ScoredLine;
import com.acttub.actingapi.reading.reading.ReadingPronunciationReportJpaRepository.ReportOwner;
import com.acttub.actingapi.reading.reading.ReadingRecordingJpaRepository.LineSource;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보고서 접수와 채점 작업을 관리한다. 채점은 각 트랜잭션 밖에서 한다.
 *
 * <p>집기는 잠가 읽기({@code for update … skip locked})와 임대 적기 두 문장이다. 잠근 행은 이 트랜잭션이 끝날 때까지 다른 워커가
 * 건너뛰므로 읽은 시도 수에 1 을 더한 값이 방금 적은 값이다(apps/api/CONTRACT.md §5-9).
 */
@Service
class PronunciationReports {
    /** 다시 받아쓰기를 기다려 주는 시간. 하루 한도로 미뤄진 줄 때문에 끝없이 기다리지 않는다. */
    static final Duration RETRANSCRIBE_WAIT = Duration.ofMinutes(2);

    /** 사람마다 최근에 채점받은 보고서를 세는 기간. 적게 받은 사람의 보고서를 먼저 채점한다. */
    static final Duration SHARE_WINDOW = Duration.ofHours(24);

    record ReportState(String status, String resultJson, Progress progress) {
        public ReportState(String status, String resultJson) {
            this(status, resultJson, null);
        }
    }

    record Progress(int done, int total) {
    }

    record Claimed(UUID reportId, UUID sessionId, int attempt, int releases) {
    }

    record SavedLine(String objectKey, String modelVersion, String scriptText, ScoredLine score) {
    }

    private static final Logger LOGGER = Logger.getLogger(PronunciationReports.class.getName());
    private static final TypeReference<Map<UUID, SavedLine>> SAVED_LINES = new TypeReference<>() { };

    private final ReadingPronunciationReportJpaRepository reports;
    private final ReadingSessionJpaRepository sessions;
    private final ReadingRecordingJpaRepository recordings;
    private final TransactionTemplate transaction;
    private final JsonMapper mapper;

    PronunciationReports(ReadingPronunciationReportJpaRepository reports, ReadingSessionJpaRepository sessions,
            ReadingRecordingJpaRepository recordings, PlatformTransactionManager transactionManager, JsonMapper mapper) {
        this.reports = reports;
        this.sessions = sessions;
        this.recordings = recordings;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = PronunciationReportJson.mapper(mapper);
    }

    ReportState findOrEnqueue(UUID userId, UUID sessionId, Instant now) {
        return transaction.execute(status -> {
            ReadingSessionStatus session = sessions.statusOf(sessionId, userId).orElse(null);
            if (session == null) {
                return null;
            }
            if (session != ReadingSessionStatus.COMPLETED) {
                return new ReportState("not_ready", null);
            }
            reports.enqueue(UUID.randomUUID(), sessionId, userId, now);
            return state(userId, sessionId);
        });
    }

    @Transactional(readOnly = true)
    public ReportState state(UUID userId, UUID sessionId) {
        return reports.state(sessionId, userId).map(row -> {
            Progress progress = "running".equals(row.status()) && row.progressDone() != null && row.progressTotal() != null
                    ? new Progress(row.progressDone(), row.progressTotal()) : null;
            return new ReportState(row.status(), row.result(), progress);
        }).orElse(null);
    }

    Claimed claimNext(UUID leaseToken, Duration lease, int maxAttempts, Instant now) {
        return transaction.execute(status -> {
            reports.closeExhausted(now, maxAttempts);
            List<ReadingPronunciationReportJpaRepository.Claimable> next = reports.lockNext(now, maxAttempts,
                    now.minus(RETRANSCRIBE_WAIT), now.minus(SHARE_WINDOW), Limit.of(1));
            if (next.isEmpty()) {
                return null;
            }
            ReadingPronunciationReportJpaRepository.Claimable row = next.getFirst();
            UUID reportId = row.id();
            UUID sessionId = row.readingSessionId();
            int attempt = row.attemptCount() + 1;
            reports.lease(reportId, leaseToken, now.plus(lease), now);
            return new Claimed(reportId, sessionId, attempt, row.releaseCount());
        });
    }

    @Transactional(readOnly = true)
    public List<LineSource> lines(UUID sessionId) {
        return recordings.spokenLines(sessionId);
    }

    boolean complete(UUID reportId, UUID leaseToken, String status, String modelVersion, Report report, Instant now) {
        String json = json(report);
        return transaction.execute(tx -> reports.complete(reportId, leaseToken, status, modelVersion, json, now) == 1);
    }

    boolean fail(UUID reportId, UUID leaseToken, String failure, boolean retry, Instant now) {
        return transaction.execute(tx -> {
            int rows = reports.fail(reportId, leaseToken, retry ? "queued" : "failed", failure, now);
            if (rows == 1 && !retry) {
                reports.clearLines(reportId);
            }
            return rows == 1;
        });
    }

    Map<UUID, SavedLine> savedLines(UUID reportId) {
        String json = reports.lineScores(reportId).orElse(null);
        if (json == null) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, SAVED_LINES);
        } catch (JacksonException unreadable) {
            LOGGER.warning("pronunciation saved lines ignored: report=" + reportId + " cause=" + unreadable);
            return Map.of();
        }
    }

    boolean saveLines(UUID reportId, UUID leaseToken, Map<UUID, SavedLine> lines) {
        String json = json(lines);
        return transaction.execute(tx -> reports.saveLines(reportId, leaseToken, json) == 1);
    }

    boolean release(UUID reportId, UUID leaseToken, String failure, Map<UUID, SavedLine> lines, int releases, Instant retryAt,
            Instant now) {
        String json = json(lines);
        return transaction.execute(tx -> reports.release(reportId, leaseToken, failure, json, releases, retryAt, now) == 1);
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JacksonException failure) {
            throw new IllegalStateException(failure);
        }
    }

    boolean progress(UUID reportId, UUID leaseToken, int done, int total) {
        return transaction.execute(tx -> reports.progress(reportId, leaseToken, done, total) == 1);
    }

    Optional<ReportOwner> owner(UUID reportId) {
        return reports.owner(reportId);
    }
}
