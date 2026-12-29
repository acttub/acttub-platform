package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Phone;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Report;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Word;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** 발음 보고서 일꾼: 집은 회차의 줄을 채점해 닫고, 실패는 시도 수에 따라 다시 줄 세우거나 실패로 닫는다(SOMA-606). */
class PronunciationWorkerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-21T00:00:00Z"), ZoneOffset.UTC);
    private static final UUID REPORT = UUID.randomUUID();
    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID LINE = UUID.randomUUID();
    private static final Duration NOTIFY_AFTER = Duration.ofMinutes(1);

    /** 줄과 집을 것을 정해 두고, 닫은 결과를 적어 두는 가짜 장부. */
    static final class FakeReports implements PronunciationReportRepository {
        Claimed next;
        List<LineSource> lines = List.of();
        boolean leaseHeld = true;
        String completedStatus;
        String completedModel;
        Report completedReport;
        String failure;
        Boolean retried;
        ReportOwner owner;

        @Override
        public ReportState findOrEnqueue(UUID userId, UUID sessionId, Instant now) {
            return null;
        }

        @Override
        public ReportState state(UUID userId, UUID sessionId) {
            return null;
        }

        @Override
        public Claimed claimNext(UUID leaseToken, Duration lease, int maxAttempts, Instant now) {
            Claimed claimed = next;
            next = null;
            return claimed;
        }

        @Override
        public List<LineSource> lines(UUID sessionId) {
            return lines;
        }

        @Override
        public boolean complete(UUID reportId, UUID leaseToken, String status, String modelVersion, Report report, Instant now) {
            completedStatus = status;
            completedModel = modelVersion;
            completedReport = report;
            return leaseHeld;
        }

        @Override
        public boolean fail(UUID reportId, UUID leaseToken, String failure, boolean retry, Instant now) {
            this.failure = failure;
            this.retried = retry;
            return true;
        }

        Map<UUID, SavedLine> saved = Map.of();
        final List<Integer> savedSizes = new ArrayList<>();
        Integer releases;
        Instant retryAt;
        Boolean releasedWhileInterrupted;

        @Override
        public Map<UUID, SavedLine> savedLines(UUID reportId) {
            return saved;
        }

        @Override
        public boolean saveLines(UUID reportId, UUID leaseToken, Map<UUID, SavedLine> lines) {
            savedSizes.add(lines.size());
            return leaseHeld;
        }

        @Override
        public boolean release(UUID reportId, UUID leaseToken, String failure, Map<UUID, SavedLine> lines, int releases, Instant retryAt,
                Instant now) {
            this.saved = Map.copyOf(lines);
            this.releases = releases;
            this.retryAt = retryAt;
            this.releasedWhileInterrupted = Thread.currentThread().isInterrupted();
            return leaseHeld;
        }

        @Override
        public Optional<ReportOwner> owner(UUID reportId) {
            return Optional.ofNullable(owner);
        }

        final List<String> progress = new ArrayList<>();
        RuntimeException progressFailure;

        @Override
        public boolean progress(UUID reportId, UUID leaseToken, int done, int total) {
            if (progressFailure != null) {
                throw progressFailure;
            }
            progress.add(done + "/" + total);
            return leaseHeld;
        }
    }

    final FakeReports reports = new FakeReports();
    final List<String> downloaded = new ArrayList<>();
    final List<String> scoredTexts = new ArrayList<>();
    final List<Path> tempFiles = new ArrayList<>();
    /** 채점이 실패할 때의 예외. {@code failOnlyText} 가 있으면 그 글의 줄만 실패한다. */
    RuntimeException scorerFailure;
    String failOnlyText;
    RuntimeException downloadFailure;
    /** 채점 서비스가 살아 있을 때의 모델 이름. {@code null} 이면 멈춰 있다. */
    String serving = "pron-test";
    /** 실패하는 채점이 하는 일(서비스가 죽거나 이 스레드가 끊긴다). */
    Runnable onFailure = () -> { };
    PronunciationScorer.ServerTime serverTime;
    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    final List<String> notified = new ArrayList<>();
    PronunciationReportListener listener = (user, session) -> notified.add(user + " " + session);

    private final class FakeScorer implements PronunciationScorer {
        @Override
        public String modelVersion() {
            if (serving == null) {
                throw new IllegalStateException("pronunciation scorer is down");
            }
            return serving;
        }

        @Override
        public Scored score(Path path, String contentType, String text) {
            assertThat(Files.exists(path)).as("채점하는 동안 임시 파일이 있다").isTrue();
            if (scorerFailure != null && (failOnlyText == null || failOnlyText.equals(text))) {
                onFailure.run();
                throw scorerFailure;
            }
            scoredTexts.add(text);
            return new Scored(scoredLine(text), serving, serverTime);
        }
    }

    private static ScoredLine scoredLine(String text) {
        return new ScoredLine(text, List.of(new Word(0, text, false, List.of(new Phone("ㄷ", "ㄷ", 1.0, false, 0, 0, 100)))));
    }

    private PronunciationWorker worker(int maxAttempts) {
        PronunciationAudio audio = (key, destination) -> {
            downloaded.add(key);
            tempFiles.add(destination);
            if (downloadFailure != null) {
                throw downloadFailure;
            }
        };
        return new PronunciationWorker(reports, new FakeScorer(), audio,
                new PronunciationSettings(true, Set.of(), "http://pron.test", Duration.ofMinutes(10), maxAttempts), CLOCK,
                listener, NOTIFY_AFTER, new PronunciationMetrics(registry));
    }

    private static PronunciationReportRepository.Claimed claimed(int attempt) {
        return claimed(attempt, 0);
    }

    private static PronunciationReportRepository.Claimed claimed(int attempt, int releases) {
        return new PronunciationReportRepository.Claimed(REPORT, SESSION, attempt, releases);
    }

    private static PronunciationReportRepository.LineSource line(int no, String text, String transcript) {
        return line(no, text, transcript, 3_000);
    }

    private static PronunciationReportRepository.LineSource line(int no, String text, String transcript, Integer durationMs) {
        return new PronunciationReportRepository.LineSource(new UUID(0, no), no, LINE, text, transcript, "rec/" + no, "audio/mp4", durationMs);
    }

    @Test
    void 집을_것이_없으면_false() {
        assertThat(worker(3).runOnce()).isFalse();
        assertThat(reports.completedStatus).isNull();
    }

    @Test
    void 받아쓴_글이_있는_줄만_채점해_done_으로_닫고_임시_파일은_지운다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", null), line(5, "허리", " "));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(downloaded).containsExactly("rec/1");
        assertThat(scoredTexts).containsExactly("다리");
        assertThat(tempFiles).allSatisfy(path -> assertThat(Files.exists(path)).isFalse());
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.completedModel).isEqualTo("pron-test");
        assertThat(reports.completedReport.summary().linesUsed()).isEqualTo(1);
        assertThat(reports.completedReport.skippedLines()).containsExactly(3, 5);
        assertThat(reasons()).containsExactly("3 NO_TRANSCRIPT", "5 NO_TRANSCRIPT");
    }

    @Test
    void 쓸_줄이_하나도_없으면_skipped_로_닫는다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", null));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(scoredTexts).isEmpty();
        assertThat(reports.completedStatus).isEqualTo("skipped");
        assertThat(reports.completedModel).isNull();
    }

    @Test
    void 임대를_잃어도_던지지_않는다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        reports.leaseHeld = false;

        assertThat(worker(3).runOnce()).isTrue();
        assertThat(reports.failure).isNull();
    }

    @Test
    void 채점이_실패하면_시도가_남았을_때만_다시_줄_세우고_예외는_그대로_던진다() {
        scorerFailure = new IllegalStateException("pronunciation scorer returned 500");
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(scorerFailure);
        assertThat(reports.failure).isEqualTo("IllegalStateException");
        assertThat(reports.retried).isTrue();
        assertThat(reports.completedStatus).isNull();

        reports.next = claimed(3);
        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(scorerFailure);
        assertThat(reports.retried).isFalse();
    }

    @Test
    void 채점_서비스가_멈추면_시도를_쓰지_않고_되돌리고_다음에_남은_줄부터_잇는다() {
        scorerFailure = new IllegalStateException("pronunciation scorer failed");
        failOnlyText = "머리";
        onFailure = () -> serving = null;
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"), line(5, "허리", "허리"));

        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(scorerFailure);

        assertThat(reports.completedStatus).as("남은 줄을 빼고 닫지 않는다").isNull();
        assertThat(reports.failure).as("시도 하나를 쓴 실패로 적지 않는다").isNull();
        assertThat(reports.releases).isEqualTo(1);
        assertThat(reports.retryAt).isEqualTo(CLOCK.instant().plus(PronunciationWorker.FIRST_REST));
        assertThat(scoredTexts).containsExactly("다리");

        scorerFailure = null;
        serving = "pron-test";
        reports.next = claimed(1, 1);
        assertThat(worker(3).runOnce()).isTrue();

        assertThat(scoredTexts).as("앞에서 채점한 줄은 다시 하지 않는다").containsExactly("다리", "머리", "허리");
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.completedModel).isEqualTo("pron-test");
        assertThat(reports.completedReport.skippedLines()).isEmpty();
        assertThat(reports.completedReport.summary().linesUsed()).isEqualTo(3);
        assertThat(reports.progress).as("이어 한 보고서도 앞에서 끝낸 줄을 센다").endsWith("0/3", "1/3", "2/3", "3/3");
    }

    @Test
    void 처음부터_채점_서비스가_멈춰_있어도_앞에서_채점한_줄을_남기고_되돌릴_때마다_더_쉰다() {
        serving = null;
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"));
        reports.saved = Map.of(new UUID(0, 1), saved("rec/1", "pron-test", "다리"));
        reports.next = claimed(1, 2);

        assertThatThrownBy(() -> worker(3).runOnce()).isInstanceOf(IllegalStateException.class);

        assertThat(downloaded).isEmpty();
        assertThat(reports.saved).containsOnlyKeys(new UUID(0, 1));
        assertThat(reports.releases).isEqualTo(3);
        assertThat(reports.retryAt).isEqualTo(CLOCK.instant().plusSeconds(120));

        reports.next = claimed(1, PronunciationWorker.MAX_RELEASES - 1);
        assertThatThrownBy(() -> worker(3).runOnce()).isInstanceOf(IllegalStateException.class);
        assertThat(reports.retryAt).isEqualTo(CLOCK.instant().plus(PronunciationWorker.LONGEST_REST));
    }

    @Test
    void 서버가_내려가면_알리지_않고_바로_이어_하게_되돌린다() {
        scorerFailure = new IllegalStateException("pronunciation scorer interrupted");
        failOnlyText = "머리";
        onFailure = () -> Thread.currentThread().interrupt();
        reports.next = claimed(1, PronunciationWorker.MAX_RELEASES);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"), line(5, "허리", "허리"));

        boolean drained = worker(3).runOnce();
        boolean interrupted = Thread.interrupted();

        assertThat(drained).isFalse();
        assertThat(interrupted).as("끊긴 표시는 되살린다").isTrue();
        assertThat(reports.releasedWhileInterrupted).as("DB 에 적는 동안은 표시를 걷는다").isFalse();
        assertThat(reports.saved).containsOnlyKeys(new UUID(0, 1));
        assertThat(reports.releases).as("서버를 바꾼 것은 되돌리기로 세지 않는다").isEqualTo(PronunciationWorker.MAX_RELEASES);
        assertThat(reports.retryAt).isEqualTo(CLOCK.instant());
        assertThat(reports.completedStatus).isNull();
        assertThat(reports.failure).isNull();
    }

    @Test
    void 되돌리기를_다_썼는데도_멈춰_있으면_채점한_줄로만_닫는다() {
        serving = null;
        reports.next = claimed(1, PronunciationWorker.MAX_RELEASES);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"));
        reports.saved = Map.of(new UUID(0, 1), saved("rec/1", "pron-test", "다리"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(downloaded).as("남은 줄은 보내 보지 않는다").isEmpty();
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.completedModel).isEqualTo("pron-test");
        assertThat(reasons()).containsExactly("3 SCORING_FAILED");
    }

    @Test
    void 녹음_파일이나_글이나_모델이_달라진_줄은_다시_채점한다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"), line(5, "허리", "허리"), line(7, "코", "코"));
        reports.saved = Map.of(new UUID(0, 1), saved("rec/1", "pron-test", "다리"), new UUID(0, 3), saved("rec/old", "pron-test", "머리"),
                new UUID(0, 5), saved("rec/5", "pron-old", "허리"), new UUID(0, 7), saved("rec/7", "pron-test", "귀"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(scoredTexts).containsExactly("머리", "허리", "코");
        assertThat(reports.completedReport.summary().linesUsed()).isEqualTo(4);
    }

    @Test
    void 채점한_줄을_스무_줄마다_남긴다() {
        reports.next = claimed(1);
        reports.lines = java.util.stream.IntStream.rangeClosed(1, 45).mapToObj(no -> line(no, "다리", "다리")).toList();

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.savedSizes).containsExactly(20, 40);
    }

    private static PronunciationReportRepository.SavedLine saved(String objectKey, String model, String text) {
        return new PronunciationReportRepository.SavedLine(objectKey, model, text, scoredLine(text));
    }

    @Test
    void 녹음이_없으면_그_줄만_빼고_저장소가_멈추면_되돌린다() {
        downloadFailure = new PronunciationAudio.Missing("rec/1");
        reports.next = claimed(3);
        reports.lines = List.of(line(1, "다리", "다리"));
        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(downloadFailure);
        assertThat(reports.failure).as("보낸 줄이 모두 실패했다").isEqualTo("Missing");
        assertThat(reports.releases).isNull();
        assertThat(downloaded).as("다시 받아도 같다").hasSize(1);

        reports.failure = null;
        downloadFailure = new UncheckedIOException(new java.io.IOException("storage down"));
        reports.next = claimed(1);
        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(downloadFailure);
        assertThat(reports.releases).isEqualTo(1);
        assertThat(reports.failure).isNull();
    }

    @Test
    void 너무_긴_줄은_보내지_않고_빠진_줄로_적는다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(2, "그냥", "나지", 106_830), line(4, "다리", "다리", 20_000), line(6, "머리", "머리", null));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(downloaded).containsExactly("rec/4", "rec/6");
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.completedReport.skippedLines()).containsExactly(2);
        assertThat(reasons()).containsExactly("2 TOO_LONG");
        assertThat(reports.completedReport.summary().linesUsed()).isEqualTo(2);
    }

    @Test
    void 한_보고서는_정한_줄_수까지만_채점하고_나머지는_까닭을_남겨_뺀다() {
        reports.next = claimed(1);
        reports.lines = java.util.stream.IntStream.rangeClosed(1, PronunciationWorker.MAX_LINES + 2)
                .mapToObj(no -> line(no, "다리", no == 1 ? null : "다리")).toList();

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(scoredTexts).hasSize(PronunciationWorker.MAX_LINES);
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reasons()).containsExactly("1 NO_TRANSCRIPT", PronunciationWorker.MAX_LINES + 2 + " OVER_LIMIT");
    }

    @Test
    void 채점_서비스가_너무_길다고_거절한_줄은_너무_긴_줄로_빼고_실패로_세지_않는다() {
        scorerFailure = new PronunciationScorer.TooLong("pronunciation scorer returned 422 audio_too_long");
        failOnlyText = "머리";
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리", null));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reasons()).containsExactly("3 TOO_LONG");
    }

    @Test
    void 보낸_줄이_모두_너무_길다고_거절당하면_다시_줄_세우지_않고_skipped_로_닫는다() {
        scorerFailure = new PronunciationScorer.TooLong("pronunciation scorer returned 422 audio_too_long");
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리", null));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.failure).isNull();
        assertThat(reports.completedStatus).isEqualTo("skipped");
        assertThat(reasons()).containsExactly("1 TOO_LONG");
    }

    @Test
    void 서비스는_살아_있는데_줄_하나만_실패하면_한_번_더_해_보고_나머지로_보고서를_만든다() {
        scorerFailure = new IllegalStateException("pronunciation scorer failed");
        failOnlyText = "머리";
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"), line(5, "허리", "허리"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.failure).isNull();
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(downloaded).containsExactly("rec/1", "rec/3", "rec/3", "rec/5");
        assertThat(reports.completedReport.skippedLines()).containsExactly(3);
        assertThat(reasons()).containsExactly("3 SCORING_FAILED");
        assertThat(reports.completedReport.summary().linesUsed()).isEqualTo(2);
        assertThat(tempFiles).allSatisfy(path -> assertThat(Files.exists(path)).isFalse());
    }

    @Test
    void 보낼_줄_수와_끝낸_줄_수를_줄마다_적는다() {
        scorerFailure = new IllegalStateException("pronunciation scorer failed");
        failOnlyText = "머리";
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(2, "코", null), line(3, "머리", "머리"),
                line(4, "그냥", "그냥", 106_830), line(5, "허리", "허리"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.progress).as("받아쓴 글이 없거나 너무 긴 줄은 세지 않고, 실패한 줄도 끝낸 줄이다")
                .containsExactly("0/3", "1/3", "2/3", "3/3");
    }

    @Test
    void 진행을_적지_못해도_보고서는_만든다() {
        reports.progressFailure = new IllegalStateException("db down");
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.failure).isNull();
    }

    private List<String> reasons() {
        return reports.completedReport.skippedReasons().stream().map(s -> s.lineNo() + " " + s.reason()).toList();
    }

    private Timer lineTimer(String stage) {
        return registry.find(PronunciationMetrics.LINE).tag("stage", stage).timer();
    }

    private Timer reportTimer(String stage) {
        return registry.find(PronunciationMetrics.REPORT).tag("stage", stage).timer();
    }

    @Test
    void 지표는_기동_때부터_단계마다_있다() {
        worker(3);
        assertThat(registry.find(PronunciationMetrics.LINE).timers()).extracting(t -> t.getId().getTag("stage"))
                .containsExactlyInAnyOrder("download", "score", "other", "pron_decode", "pron_model", "pron_gop", "pron_total");
        assertThat(registry.find(PronunciationMetrics.REPORT).timers()).extracting(t -> t.getId().getTag("stage"))
                .containsExactlyInAnyOrder("wait", "work");
    }

    @Test
    void 보낸_줄마다_단계별_시간을_남기고_채점_서비스_시간은_받은_대로_남긴다() {
        serverTime = new PronunciationScorer.ServerTime(40, 900, 300, 1_300);
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", null), line(5, "허리", "허리"));
        requestedSecondsAgo(30);

        assertThat(worker(3).runOnce()).isTrue();

        for (String stage : List.of("download", "score", "other", "pron_decode", "pron_model", "pron_gop", "pron_total")) {
            assertThat(lineTimer(stage).count()).as(stage).isEqualTo(2);
        }
        assertThat(lineTimer("pron_model").totalTime(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(1_800);
        assertThat(lineTimer("pron_total").max(java.util.concurrent.TimeUnit.MILLISECONDS)).isEqualTo(1_300);
        assertThat(reportTimer("work").count()).isEqualTo(1);
        assertThat(reportTimer("wait").count()).isEqualTo(1);
        assertThat(reportTimer("wait").totalTime(java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(30);
    }

    @Test
    void 옛_채점_서비스는_채점_서비스_시간이_없고_실패한_줄도_쓴_시간은_남긴다() {
        scorerFailure = new PronunciationScorer.Rejected("pronunciation scorer returned 422");
        failOnlyText = "머리";
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"), line(3, "머리", "머리"));

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(lineTimer("download").count()).isEqualTo(2);
        assertThat(lineTimer("score").count()).isEqualTo(2);
        assertThat(lineTimer("other").count()).isEqualTo(2);
        assertThat(lineTimer("pron_total").count()).isZero();
        assertThat(reportTimer("work").count()).isEqualTo(1);
        assertThat(reportTimer("wait").count()).as("주인을 못 읽으면 대기 시간을 모른다").isZero();
    }

    @Test
    void 실패로_다시_줄_세운_시도는_보고서_시간을_남기지_않는다() {
        scorerFailure = new IllegalStateException("pronunciation scorer returned 500");
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));

        assertThatThrownBy(() -> worker(3).runOnce()).isSameAs(scorerFailure);

        assertThat(lineTimer("score").count()).as("한 번 더 해 본 것까지").isEqualTo(2);
        assertThat(reportTimer("work").count()).isZero();
    }

    /** 처음 요청한 지 {@code seconds} 초 지난 보고서. */
    private void requestedSecondsAgo(long seconds) {
        reports.owner = new PronunciationReportRepository.ReportOwner(OWNER, CLOCK.instant().minusSeconds(seconds));
    }

    @Test
    void 처음_요청부터_정한_시간이_지나_done_으로_닫으면_주인에게_알린다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        requestedSecondsAgo(61);

        assertThat(worker(3).runOnce()).isTrue();

        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(notified).containsExactly(OWNER + " " + SESSION);
    }

    @Test
    void 금방_끝났거나_쓸_줄이_없거나_임대를_잃었으면_알리지_않는다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        requestedSecondsAgo(59);
        worker(3).runOnce();

        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", null));
        requestedSecondsAgo(600);
        worker(3).runOnce();
        assertThat(reports.completedStatus).isEqualTo("skipped");

        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        reports.leaseHeld = false;
        worker(3).runOnce();

        reports.leaseHeld = true;
        reports.owner = null;
        reports.next = claimed(1);
        worker(3).runOnce();

        assertThat(notified).isEmpty();
    }

    @Test
    void 알림이_실패해도_보고서는_닫힌다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        requestedSecondsAgo(600);
        listener = (user, session) -> {
            throw new IllegalStateException("push down");
        };

        assertThat(worker(3).runOnce()).isTrue();
        assertThat(reports.completedStatus).isEqualTo("done");
        assertThat(reports.failure).isNull();
    }

    @Test
    void 알림을_받을_곳이_없으면_알리지_않는다() {
        reports.next = claimed(1);
        reports.lines = List.of(line(1, "다리", "다리"));
        requestedSecondsAgo(600);
        listener = null;

        assertThat(worker(3).runOnce()).isTrue();
        assertThat(reports.completedStatus).isEqualTo("done");
    }
}
