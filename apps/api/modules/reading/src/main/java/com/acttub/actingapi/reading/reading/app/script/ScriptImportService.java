package com.acttub.actingapi.reading.reading.app.script;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import com.acttub.actingapi.platform.web.Hashing;
import com.acttub.actingapi.reading.reading.app.AccountSlots;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.ImportView;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Requested;
import com.acttub.actingapi.reading.reading.domain.script.SampleScript;
import com.acttub.actingapi.reading.reading.domain.script.ScriptRules;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplit;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplitRules;
import com.acttub.actingapi.reading.reading.domain.script.ScriptText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 대본 나누기 요청의 규칙 — 글을 받아 그 자리에서 나눠 저장하고 결과를 돌려준다 (reading.script 「나누기 작업」).
 *
 * <p>나누기 전에 끝낼 수 있는 것은 먼저 끝낸다: 원문과 한 줄의 한도(422 {@code script_too_long}), 동의 없음(403
 * {@code script_split_consent_required}, 예시 대본은 묻지 않는다), 대본 수 한도(422 {@code script_limit}), 같은 글의 대본(200 중복),
 * 하루 한도(429 {@code script_split_daily_limit}). 하루 한도에는 나누기를 시작할 때 센다. 나누기({@link ScriptSplit})는 모델을 부르지 않고
 * {@link ScriptSplitRules#SPLIT_MAX} 안에 끝난다. 배역의 성별은 저장한 뒤 {@link CastTraitsWorker} 가 채운다.
 */
public class ScriptImportService {
    private static final Logger LOG = LoggerFactory.getLogger(ScriptImportService.class);

    private final ScriptImportRepository imports;
    private final ScriptUploadService uploads;
    private final CanonicalJson canonical;
    private final Clock clock;
    private final ScriptPlan plan;
    private final FailureReporter failures;
    private final Duration splitMax;
    /** 한 사람은 한 번에 하나다 — 같은 요청이 겹쳐 오면 뒤의 것이 앞의 결과를 재전송이나 중복으로 받는다. */
    private final AccountSlots slots = new AccountSlots(ScriptSplitRules.CONCURRENCY, 1);
    /** 나누기는 계산이라 가상 스레드에서 돌면 캐리어를 끝날 때까지 붙잡아 다른 요청이 밀린다. 따로 닫지 않아 배포 종료를 늦추지 않는다. */
    private final ExecutorService executor = Executors.newFixedThreadPool(ScriptSplitRules.CONCURRENCY,
            Thread.ofPlatform().daemon(true).name("script-split-", 0).factory());

    public ScriptImportService(ScriptImportRepository imports, ScriptUploadService uploads, CanonicalJson canonical, Clock clock,
            ScriptPlan plan, FailureReporter failures) {
        this(imports, uploads, canonical, clock, plan, failures, ScriptSplitRules.SPLIT_MAX);
    }

    /** @param splitMax 글 하나를 나누는 시간의 상한. 시험만 바꾼다 */
    ScriptImportService(ScriptImportRepository imports, ScriptUploadService uploads, CanonicalJson canonical, Clock clock,
            ScriptPlan plan, FailureReporter failures, Duration splitMax) {
        this.splitMax = splitMax;
        this.imports = imports;
        this.uploads = uploads;
        this.canonical = canonical;
        this.clock = clock;
        this.plan = plan;
        this.failures = failures;
    }

    /**
     * 매핑 없는 글자를 뺀다 — 저장·지문·같은 글 판정 전에. NUL 은 PDF 추출기(pdf.js·PDFBox)가 매핑 없는 글자로 내고 Postgres text 가
     * 담지 못한다(22021). U+F000 은 Hancom PDF 가 대응표를 비운 글리프(『』, 옛한글 자모 조각)에 적는 자리표다 — 운영 대본 203편 중
     * 2편에서 화면에 □로 남았다(SOMA-663).
     */
    static String unmapped(String text) {
        return text.replace("\u0000", "").replace("\uF000", "");
    }

    /** 나눠 저장한다. 나누기 자리를 {@link ScriptSplitRules#WAIT} 안에 못 얻으면 429 {@code script_upload_busy} 다. */
    public Ticket request(UUID userId, boolean guest, UUID requestId, Submission submission) {
        if (slots.enter(userId, 1, ScriptSplitRules.WAIT) == 0) {
            throw new ApiException(429, "script_upload_busy");
        }
        try {
            return importScript(userId, guest, requestId, submission);
        } finally {
            slots.leave(userId, 1);
        }
    }

    private Ticket importScript(UUID userId, boolean guest, UUID requestId, Submission submission) {
        ScriptUploadRepository.Upload upload = submission.uploadId() == null ? null
                : uploads.readyToSplit(userId, submission.uploadId(), requestId, submission.allowDuplicate());
        String title = submission.title() == null ? null : unmapped(submission.title());
        String rawText = unmapped(upload == null ? submission.rawText() : upload.rawText());
        String source = submission.source();
        InputCharset.requireNoStacking(title, rawText);
        if (ScriptRules.tooLong(rawText) || ScriptSplitRules.lineTooLong(rawText)) {
            throw new ApiException(422, "script_too_long");
        }
        String normalizedTitle = title == null || title.isBlank() ? null : title.strip();
        boolean sample = SampleScript.matches(rawText);
        // 동의는 「대본 글을 OpenAI 로 보낸다」에 대한 것이다. 예시 대본은 모델을 부르지 않으므로 동의 없이(게스트도) 간다 — 튜토리얼이 이 길로 돈다.
        if (!sample && !"granted".equals(imports.consent(userId))) {
            throw new ApiException(403, "script_split_consent_required");
        }
        boolean free = plan.freeLimited(userId);
        int scriptLimit = free ? Math.min(ScriptPlan.FREE_SCRIPTS, ScriptRules.scriptLimit(guest)) : ScriptRules.scriptLimit(guest);
        ScriptImportRepository.Limits limits = new ScriptImportRepository.Limits(scriptLimit, ScriptSplitRules.DAILY_IMPORTS);
        String fingerprint = fingerprint(normalizedTitle, rawText, source, submission.allowDuplicate(), submission.skipScriptCheck());
        ScriptImportRepository.Submission row = new ScriptImportRepository.Submission(normalizedTitle, ScriptText.hash(rawText), source,
                submission.allowDuplicate(), submission.skipScriptCheck(), submission.uploadId(), sample);
        Requested requested;
        try {
            requested = imports.start(userId, requestId, fingerprint, row, limits, clock.instant());
            if (requested.outcome() == ScriptImportRepository.Outcome.ACCEPTED) {
                ScriptSplit.Result split = sample ? new ScriptSplit.Result(SampleScript.draft(normalizedTitle, rawText, source), null)
                        : split(normalizedTitle, rawText, source, upload == null ? null : upload.fileName(), submission.skipScriptCheck());
                requested = imports.finish(userId, requestId, requested.importId(), fingerprint, row, split, limits, clock.instant());
            }
        } catch (ScriptRepository.OwnerNotActive closed) {
            throw new ApiException(403, "account_deactivated", closed);
        }
        return switch (requested.outcome()) {
            case FINGERPRINT_MISMATCH -> throw new ApiException(422, "request_fingerprint_mismatch");
            case OVER_SCRIPT_LIMIT -> throw free ? new ApiException(403, "free_script_limit") : new ApiException(422, "script_limit");
            case OVER_DAILY_LIMIT -> throw new ApiException(429, "script_split_daily_limit");
            case DUPLICATE -> new Ticket(null, requested.duplicateScriptId(), false);
            case REPLAYED -> new Ticket(imports.find(userId, requested.importId()), null, false);
            case ACCEPTED -> new Ticket(imports.find(userId, requested.importId()), null, true);
        };
    }

    /**
     * 규칙이 이 글에서 깨지거나 {@code splitMax} 를 넘으면 보고하고 나누지 못한 것으로 답한다 — 원본 파일로 넣었으면 그 파일이 남아 까닭을
     * 찾을 수 있다. 시간이 넘은 나누기는 인터럽트로 멈춘다(나누기 코드가 {@code StoppableText} 로 본다).
     */
    private ScriptSplit.Result split(String title, String rawText, String source, String fileName, boolean skipScriptCheck) {
        long started = System.nanoTime();
        ScriptSplit.Result split;
        Future<ScriptSplit.Result> splitting = executor.submit(() -> ScriptSplit.of(title, rawText, source, fileName, skipScriptCheck));
        try {
            split = splitting.get(splitMax.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException | TimeoutException broken) {
            failures.report(broken instanceof TimeoutException ? broken : broken.getCause(), new FailureContext("ScriptImportService.split"));
            split = new ScriptSplit.Result(null, ScriptImportFailure.FAILED);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("script split interrupted", interrupted);
        } finally {
            splitting.cancel(true);
        }
        LOG.info("script split characters={} lines={} failure={} took_ms={}", split.draft() == null ? "-" : split.draft().characterNames().size(),
                split.draft() == null ? "-" : split.draft().lines().size(), split.failure(), (System.nanoTime() - started) / 1_000_000);
        return split;
    }

    public ImportView find(UUID userId, UUID importId) {
        ImportView view = imports.find(userId, importId);
        if (view == null) {
            throw new ApiException(404, "import_not_found");
        }
        return view;
    }

    /** 요청 본문(제목·입력 경로·원문·두 플래그)의 지문. 같은 request_id 에 다른 글이 오면 422 다. */
    String fingerprint(String title, String rawText, String source, boolean allowDuplicate, boolean skipScriptCheck) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("source", source);
        payload.put("raw_text", rawText);
        payload.put("allow_duplicate", allowDuplicate);
        payload.put("skip_script_check", skipScriptCheck);
        return Hashing.sha256Hex(canonical.bytes(Map.of("kind", "script_import", "payload", payload)));
    }

    /**
     * 요청이 실어 온 것.
     *
     * @param allowDuplicate R2.7 「새로 넣기」 — 같은 글의 대본이 있어도 새로 나눈다
     * @param skipScriptCheck R2.8 「그래도 나누기」 — 산문처럼 보여도 대본 아님으로 거르지 않는다
     * @param uploadId 원본 파일로 넣으면 그 파일에서 뽑은 글을 쓴다({@code rawText} 는 {@code null})
     */
    public record Submission(String title, String rawText, String source, boolean allowDuplicate, boolean skipScriptCheck,
            UUID uploadId) {
    }

    /**
     * @param result 나눈 결과({@link #find} 와 같은 것). 중복이면 {@code null}
     * @param duplicateScriptId 같은 글인 기존 대본. 중복일 때만
     * @param accepted 이번에 새로 나눴으면 참(202), 재전송·중복이면 거짓(200)
     */
    public record Ticket(ImportView result, UUID duplicateScriptId, boolean accepted) {
    }
}
