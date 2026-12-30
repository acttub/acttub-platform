package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.account.consent.ReadingConsents;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 나누기 전 접수와 나눈 뒤 저장은 각각 사용자 행을 먼저 잠근다(CONTRACT §6-14).
 * 접수는 실패로 기록해 중간에 서버가 꺼져도 하루 한도에 세고, 저장 직전에 중복과 보유 한도를 다시 확인한다.
 */
@Service
class ScriptImports {
    private static final String KIND = com.acttub.actingapi.platform.schema.AiJobKind.SCRIPT_SPLIT.dbValue();
    private final TransactionTemplate transaction;
    private final Scripts scripts;
    private final ScriptUploads uploads;
    private final AiJobLedger ledger;
    private final ScriptImportJpaRepository requests;
    private final ScriptJpaRepository scriptRows;
    private final ScriptUploadJpaRepository uploadRows;
    private final ScriptCharacterJpaRepository characterRows;
    private final ScriptLineJpaRepository lineRows;
    private final AccountRowLock accountRows;
    private final ReadingConsents consents;

    ScriptImports(PlatformTransactionManager manager, Scripts scripts,
            ScriptUploads uploads, AiJobLedger ledger, ScriptImportJpaRepository requests, ScriptJpaRepository scriptRows,
            ScriptUploadJpaRepository uploadRows, ScriptCharacterJpaRepository characterRows, ScriptLineJpaRepository lineRows,
            AccountRowLock accountRows, ReadingConsents consents) {
        this.characterRows = characterRows;
        this.lineRows = lineRows;
        this.accountRows = accountRows;
        this.consents = consents;
        this.transaction = new TransactionTemplate(manager);
        this.scripts = scripts;
        this.uploads = uploads;
        this.ledger = ledger;
        this.requests = requests;
        this.scriptRows = scriptRows;
        this.uploadRows = uploadRows;
    }

    /**
     * @param allowDuplicate 같은 글의 대본을 보지 않는다(R2.7 「새로 넣기」)
     * @param skipScriptCheck 산문처럼 보여도 대본 아님으로 거르지 않는다(R2.8 「그래도 나누기」). 행에 남긴다
     * @param uploadId 원본 파일. 대본이 저장되면 그 대본에 연결한다. 글로 넣었으면 {@code null}
     * @param sample 예시 대본과 같은 글인가. 모델을 부르지 않으므로 하루 한도를 보지도 세지도 않고 성별도 묻지 않는다
     */
    record Submission(String title, String rawHash, String source, boolean allowDuplicate, boolean skipScriptCheck, UUID uploadId,
            boolean sample) {
    }

    /**
     * @param scripts 가질 수 있는 대본 수
     * @param daily 하루에 나눌 수 있는 글 수
     */
    record Limits(int scripts, int daily) {
    }

    /**
     * @param importId 만들었거나 먼저 만들어 둔 요청. 중복·거절이면 {@code null}
     * @param duplicateScriptId 같은 글인 기존 대본. 중복일 때만
     */
    record Requested(UUID importId, UUID duplicateScriptId, Outcome outcome) {
    }

    enum Outcome {
        ACCEPTED,
        REPLAYED,
        DUPLICATE,
        FINGERPRINT_MISMATCH,
        OVER_SCRIPT_LIMIT,
        OVER_DAILY_LIMIT
    }

    /**
     * @param status {@code succeeded}·{@code failed}. 접수만 하던 서버가 남긴 요청이면 {@code pending}·{@code running}
     * @param scriptId 성공했을 때 만든 대본. 아니면 {@code null}
     * @param failure 실패했을 때 그 이유. 아니면 {@code null}
     * @param percent 화면 진행률(0~100). 성공한 요청은 100
     */
    record ImportView(UUID id, String status, int doneLines, int totalLines, int percent, UUID scriptId, ScriptImportFailure failure) {
    }

