package com.acttub.actingapi.reading.reading.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;
import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.account.consent.app.ReadingConsents;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptUploadRepository;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptDraft;
import com.acttub.actingapi.reading.reading.domain.script.ScriptFileRules;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplit;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 나누기 요청의 Postgres 구현 (V33 {@code script_imports}). 저장은 대본 등록처럼 {@code users} 행을 {@code FOR UPDATE} 로 잡은
 * 채 하므로 같은 회원의 요청이 겹쳐도 하루 한도·대본 수 한도가 정확하다(CONTRACT §6-14). 대본 저장은 {@link ScriptRepository}
 * 를 그대로 쓴다 — 저장 규칙이 두 벌이 되지 않게.
 *
 * <p>리딩의 표만 읽고 쓰는 문장은 Spring Data 저장소에 있다. 사람 행의 잠금은 auth 의 {@code AccountRowLock}, 동의는 consent 의
 * {@code ReadingConsents}, 성별을 물을 작업을 넣고 닫는 것은 {@code AiJobLedger} 가 한다. 리딩의 표와 다른 기능의 표를 한 문장에서
 * 읽는 문장(계정 상태를 보는 배역 읽기, 작업의 상태를 함께 읽는 조회)은 native SQL 로 둔다(apps/api/CONTRACT.md §5-9).
 */
@Repository
class PostgresScriptImportRepository implements ScriptImportRepository {
    private static final String KIND = com.acttub.actingapi.platform.schema.AiJobKind.SCRIPT_SPLIT.dbValue();
    private final EntityManager em;
    private final TransactionTemplate transaction;
    private final ScriptRepository scripts;
    private final ScriptUploadRepository uploads;
    private final AiJobLedger ledger;
    private final ScriptImportJpaRepository requests;
    private final ScriptJpaRepository scriptRows;
    private final ScriptUploadJpaRepository uploadRows;
    private final ScriptCharacterJpaRepository characterRows;
    private final ScriptLineJpaRepository lineRows;
    private final AccountRowLock accountRows;
    private final ReadingConsents consents;

    PostgresScriptImportRepository(EntityManager em, PlatformTransactionManager manager, ScriptRepository scripts,
            ScriptUploadRepository uploads, AiJobLedger ledger, ScriptImportJpaRepository requests, ScriptJpaRepository scriptRows,
            ScriptUploadJpaRepository uploadRows, ScriptCharacterJpaRepository characterRows, ScriptLineJpaRepository lineRows,
            AccountRowLock accountRows, ReadingConsents consents) {
        this.characterRows = characterRows;
        this.lineRows = lineRows;
        this.accountRows = accountRows;
        this.consents = consents;
        this.em = em;
        this.transaction = new TransactionTemplate(manager);
        this.scripts = scripts;
        this.uploads = uploads;
        this.ledger = ledger;
        this.requests = requests;
        this.scriptRows = scriptRows;
        this.uploadRows = uploadRows;
    }

    /**
     * 그 사용자의 {@code script_split} 현재 문서(한국어 행이 신원) 마지막 결정을 내는 SQL 식. 문서가 없거나 결정이 없으면 NULL 이다.
     * 대본 올리기가 자기 문장 안에서 행마다 읽는 자리(실패 원본 보관의 시작)에 쓴다. 나누기 접수가 묻는 동의는 consent 의
     * {@link ReadingConsents#scriptSplit} 이 같은 규칙으로 답한다 — 한쪽을 바꾸면 다른 쪽도 바꾼다({@code ScriptUploadConsentParityIT}).
     */
    static String splitDecision(String userColumn) {
        return """
                (CASE WHEN %s THEN 'granted' ELSE
                (SELECT c.action FROM user_consents c
                 WHERE c.user_id=%s
                   AND c.document_id=(SELECT d.id FROM consent_documents d WHERE d.type='script_split' AND d.locale='ko'
                                      ORDER BY d.published_at DESC,d.id DESC LIMIT 1)
                 ORDER BY c.occurred_at DESC,c.id DESC LIMIT 1) END)""".formatted(privacyCoversReading(userColumn), userColumn);
    }

