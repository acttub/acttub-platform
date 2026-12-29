package com.acttub.actingapi.reading.reading.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository.Claimed;
import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository.LineSource;
import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository.ReportOwner;
import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository.SavedLine;
import com.acttub.actingapi.reading.reading.app.PronunciationMetrics.LineStage;
import com.acttub.actingapi.reading.reading.app.PronunciationMetrics.ReportTiming;
import com.acttub.actingapi.reading.reading.app.PronunciationScorer.Scored;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.LineInput;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Report;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.SkipReason;

/**
 * 발음 보고서 큐를 하나씩 처리한다(SOMA-606). {@code analysis/app/AnalysisWorker} 처럼 임대(lease)로 집고, 채점은
 * 트랜잭션 밖에서 한다. 받아쓴 글이 없는 줄은 채점하지 않는다(어차피 보고서에서 빠진다 — CPU 를 아낀다).
 *
 * <p>줄 하나가 실패해도 보고서 전체를 버리지 않는다. 너무 긴 녹음(대사를 못 하고 기다린 줄 등)은 보내지 않고 빼고, 녹음이 없거나
 * 채점 서비스가 거절한 줄({@link PronunciationScorer.Rejected})도 빠진 줄로 적고 나머지로 보고서를 만든다. 빠진 줄은 모두 까닭을
 * 남긴다({@link SkipReason}). 보낸 줄이 모두 실패했을 때만 회차를 실패로 적고 다시 줄 세운다 — 너무 길다고 거절한 줄
 * ({@link PronunciationScorer.TooLong})은 다시 보내도 같아서 실패로 세지 않는다.
 *
 * <p>줄이 아니라 채점 서비스나 저장소, 이 서버가 멈춘 것이면 남은 줄을 빼지 않는다. 시도 수를 쓰지 않고 다시 줄 세우고, 채점해 둔 줄은
 * 장부에 남겨 다음에 그 뒤부터 잇는다. 되돌리기를 {@link #MAX_RELEASES}번 다 썼는데도 멈춰 있으면 채점한 줄로만 닫는다.
 *
 * <p>처음 요청부터 {@code notifyAfter}(기본 1분) 넘게 걸려 {@code done} 으로 닫은 보고서는 주인에게 알린다(SOMA-1169) — 긴 리딩은
 * 채점이 몇 분 걸려 배우가 그동안 화면을 떠난다. 금방 끝난 것은 화면에서 이미 봤으니 알리지 않는다.
 *
 * <p>채점 서비스에 보낼 줄 수와 그중 끝낸 줄 수를 줄마다 장부에 적는다(SOMA-1171) — 조회가 running 일 때 앱이 진행 막대를
 * 그린다. 적기가 실패해도 채점은 이어 간다.
 *
 * <p>보고서를 닫을 때 줄마다 쓴 시간을 단계별로 모아 로그 한 줄({@code pronunciation report timing:})과 지표로 남긴다
 * ({@link PronunciationMetrics}). 줄 수는 {@code lines}(회차의 녹음 줄)·{@code sent}(채점할 줄)·{@code resumed}(그중 앞에서 채점해 둔
 * 줄)·{@code failed}(그중 실패)·{@code too_long}(채점 서비스가 너무 길다고 거절)이다.
 */
public class PronunciationWorker {
    private static final Logger LOGGER = Logger.getLogger(PronunciationWorker.class.getName());
    /**
     * 이보다 긴 줄 녹음은 채점하지 않는다. 대사 한 줄에 1분은 넘지 않는다 — 넘으면 대부분 기다린 소리다. 앱이 잰 원래 길이와
     * 견준다. 채점 서비스의 {@code PRON_MAX_SECONDS}(apps/pron, 소리 없는 앞뒤를 잘라 낸 길이)도 같은 1분이라, 길이를 아는 줄은
     * 거기서 거절당하지 않는다(SOMA-1171).
     */
    static final int MAX_LINE_MS = 60_000;
    /**
     * 보고서 하나에서 채점하는 줄 수의 한도. 줄 하나에 몇 초가 걸리고 채점은 한 번에 하나라, 한 보고서가 모두를 오래 세우지 않게 한다.
     */
    static final int MAX_LINES = 500;
    /** 되돌리는 횟수의 한도. 쉬는 시간을 더하면 한 시간 남짓이다. */
    static final int MAX_RELEASES = 10;
    /** 되돌린 뒤 쉬는 시간. 되돌릴 때마다 두 배로 는다. */
    static final Duration FIRST_REST = Duration.ofSeconds(30);
    static final Duration LONGEST_REST = Duration.ofMinutes(10);
    /** 이만큼 채점할 때마다 장부에 남긴다. 서버가 갑자기 꺼져도 이보다 많이 다시 하지 않는다. */
    static final int SAVE_EVERY = 20;