    /**
     * @param characterIds {@code draft.characterNames()} 와 같은 자리의 배역
     * @param draft 저장된 배역과 줄. 제목과 원문은 싣지 않는다
     */
    record Cast(List<UUID> characterIds, ScriptDraft draft) {
    }

    String consent(UUID userId) {
        return consents.scriptSplit(userId);
    }

    Requested start(UUID userId, UUID requestId, String fingerprint, Submission submission, Limits limits, Instant now) {
        return transaction.execute(status -> {
            lockActive(userId);
            var replay = requests.byRequest(userId, requestId);
            if (replay.isPresent()) {
                return fingerprint.equals(replay.get().requestFingerprint().strip())
                        ? new Requested(replay.get().id(), null, Outcome.REPLAYED)
                        : new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
            }
            Requested refused = refused(userId, submission, limits);
            if (refused != null) return refused;
            Instant midnight = now.atZone(SEOUL).toLocalDate().atStartOfDay(SEOUL).toInstant();
            if (!submission.sample() && requests.splitsSince(userId, midnight) >= limits.daily()) {
                return new Requested(null, null, Outcome.OVER_DAILY_LIMIT);
            }
            // 옛 저장 API 로 같은 요청 번호를 이미 쓴 기기. 나눠도 저장할 수 없으니 요청을 만들기 전에 거른다
            if (scriptRows.byRequest(userId, requestId).filter(script -> !fingerprint.equals(script.requestFingerprint())).isPresent()) {
                return new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
            }
            UUID importId = UUID.randomUUID();
            requests.insert(importId, userId, requestId, fingerprint, submission.title(), submission.source(), submission.rawHash(),
                    ScriptImportFailure.FAILED.dbValue(), submission.skipScriptCheck(), submission.uploadId(), now);
            return new Requested(importId, null, Outcome.ACCEPTED);
        });
    }

    Requested finish(UUID userId, UUID requestId, UUID importId, String fingerprint, Submission submission,
            ScriptSplit.Result split, Limits limits, Instant now) {
        return transaction.execute(status -> {
            lockActive(userId);
            Requested refused = refused(userId, submission, limits);
            if (refused != null) return refused;
            if (split.failure() != null) {
                String failure = split.failure().dbValue();
                requests.finish(importId, null, null, failure, 0, now);
                if (submission.uploadId() != null && ScriptFileRules.KEPT_SPLIT_FAILURES.contains(split.failure())) {
                    uploads.recordFailure(submission.uploadId(), failure, now.plus(ScriptFileRules.FAILED_TTL), now);
                }
                return new Requested(importId, null, Outcome.ACCEPTED);
            }
            Scripts.Creation created = scripts.create(userId, requestId, fingerprint, split.draft(), limits.scripts());
            if (created.outcome() == Scripts.Outcome.OVER_LIMIT) {
                return new Requested(null, null, Outcome.OVER_SCRIPT_LIMIT);
            }
            if (created.outcome() == Scripts.Outcome.FINGERPRINT_MISMATCH) {
                return new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
            }
            UUID jobId = submission.sample() ? null : ledger.enqueue(userId, KIND, importId, requestId, fingerprint, now);
            requests.finish(importId, jobId, created.scriptId(), null, split.draft().lines().size(), now);
            // 원본 파일로 넣은 요청이면 그 파일을 대본에 잇고 뽑은 글을 비운다 — 글은 대본에 있고 원본은 대본과 함께 지워진다.
            uploadRows.linkToScript(importId, created.scriptId(), now);
            return new Requested(importId, null, Outcome.ACCEPTED);
        });
    }

    /** 이미 있는 대본 때문에 정해지는 답. 없으면 {@code null}. */
    private Requested refused(UUID userId, Submission submission, Limits limits) {
        if (!submission.allowDuplicate()) {
            List<UUID> duplicate = scriptRows.sameText(userId, submission.rawHash(), Limit.of(1));
            if (!duplicate.isEmpty()) {
                return new Requested(null, duplicate.getFirst(), Outcome.DUPLICATE);
            }
        }
        if (scriptRows.countOf(userId) >= limits.scripts()) {
            return new Requested(null, null, Outcome.OVER_SCRIPT_LIMIT);
        }
        return null;
    }