    /** 개인정보 수집·이용 동의가 대본 리딩의 AI 처리(대본 나누기·고품질 목소리)를 품기 시작한 판. */
    static final int PRIVACY_COVERS_READING_FROM = 9;

    /**
     * 그 사용자가 개인정보 수집·이용 동의 v9 이상에 동의한 상태인지 내는 SQL 불 식. v9 부터 「대본 나누기」와 「대본 리딩
     * 고품질 목소리」를 그 동의에 합쳤으므로(SOMA-726), 이 식이 참이면 두 처리의 동의가 있는 것으로 본다. 판마다 그 판에 대한
     * 마지막 행위가 동의(granted)인지 본다 — 탈퇴 뒤 운영자가 남기는 철회는 동의로 치지 않는다.
     */
    static String privacyCoversReading(String userColumn) {
        return """
                EXISTS (SELECT 1 FROM consent_documents pd
                        WHERE pd.type='privacy'
                          AND (CASE WHEN pd.version ~ '^v[0-9]+$' THEN CAST(substring(pd.version FROM 2) AS integer) ELSE 0 END) >= %d
                          AND (SELECT pc.action FROM user_consents pc
                               WHERE pc.user_id=%s AND pc.document_id=pd.id
                               ORDER BY pc.occurred_at DESC,pc.id DESC LIMIT 1)='granted')""".formatted(PRIVACY_COVERS_READING_FROM, userColumn);
    }

    /**
     * 판과 상관없이 그 사용자의 가장 최근 {@code script_split} 결정을 내는 SQL 식. 보관 중인 실패 원본은 이것이 granted 가 아닐 때
     * (동의를 거뒀을 때) 지운다 — 새 판을 냈다고 아직 결정하지 않은 사람의 보관 원본까지 지우지 않게.
     */
    static String latestSplitDecision(String userColumn) {
        return """
                (CASE WHEN %s THEN 'granted' ELSE
                (SELECT c.action FROM user_consents c JOIN consent_documents d ON d.id=c.document_id
                 WHERE c.user_id=%s AND d.type='script_split'
                 ORDER BY c.occurred_at DESC,c.id DESC LIMIT 1) END)""".formatted(privacyCoversReading(userColumn), userColumn);
    }

    @Override
    public String consent(UUID userId) {
        return consents.scriptSplit(userId);
    }

    @Override
    public Requested start(UUID userId, UUID requestId, String fingerprint, Submission submission, Limits limits, Instant now) {
        return transaction.execute(status -> {
            lockActive(userId);
            var replay = requests.byRequest(userId, requestId);
            if (replay.isPresent()) {
                return fingerprint.equals(replay.get().getRequestFingerprint().strip())
                        ? new Requested(replay.get().getId(), null, Outcome.REPLAYED)
                        : new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
            }
            Requested refused = refused(userId, submission, limits);
            if (refused != null) return refused;
            Instant midnight = now.atZone(SEOUL).toLocalDate().atStartOfDay(SEOUL).toInstant();
            if (!submission.sample() && requests.splitsSince(userId, midnight) >= limits.daily()) {
                return new Requested(null, null, Outcome.OVER_DAILY_LIMIT);
            }
            // 옛 저장 API 로 같은 요청 번호를 이미 쓴 기기. 나눠도 저장할 수 없으니 요청을 만들기 전에 거른다
            if (scriptRows.byRequest(userId, requestId).filter(script -> !fingerprint.equals(script.getRequestFingerprint())).isPresent()) {
                return new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
            }
            UUID importId = UUID.randomUUID();
            requests.insert(importId, userId, requestId, fingerprint, submission.title(), submission.source(), submission.rawHash(),
                    ScriptImportFailure.FAILED.dbValue(), submission.skipScriptCheck(), submission.uploadId(), now);
            return new Requested(importId, null, Outcome.ACCEPTED);
        });
    }