    private final PronunciationReportRepository reports;
    private final PronunciationScorer scorer;
    private final PronunciationAudio audio;
    private final PronunciationSettings settings;
    private final Clock clock;
    private final PronunciationReportListener listener;
    private final Duration notifyAfter;
    private final PronunciationMetrics metrics;

    /** @param listener 다 된 보고서를 알릴 곳. 없으면 {@code null} */
    public PronunciationWorker(PronunciationReportRepository reports, PronunciationScorer scorer, PronunciationAudio audio,
            PronunciationSettings settings, Clock clock, PronunciationReportListener listener, Duration notifyAfter,
            PronunciationMetrics metrics) {
        this.reports = reports;
        this.scorer = scorer;
        this.audio = audio;
        this.settings = settings;
        this.clock = clock;
        this.listener = listener;
        this.notifyAfter = notifyAfter;
        this.metrics = metrics;
    }

    /** @return 하나를 집어 닫았으면 {@code true}. 집을 것이 없거나 서버가 내려가 되돌렸으면 {@code false} */
    public boolean runOnce() {
        UUID token = UUID.randomUUID();
        Instant claimedAt = clock.instant();
        Claimed claimed = reports.claimNext(token, settings.lease(), settings.maxAttempts(), claimedAt);
        if (claimed == null) {
            return false;
        }
        ReportTiming timing = metrics.start();
        Map<UUID, SavedLine> scored = new LinkedHashMap<>();
        try {
            List<LineInput> inputs = new ArrayList<>();
            int resumed = 0;
            int sent = 0;
            int rejectedLong = 0;
            RuntimeException lastFailure = null;
            List<LineSource> lines = reports.lines(claimed.sessionId());
            int total = (int) lines.stream().filter(PronunciationWorker::sendable).limit(MAX_LINES).count();
            // 채점 서비스나 저장소가 멈췄고 더 되돌리지 않는다 — 남은 줄은 보내 보지 않고 뺀다
            Paused down = null;
            if (total > 0) {
                scored.putAll(reusable(reports.savedLines(claimed.reportId()), lines));
                try {
                    String serving = scorer.modelVersion();
                    scored.values().removeIf(before -> !before.modelVersion().equals(serving));
                } catch (RuntimeException failure) {
                    down = pauseOrGiveUp(claimed, new Paused(failure));
                }
                resumed = scored.size();
            }
            progress(claimed, token, 0, total);
            for (LineSource line : lines) {
                if (line.transcript() == null || line.transcript().isBlank()) {
                    inputs.add(skipped(line, SkipReason.NO_TRANSCRIPT));
                    continue;
                }
                if (tooLong(line)) {
                    inputs.add(skipped(line, SkipReason.TOO_LONG));
                    continue;
                }
                if (sent == MAX_LINES) {
                    inputs.add(skipped(line, SkipReason.OVER_LIMIT));
                    continue;
                }
                sent += 1;
                if (!scored.containsKey(line.recordingId())) {
                    try {
                        if (down != null) {
                            throw down;
                        }
                        Scored answer = score(line, timing);
                        scored.put(line.recordingId(), new SavedLine(line.objectKey(), answer.modelVersion(), line.text(), answer.line()));
                        if ((scored.size() - resumed) % SAVE_EVERY == 0) {
                            save(claimed, token, scored);
                        }
                    } catch (PronunciationScorer.TooLong tooLong) {
                        rejectedLong += 1;
                        inputs.add(skipped(line, SkipReason.TOO_LONG));
                    } catch (RuntimeException failure) {
                        lastFailure = failure;
                        if (failure instanceof Paused paused) {
                            down = pauseOrGiveUp(claimed, paused);
                            lastFailure = paused.failure;
                        }
                        LOGGER.warning("pronunciation line skipped: report=" + claimed.reportId() + " line=" + line.lineNo()
                                + " cause=" + lastFailure);
                        inputs.add(skipped(line, SkipReason.SCORING_FAILED));
                    }
                }
                SavedLine done = scored.get(line.recordingId());
                if (done != null) {
                    inputs.add(new LineInput(line.lineNo(), line.lineId(), line.text(), line.transcript(), done.score()));
                }
                progress(claimed, token, sent, total);
            }
            if (scored.isEmpty() && lastFailure != null) {
                throw lastFailure;
            }
            Report report = PronunciationRules.build(inputs);
            String status = report.empty() ? "skipped" : "done";
            String model = scored.values().stream().map(SavedLine::modelVersion).reduce(null, (before, last) -> last);
            if (!reports.complete(claimed.reportId(), token, status, model, report, clock.instant())) {
                LOGGER.warning("pronunciation lease ownership was lost: " + claimed.reportId());
            } else {
                Optional<ReportOwner> owner = owner(claimed);
                Duration wait = owner.map(o -> Duration.between(o.requestedAt(), claimedAt)).orElse(null);
                LOGGER.info("pronunciation report timing: report=" + claimed.reportId() + " status=" + status
                        + " attempt=" + claimed.attempt() + " releases=" + claimed.releases() + " lines=" + lines.size() + " sent=" + sent
                        + " resumed=" + resumed + " failed=" + (sent - scored.size() - rejectedLong) + " too_long=" + rejectedLong
                        + " " + timing.close(wait));
                if ("done".equals(status)) {
                    notifyIfSlow(claimed, owner);
                }
            }
        } catch (Paused paused) {
            return release(claimed, token, scored, paused);
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) {
                return release(claimed, token, scored, new Paused(failure));
            }
            boolean retry = claimed.attempt() < settings.maxAttempts();
            LOGGER.warning("pronunciation report failed: report=" + claimed.reportId() + " attempt=" + claimed.attempt()
                    + " retry=" + retry + " cause=" + failure);
            reports.fail(claimed.reportId(), token, failure.getClass().getSimpleName(), retry, clock.instant());
            throw failure;
        }
        return true;
    }

    /** 그 줄이 아니라 채점 서비스나 저장소, 이 서버가 멈춰서 더 할 수 없다. */
    private static final class Paused extends RuntimeException {
        private final RuntimeException failure;

        private Paused(RuntimeException failure) {
            super(failure);
            this.failure = failure;
        }
    }

    /** 되돌릴 수 있으면 {@code paused} 를 던진다. 되돌리기를 다 썼으면 돌려준다 — 남은 줄을 빼고 닫는다. 서버가 내려가는 중이면 늘 되돌린다. */
    private static Paused pauseOrGiveUp(Claimed claimed, Paused paused) {
        if (claimed.releases() < MAX_RELEASES || Thread.currentThread().isInterrupted()) {
            throw paused;
        }
        return paused;
    }

    /**
     * 시도 수를 쓰지 않고 다시 줄 세운다. 채점한 줄은 남겨 다음에 잇는다. 채점 서비스나 저장소가 멈췄으면 쉬었다 집게 하고 그 실패를 던져
     * 알린다. 서버가 내려가는 중이면 새 서버가 바로 잇게 한다.
     */
    private boolean release(Claimed claimed, UUID token, Map<UUID, SavedLine> scored, Paused paused) {
        // 끊긴 채로는 DB 연결을 얻지 못한다 — 저장하는 동안만 걷는다
        boolean stopping = Thread.interrupted();
        try {
            Instant now = clock.instant();
            Duration rest = stopping ? Duration.ZERO : FIRST_REST.multipliedBy(1L << claimed.releases());
            Instant retryAt = now.plus(rest.compareTo(LONGEST_REST) > 0 ? LONGEST_REST : rest);
            LOGGER.warning("pronunciation report released: report=" + claimed.reportId() + " scored=" + scored.size()
                    + " stopping=" + stopping + " releases=" + claimed.releases() + " retry_at=" + retryAt + " cause=" + paused.failure);
            reports.release(claimed.reportId(), token, paused.failure.getClass().getSimpleName(), scored,
                    claimed.releases() + (stopping ? 0 : 1), retryAt, now);
        } finally {
            if (stopping) {
                Thread.currentThread().interrupt();
            }
        }
        if (stopping) {
            return false;
        }
        throw paused.failure;
    }

    /** 앞에서 채점해 둔 줄 가운데 그대로 쓸 것 — 녹음 파일과 글이 같다. */
    private static Map<UUID, SavedLine> reusable(Map<UUID, SavedLine> saved, List<LineSource> lines) {
        Map<UUID, SavedLine> kept = new LinkedHashMap<>();
        for (LineSource line : lines) {
            SavedLine before = sendable(line) ? saved.get(line.recordingId()) : null;
            if (before != null && line.objectKey().equals(before.objectKey()) && line.text().equals(before.scriptText())) {
                kept.put(line.recordingId(), before);
            }
        }
        return kept;
    }

    private static LineInput skipped(LineSource line, SkipReason reason) {
        String transcript = reason == SkipReason.NO_TRANSCRIPT ? null : line.transcript();
        return new LineInput(line.lineNo(), line.lineId(), line.text(), transcript, null, reason);
    }

    /** 채점한 줄을 적어 둔다. 실패는 로그만 남긴다 — 끊겼을 때 조금 더 다시 할 뿐이다. */
    private void save(Claimed claimed, UUID token, Map<UUID, SavedLine> scored) {
        try {
            reports.saveLines(claimed.reportId(), token, scored);
        } catch (RuntimeException failure) {
            LOGGER.warning("pronunciation lines not saved: report=" + claimed.reportId() + " cause=" + failure);
        }
    }

    /** 닫은 보고서의 주인과 처음 요청한 시각. 못 읽으면 로그만 남기고 비운다 — 보고서는 이미 닫혔다. */
    private Optional<ReportOwner> owner(Claimed claimed) {
        try {
            return reports.owner(claimed.reportId());
        } catch (RuntimeException failure) {
            LOGGER.warning("pronunciation report owner lookup failed: report=" + claimed.reportId() + " cause=" + failure);
            return Optional.empty();
        }
    }

    /** 처음 요청부터 {@code notifyAfter} 넘게 걸렸으면 주인에게 알린다. 알림 실패는 로그만 남긴다 — 보고서는 이미 닫혔다. */
    private void notifyIfSlow(Claimed claimed, Optional<ReportOwner> owner) {
        if (listener == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            owner.filter(o -> !o.requestedAt().plus(notifyAfter).isAfter(now))
                    .ifPresent(o -> listener.onPronunciationReportReady(o.userId(), claimed.sessionId()));
        } catch (RuntimeException failure) {
            LOGGER.warning("pronunciation report notice failed: report=" + claimed.reportId() + " cause=" + failure);
        }
    }

    /** 채점 서비스에 보낼 줄: 받아쓴 글이 있고 너무 길지 않다. */
    private static boolean sendable(LineSource line) {
        return line.transcript() != null && !line.transcript().isBlank() && !tooLong(line);
    }

    /** 진행을 적는다. 실패는 로그만 남긴다 — 진행 표시가 늦을 뿐 보고서는 만들 수 있다. */
    private void progress(Claimed claimed, UUID token, int done, int total) {
        try {
            reports.progress(claimed.reportId(), token, done, total);
        } catch (RuntimeException failure) {
            LOGGER.warning("pronunciation progress not saved: report=" + claimed.reportId() + " cause=" + failure);
        }
    }

    private static boolean tooLong(LineSource line) {
        return line.durationMs() != null && line.durationMs() > MAX_LINE_MS || line.text().length() > PronunciationRules.TEXT_MAX;
    }

    /**
     * 줄 하나를 채점한다. 그 줄의 문제면 그 예외를 그대로, 서비스나 저장소가 멈춘 것이면 {@link Paused} 를 던진다.
     *
     * <p>채점 서비스가 답하지 못하면 살아 있는지 묻는다. 살아 있으면 한 번 더 보내 보고, 또 실패하면 그 줄의 문제로 본다 — 특정 녹음 하나가
     * 보고서 전체를 되풀이해 되돌리지 않게.
     */
    private Scored score(LineSource line, ReportTiming timing) {
        for (boolean again = false; ; again = true) {
            try {
                return scoreOnce(line, timing);
            } catch (Paused | PronunciationScorer.Rejected | PronunciationAudio.Missing known) {
                throw known;
            } catch (RuntimeException failure) {
                if (Thread.currentThread().isInterrupted() || !alive()) {
                    throw new Paused(failure);
                }
                if (again) {
                    throw failure;
                }
            }
        }
    }

    private boolean alive() {
        try {
            scorer.modelVersion();
            return true;
        } catch (RuntimeException down) {
            return false;
        }
    }

    private Scored scoreOnce(LineSource line, ReportTiming timing) {
        timing.beginLine();
        Path temp = null;
        try {
            // 배우의 목소리라 주인만 읽고 쓰게 만든다.
            temp = Files.createTempFile("pron-", ".m4a",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            Path file = temp;
            timing.time(LineStage.DOWNLOAD, () -> {
                download(line.objectKey(), file);
                return null;
            });
            Scored scored = timing.time(LineStage.SCORE, () -> scorer.score(file, line.contentType(), line.text()));
            timing.server(scored.serverTime());
            return scored;
        } catch (IOException disk) {
            throw new Paused(new UncheckedIOException(disk));
        } finally {
            delete(temp);
            timing.endLine();
        }
    }

    /** 녹음이 없는 것은 그 줄의 문제고, 그 밖의 실패는 저장소가 멈춘 것으로 본다. */
    private void download(String objectKey, Path destination) {
        try {
            audio.download(objectKey, destination);
        } catch (PronunciationAudio.Missing missing) {
            throw missing;
        } catch (RuntimeException failure) {
            throw new Paused(failure);
        }
    }

    private static void delete(Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException failure) {
            LOGGER.warning("pronunciation recording temp file not deleted: " + temp + " cause=" + failure);
        }
    }
}