    ImportView find(UUID userId, UUID importId) {
        var row = requests.status(importId, userId);
        if (row == null) return null;
        UUID scriptId = row.scriptId();
        String failure = row.failure();
        String jobStatus = row.jobStatus();
        String status;
        if (scriptId != null) {
            status = "succeeded";
        } else if (failure != null || "failed".equals(jobStatus)) {
            // 장부만 닫힌 작업(계정 탈퇴·시도 소진)은 이유 없이 실패한 것으로 보인다.
            status = "failed";
            failure = failure == null ? ScriptImportFailure.FAILED.dbValue() : failure;
        } else {
            status = "running".equals(jobStatus) ? "running" : "pending";
        }
        return new ImportView(row.id(), status, row.doneLines(), row.totalLines(), scriptId == null ? 0 : 100,
                scriptId, failure == null ? null : failureOf(failure));
    }

    Cast cast(UUID jobId, UUID importId) {
        UUID scriptId = requests.activeScript(importId, jobId);
        if (scriptId == null) return null;
        List<ScriptCharacterJpaRepository.Cast> characters = characterRows.cast(scriptId);
        Map<UUID, Integer> order = new HashMap<>();
        for (int i = 0; i < characters.size(); i++) order.put(characters.get(i).id(), i);
        List<ScriptDraft.Line> lines = lineRows.content(scriptId).stream()
                .map(line -> new ScriptDraft.Line(line.ordinal(), line.kind().dbValue(), order.get(line.characterId()), line.text()))
                .toList();
        return new Cast(characters.stream().map(ScriptCharacterJpaRepository.Cast::id).toList(), new ScriptDraft("", "", "",
                characters.stream().map(ScriptCharacterJpaRepository.Cast::name).toList(), lines,
                characters.stream().map(row -> new CharacterTraits(row.gender(), row.ageBand())).toList(),
                characters.stream().map(row -> row.memberIds() == null ? List.<Integer>of()
                        : Arrays.stream(row.memberIds()).map(order::get).filter(Objects::nonNull).toList()).toList()));
    }

    void fillTraits(UUID jobId, UUID leaseToken, UUID userId, Map<UUID, CharacterTraits> found, Instant now) {
        transaction.executeWithoutResult(status -> {
            if (!accountRows.lockActive(userId)) {
                ledger.fail(jobId, leaseToken, "cancelled", now);
                return;
            }
            found.forEach((characterId, traits) -> characterRows.fillTraits(characterId, traits.gender(), traits.ageBand()));
            ledger.succeed(jobId, leaseToken, now);
        });
    }

    /** 대본 없이 남은 요청도 닫아 앱이 끝없이 기다리지 않게 한다. */
    void cancel(UUID jobId, UUID leaseToken, Instant now) {
        transaction.executeWithoutResult(status -> {
            requests.failOfJobs(List.of(jobId), now);
            ledger.fail(jobId, leaseToken, "cancelled", now);
        });
    }

    int sweepExpired(Instant now) {
        return transaction.execute(status -> {
            List<UUID> closed = ledger.failExhausted(KIND, now);
            if (closed.isEmpty()) return 0;
            return requests.failOfJobs(closed, now);
        });
    }

    private void lockActive(UUID userId) {
        if (!accountRows.lockActive(userId)) throw new Scripts.OwnerNotActive();
    }

    private static ScriptImportFailure failureOf(String value) {
        for (ScriptImportFailure failure : ScriptImportFailure.values()) {
            if (failure.dbValue().equals(value)) return failure;
        }
        throw new IllegalStateException("unknown script import failure: " + value);
    }
}