    @Override
    public Requested finish(UUID userId, UUID requestId, UUID importId, String fingerprint, Submission submission,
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
            ScriptRepository.Creation created = scripts.create(userId, requestId, fingerprint, split.draft(), limits.scripts());
            if (created.outcome() == ScriptRepository.Outcome.OVER_LIMIT) {
                return new Requested(null, null, Outcome.OVER_SCRIPT_LIMIT);
            }
            if (created.outcome() == ScriptRepository.Outcome.FINGERPRINT_MISMATCH) {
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

    @Override
    public ImportView find(UUID userId, UUID importId) {
        var rows = list(em.createNativeQuery("""
                SELECT i.id,i.done_lines,i.total_lines,i.script_id,i.failure,j.status AS job_status
                FROM script_imports i LEFT JOIN ai_jobs j ON j.id=i.job_id
                WHERE i.id=:id AND i.user_id=:userId
                """, Tuple.class).setParameter("id", importId).setParameter("userId", userId));
        if (rows.isEmpty()) return null;
        Tuple row = rows.getFirst();
        UUID scriptId = row.get("script_id", UUID.class);
        String failure = row.get("failure", String.class);
        String jobStatus = row.get("job_status", String.class);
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
        return new ImportView(row.get("id", UUID.class), status, ((Number) row.get("done_lines")).intValue(),
                ((Number) row.get("total_lines")).intValue(), scriptId != null ? 100 : 0, scriptId, failure == null ? null : failureOf(failure));
    }

    @Override
    public Cast cast(UUID jobId, UUID importId) {
        var rows = list(em.createNativeQuery("""
                SELECT s.id FROM script_imports i
                JOIN scripts s ON s.id=i.script_id AND s.user_id=i.user_id
                JOIN users u ON u.id=i.user_id
                WHERE i.id=:id AND i.job_id=:job AND u.status='active'
                """, Tuple.class).setParameter("id", importId).setParameter("job", jobId));
        if (rows.isEmpty()) return null;
        UUID scriptId = rows.getFirst().get("id", UUID.class);
        List<ScriptCharacterJpaRepository.Cast> characters = characterRows.cast(scriptId);
        Map<UUID, Integer> order = new HashMap<>();
        for (int i = 0; i < characters.size(); i++) order.put(characters.get(i).getId(), i);
        List<ScriptDraft.Line> lines = lineRows.content(scriptId).stream()
                .map(line -> new ScriptDraft.Line(line.ordinal(), line.kind().dbValue(), order.get(line.characterId()), line.text()))
                .toList();
        return new Cast(characters.stream().map(ScriptCharacterJpaRepository.Cast::getId).toList(), new ScriptDraft("", "", "",
                characters.stream().map(ScriptCharacterJpaRepository.Cast::getName).toList(), lines,
                characters.stream().map(row -> new CharacterTraits(row.getGender(), row.getAgeBand())).toList(),
                characters.stream().map(row -> row.getMemberIds() == null ? List.<Integer>of()
                        : Arrays.stream(row.getMemberIds()).map(order::get).filter(Objects::nonNull).toList()).toList()));
    }

    @Override
    public void fillTraits(UUID jobId, UUID leaseToken, UUID userId, Map<UUID, CharacterTraits> found, Instant now) {
        transaction.executeWithoutResult(status -> {
            if (!accountRows.lockActive(userId)) {
                ledger.fail(jobId, leaseToken, "cancelled", now);
                return;
            }
            found.forEach((characterId, traits) -> characterRows.fillTraits(characterId, traits.gender(), traits.ageBand()));
            ledger.succeed(jobId, leaseToken, now);
        });
    }

    @Override
    public void cancel(UUID jobId, UUID leaseToken, Instant now) {
        transaction.executeWithoutResult(status -> {
            requests.failOfJobs(List.of(jobId), now);
            ledger.fail(jobId, leaseToken, "cancelled", now);
        });
    }

    @Override
    public int sweepExpired(Instant now) {
        return transaction.execute(status -> {
            List<UUID> closed = ledger.failExhausted(KIND, now);
            if (closed.isEmpty()) return 0;
            return requests.failOfJobs(closed, now);
        });
    }

    private void lockActive(UUID userId) {
        if (!accountRows.lockActive(userId)) throw new ScriptRepository.OwnerNotActive();
    }

    private static ScriptImportFailure failureOf(String value) {
        for (ScriptImportFailure failure : ScriptImportFailure.values()) {
            if (failure.dbValue().equals(value)) return failure;
        }
        throw new IllegalStateException("unknown script import failure: " + value);
    }
}
