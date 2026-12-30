package com.acttub.actingapi.reading.reading.app;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Report;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;

/** 리딩 발음 보고서 장부이자 채점 작업 큐(SOMA-606). 메서드마다 자기 트랜잭션이다 — 채점(외부 호출)은 그 밖에서 한다. */
public interface PronunciationReportRepository {

    /** 다시 받아쓰기를 기다려 주는 시간. 하루 한도로 미뤄진 줄 때문에 끝없이 기다리지 않는다. */
    Duration RETRANSCRIBE_WAIT = Duration.ofMinutes(2);

    /** 사람마다 최근에 채점받은 보고서를 세는 기간. 적게 받은 사람의 보고서를 먼저 채점한다. */
    Duration SHARE_WINDOW = Duration.ofHours(24);

    /**
     * 내 회차의 보고서. 회차가 끝났는데 보고서가 없으면 {@code queued} 로 만든다.
     *
     * @return 내 회차가 아니면 {@code null}. 끝나지 않은 회차면 상태 {@code not_ready}
     */
    ReportState findOrEnqueue(UUID userId, UUID sessionId, Instant now);

    /** 이미 만든 내 회차의 보고서를 읽기만 한다. 없으면 {@code null}. */
    ReportState state(UUID userId, UUID sessionId);

    /**
     * 기다리는 것(또는 임대가 끝난 running) 하나를 집는다. 최근 {@link #SHARE_WINDOW} 동안 채점을 적게 받은 사람의 것이 먼저고, 같으면
     * 먼저 만든 것이 먼저다. 시도를 다 쓴 running 은 failed 로 닫는다. 없으면 {@code null}.
     *
     * <p>되돌리며 정한 시각({@link #release})이 아직인 것은 건너뛴다. 그 회차의 녹음을 서버가 다시 받아쓰는 중이면 글이 채워질 때까지
     * {@link #RETRANSCRIBE_WAIT} 동안 건너뛴다.
     */
    Claimed claimNext(UUID leaseToken, Duration lease, int maxAttempts, Instant now);

    /** 회차의 내 대사 줄 녹음(줄마다 최신 시도 하나), 대본 순서. */
    List<LineSource> lines(UUID sessionId);

    /** @param status {@code done} 또는 {@code skipped}. 임대를 잃었으면 {@code false} */
    boolean complete(UUID reportId, UUID leaseToken, String status, String modelVersion, Report report, Instant now);

    /** @param retry {@code true} 면 다시 queued, 아니면 failed */
    boolean fail(UUID reportId, UUID leaseToken, String failure, boolean retry, Instant now);

    /** 이미 채점한 줄, 녹음 id 로. 읽을 수 없는 모양이면 비어 있다. */
    Map<UUID, SavedLine> savedLines(UUID reportId);

    /** 임대를 쥔 워커가 지금까지 채점한 줄을 적는다. 임대를 잃었으면 {@code false} */
    boolean saveLines(UUID reportId, UUID leaseToken, Map<UUID, SavedLine> lines);

    /**
     * 시도 수를 쓰지 않고 다시 줄 세운다. 채점한 줄은 남겨 다음에 잇는다.
     *
     * @param releases 지금까지 되돌린 횟수
     * @param retryAt 이 시각 전에는 다시 집지 않는다
     */
    boolean release(UUID reportId, UUID leaseToken, String failure, Map<UUID, SavedLine> lines, int releases, Instant retryAt,
            Instant now);

    /** 보고서 주인과 처음 요청한 시각(SOMA-1169 — 오래 걸린 보고서를 알릴지 정한다). 없으면 비어 있다. */
    Optional<ReportOwner> owner(UUID reportId);

    /** 임대를 쥔 워커가 채점 진행을 적는다(SOMA-1171). 임대를 잃었으면 {@code false} */
    boolean progress(UUID reportId, UUID leaseToken, int done, int total);

    /**
     * @param resultJson 보고서 JSON. done 이 아니면 {@code null}
     * @param progress running 이고 일꾼이 진행을 적었을 때만 있다. 그 밖은 {@code null}
     */
    record ReportState(String status, String resultJson, Progress progress) {
        public ReportState(String status, String resultJson) {
            this(status, resultJson, null);
        }
    }

    /**
     * 채점 진행. 받아쓴 글이 없거나 너무 긴 줄은 보내지 않으므로 세지 않는다.
     *
     * @param done 채점 서비스에 보낸 줄 가운데 끝낸(채점했거나 실패해 빠진) 줄 수
     * @param total 채점 서비스에 보낼 줄 수
     */
    record Progress(int done, int total) {
    }

    /** @param releases 지금까지 되돌린 횟수({@link #release}) */
    record Claimed(UUID reportId, UUID sessionId, int attempt, int releases) {
    }

    /** 채점한 줄 하나. 녹음 파일이나 글, 모델이 달라졌으면 다시 채점한다. */
    record SavedLine(String objectKey, String modelVersion, String scriptText, ScoredLine score) {
    }

    record ReportOwner(UUID userId, Instant requestedAt) {
    }

    /**
     * @param transcript 앱이 받아쓴 글. 없으면 {@code null}
     * @param durationMs 앱이 잰 녹음 길이. 모르면 {@code null}
     */
    record LineSource(UUID recordingId, int lineNo, UUID lineId, String text, String transcript, String objectKey, String contentType,
            Integer durationMs) {
    }
}
