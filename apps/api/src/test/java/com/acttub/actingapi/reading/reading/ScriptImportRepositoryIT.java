package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.schema.CharacterAgeBand;
import com.acttub.actingapi.platform.schema.CharacterGender;
import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Cast;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.ImportView;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Limits;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Outcome;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Requested;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository.Submission;
import com.acttub.actingapi.reading.reading.app.script.ScriptRepository;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptDraft;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplit;
import com.acttub.actingapi.reading.reading.domain.script.ScriptText;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 대본 나누기 요청 저장소가 내는 결과·잠금·경합·문장을 고정한다. HTTP 흐름과 모델 호출은 {@link ReadingImportIT} 가 본다. 여기서는 저장소
 * 한 번의 부름이 적는 칸 전체, 판정의 순서(재전송 → 같은 글 → 대본 수 → 하루 한도 → 저장한 대본의 요청 번호), 나누지 못한 요청이 남기는 것, 성별을 채우는 것과
 * 물을 것이 없는 작업을 닫는 것, 사람 행의 잠금과 겹친 저장, 요청 하나가 보내는 문장을 본다.
 */
class ScriptImportRepositoryIT extends ReadingRepositoryFixture {

    private static final String HASH = "a".repeat(64);
    private static final String FINGERPRINT = "f".repeat(64);
    private static final Duration LEASE = Duration.ofMinutes(5);
    private static final Limits LIMITS = new Limits(10, 5);

    @Autowired
    ScriptImportRepository imports;

    @Autowired
    AiJobLedger ledger;

    private UUID owner;

    @BeforeEach
    void setUp() {
        owner = member();
    }

    @Test
    @DisplayName("start·finish: 나눈 대본과 성별을 물을 작업을 함께 만들어 요청에 적는다 — 작업은 pending·시도 0 으로 요청을 가리키고, 요청은 대본과 작업을 가리키며 원문은 남기지 않는다. 원본 파일은 대본에 잇고 뽑은 글을 비운다")
    void saveCreatesTheScriptTheRequestAndTheJob() {
        UUID request = UUID.randomUUID();
        UUID upload = upload(owner, "scripts/a.pdf", "대본.pdf");
        jdbc.update("UPDATE script_uploads SET raw_text='뽑은 글' WHERE id=?", upload);

        Requested saved = save(owner, request, FINGERPRINT, new Submission("제목", HASH, "file", false, true, upload, false),
                split(), LIMITS, now.plusNanos(123_456_789));

        assertThat(saved.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(saved.duplicateScriptId()).isNull();
        UUID script = jdbc.queryForObject("SELECT id FROM scripts", UUID.class);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM script_imports WHERE id=?", saved.importId());
        assertThat(row).containsEntry("user_id", owner).containsEntry("request_id", request)
                .containsEntry("request_fingerprint", FINGERPRINT).containsEntry("title", "제목").containsEntry("source", "file")
                .containsEntry("raw_text", "").containsEntry("raw_hash", HASH).containsEntry("script_id", script)
                .containsEntry("failure", null).containsEntry("skip_script_check", true).containsEntry("upload_id", upload)
                .containsEntry("done_lines", 2).containsEntry("total_lines", 2);
        Instant stamp = now.plus(123_457, ChronoUnit.MICROS);
        assertThat(instant("SELECT created_at FROM script_imports")).isEqualTo(stamp);
        assertThat(instant("SELECT updated_at FROM script_imports")).isEqualTo(stamp);
        assertThat(jdbc.queryForMap("SELECT id,user_id,kind,target_id,request_id,request_fingerprint,status,attempt_count FROM ai_jobs"))
                .containsEntry("id", row.get("job_id")).containsEntry("user_id", owner).containsEntry("kind", "script_split")
                .containsEntry("target_id", saved.importId()).containsEntry("request_id", request)
                .containsEntry("request_fingerprint", FINGERPRINT).containsEntry("status", "pending")
                .containsEntry("attempt_count", 0);
        assertThat(jdbc.queryForMap("SELECT script_id,raw_text FROM script_uploads WHERE id=?", upload))
                .containsEntry("script_id", script).containsEntry("raw_text", null);
        assertThat(imports.find(owner, saved.importId())).isEqualTo(new ImportView(saved.importId(), "succeeded", 2, 2, 100, script, null));
    }

    @Test
    @DisplayName("start·finish: 예시 대본은 성별을 물을 작업을 만들지 않고 하루 한도에도 걸리거나 세지 않는다")
    void saveOfTheSampleHasNoJob() {
        Submission sample = new Submission("제목", HASH, "sample", false, false, null, true);
        Requested saved = save(owner, UUID.randomUUID(), FINGERPRINT, sample, split(), new Limits(10, 0), now);

        assertThat(saved.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(jdbc.queryForObject("SELECT job_id FROM script_imports", UUID.class)).isNull();
        assertThat(count("ai_jobs")).isZero();
        assertThat(imports.start(owner, UUID.randomUUID(), FINGERPRINT, text("b".repeat(64)), new Limits(10, 1), now).outcome())
                .isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    @DisplayName("finish: 나누지 못한 글은 까닭만 남긴다 — 대본도 작업도 없다. 원본 파일 탓(대본 아님·배역 없음·깨짐)이면 그 파일에도 남기고, 대본 한도는 파일에 적지 않는다")
    void saveOfAFailureRecordsTheReason() {
        UUID kept = upload(owner, "scripts/a.pdf", "대본.pdf");
        UUID dropped = upload(owner, "scripts/b.pdf", "긴 대본.pdf");
        Requested failed = save(owner, UUID.randomUUID(), FINGERPRINT, new Submission(null, HASH, "file", false, false, kept, false),
                new ScriptSplit.Result(null, ScriptImportFailure.NOT_SCRIPT), LIMITS, now);
        save(owner, UUID.randomUUID(), FINGERPRINT, new Submission(null, HASH, "file", false, false, dropped, false),
                new ScriptSplit.Result(null, ScriptImportFailure.SCRIPT_TOO_LONG), LIMITS, now);

        assertThat(failed.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(imports.find(owner, failed.importId()))
                .isEqualTo(new ImportView(failed.importId(), "failed", 0, 0, 0, null, ScriptImportFailure.NOT_SCRIPT));
        assertThat(count("scripts")).isZero();
        assertThat(count("ai_jobs")).isZero();
        assertThat(jdbc.queryForObject("SELECT failure FROM script_uploads WHERE id=?", String.class, kept)).isEqualTo("not_script");
        assertThat(jdbc.queryForObject("SELECT failure FROM script_uploads WHERE id=?", String.class, dropped)).isNull();
    }

    @Test
    @DisplayName("start: 같은 요청 id 는 지문이 같으면 REPLAYED 로 그 요청을, 다르면 FINGERPRINT_MISMATCH 를 낸다. 재전송은 다른 판정보다 먼저다. 같은 요청 id 로 저장된 다른 대본이 있어도 FINGERPRINT_MISMATCH 이고 요청을 만들지 않는다")
    void theSameRequestIsReplayed() {
        UUID request = UUID.randomUUID();
        Requested saved = save(owner, request, HASH, now);

        Requested replayed = new Requested(saved.importId(), null, Outcome.REPLAYED);
        assertThat(imports.start(owner, request, FINGERPRINT, text(HASH), new Limits(0, 0), now)).as("한도가 0 이어도 재전송이 먼저다").isEqualTo(replayed);
        assertThat(save(owner, request, FINGERPRINT, text(HASH), split(), new Limits(0, 0), now)).isEqualTo(replayed);
        Requested mismatch = new Requested(null, null, Outcome.FINGERPRINT_MISMATCH);
        assertThat(imports.start(owner, request, "e".repeat(64), text(HASH), LIMITS, now)).isEqualTo(mismatch);
        assertThat(save(owner, request, "e".repeat(64), text(HASH), split(), LIMITS, now)).isEqualTo(mismatch);

        UUID direct = UUID.randomUUID();
        UUID script = scriptWithHash(owner, "b".repeat(64), now);
        jdbc.update("UPDATE scripts SET request_id=? WHERE id=?", direct, script);
        assertThat(imports.start(owner, direct, FINGERPRINT, text("c".repeat(64)), LIMITS, now)).isEqualTo(mismatch);
        assertThat(count("script_imports")).isEqualTo(1);
        assertThat(count("ai_jobs")).isEqualTo(1);
    }

    @Test
    @DisplayName("start: 요청은 failed 로 생겨 바로 하루 한도에 센다 — 나누는 도중에 끝을 적지 못해도 센 것이 남고 앱이 기다리지 않는다")
    void aStartedSplitCounts() {
        Requested started = imports.start(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), new Limits(10, 1), now);

        assertThat(started.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(imports.find(owner, started.importId()))
                .isEqualTo(new ImportView(started.importId(), "failed", 0, 0, 0, null, ScriptImportFailure.FAILED));
        assertThat(imports.start(owner, UUID.randomUUID(), FINGERPRINT, text("b".repeat(64)), new Limits(10, 1), now).outcome())
                .isEqualTo(Outcome.OVER_DAILY_LIMIT);
    }

    @Test
    @DisplayName("finish: 나누는 사이 같은 글의 대본이 생겼거나 대본 수가 한도에 닿았으면 그 답을 내고 대본을 만들지 않는다. 요청은 failed 로 남는다")
    void finishLooksAgain() {
        UUID request = UUID.randomUUID();
        UUID started = imports.start(owner, request, FINGERPRINT, text(HASH), LIMITS, now).importId();
        UUID meanwhile = scriptWithHash(owner, HASH, now);

        assertThat(imports.finish(owner, request, started, FINGERPRINT, text(HASH), split(), LIMITS, now))
                .isEqualTo(new Requested(null, meanwhile, Outcome.DUPLICATE));
        assertThat(imports.finish(owner, request, started, FINGERPRINT, text("b".repeat(64)), split(), new Limits(1, 5), now))
                .isEqualTo(new Requested(null, null, Outcome.OVER_SCRIPT_LIMIT));
        assertThat(count("scripts")).isEqualTo(1);
        assertThat(count("ai_jobs")).isZero();
        assertThat(imports.find(owner, started).status()).isEqualTo("failed");
    }

    @Test
    @DisplayName("start: 같은 글의 내 대본이 있으면 DUPLICATE 로 가장 먼저 만든 대본을 낸다. 겹쳐 올리기를 허락하면 건너뛰고, 남의 대본은 보지 않는다")
    void theSameTextIsADuplicate() {
        scriptWithHash(owner, HASH, now.plusSeconds(10));
        UUID earlier = scriptWithHash(owner, HASH, now);
        Requested duplicate = new Requested(null, earlier, Outcome.DUPLICATE);

        assertThat(imports.start(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), LIMITS, now)).isEqualTo(duplicate);
        assertThat(save(owner, UUID.randomUUID(), HASH, now)).isEqualTo(duplicate);
        assertThat(imports.start(member(), UUID.randomUUID(), FINGERPRINT, text(HASH), LIMITS, now).outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(save(owner, UUID.randomUUID(), FINGERPRINT, new Submission(null, HASH, "paste", true, false, null, false),
                split(), LIMITS, now).outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    @DisplayName("start: 대본 수가 한도에 닿았으면 OVER_SCRIPT_LIMIT, 오늘(한국 자정부터) 나눈 글이 한도에 닿았으면 OVER_DAILY_LIMIT 이고 아무것도 넣지 않는다 — 나누지 못한 글도 세고, 대본을 지워도 센 것은 남는다")
    void theLimitsAreEnforced() {
        Instant seoulMidnight = Instant.parse("2026-11-24T15:00:00Z");
        save(owner, UUID.randomUUID(), "c".repeat(64), seoulMidnight.minusSeconds(1));
        save(owner, UUID.randomUUID(), "d".repeat(64), seoulMidnight);
        save(owner, UUID.randomUUID(), FINGERPRINT, text("e".repeat(64)), new ScriptSplit.Result(null, ScriptImportFailure.FAILED), LIMITS, now);

        Requested full = new Requested(null, null, Outcome.OVER_SCRIPT_LIMIT);
        assertThat(imports.start(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), new Limits(2, 5), now)).isEqualTo(full);
        assertThat(save(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), split(), new Limits(2, 5), now)).isEqualTo(full);
        jdbc.update("DELETE FROM scripts");
        Requested daily = new Requested(null, null, Outcome.OVER_DAILY_LIMIT);
        assertThat(imports.start(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), new Limits(10, 2), now)).isEqualTo(daily);
        assertThat(save(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), split(), new Limits(10, 2), now)).isEqualTo(daily);
        assertThat(count("script_imports")).isEqualTo(3);
        assertThat(count("scripts")).isZero();
        assertThat(save(owner, UUID.randomUUID(), FINGERPRINT, text(HASH), split(), new Limits(10, 3), now).outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    @DisplayName("find: 접수만 하던 서버가 남긴 요청은 작업의 상태를 낸다 — 기다리면 pending, 도는 중이면 running, 작업만 닫혔으면 failed 다. 남의 요청·없는 요청은 null 이다")
    void findReadsTheStatus() {
        UUID id = leftByTheOldServer(owner);

        assertThat(imports.find(owner, id)).isEqualTo(new ImportView(id, "pending", 0, 0, 0, null, null));
        assertThat(imports.find(member(), id)).isNull();
        assertThat(imports.find(owner, UUID.randomUUID())).isNull();

        jdbc.update("UPDATE ai_jobs SET status='running'");
        assertThat(imports.find(owner, id).status()).isEqualTo("running");
        jdbc.update("UPDATE ai_jobs SET status='failed'");
        assertThat(imports.find(owner, id)).as("작업만 닫혔다")
                .isEqualTo(new ImportView(id, "failed", 0, 0, 0, null, ScriptImportFailure.FAILED));
        jdbc.update("UPDATE script_imports SET failure='not_script'");
        assertThat(imports.find(owner, id).failure()).isEqualTo(ScriptImportFailure.NOT_SCRIPT);
    }

    @Test
    @DisplayName("cast·fillTraits: 저장된 배역과 줄을 배역 차례대로 내고, 답한 배역의 빈 칸만 채우고 작업을 성공으로 닫는다. 다른 작업·지운 대본·닫힌 계정은 null 이다")
    void theGendersAreFilled() {
        UUID id = save(owner, UUID.randomUUID(), HASH, now).importId();
        UUID token = UUID.randomUUID();
        AiJobLedger.Claimed job = ledger.claimNext("script_split", token, LEASE, now.plusSeconds(1), true);

        Cast cast = imports.cast(job.id(), id);
        assertThat(cast.characterIds()).isEqualTo(jdbc.queryForList("SELECT id FROM script_characters ORDER BY sort_order", UUID.class));
        assertThat(cast.draft().characterNames()).containsExactly("니나", "보리스");
        assertThat(cast.draft().lines()).containsExactly(new ScriptDraft.Line(1, "dialogue", 0, "안녕"), new ScriptDraft.Line(2, "dialogue", 1, "잘 가"));
        assertThat(cast.draft().characterTraits()).containsOnly(CharacterTraits.UNKNOWN);
        assertThat(imports.cast(UUID.randomUUID(), id)).as("다른 작업").isNull();

        jdbc.update("UPDATE script_characters SET age_band='adult' WHERE name='니나'");
        imports.fillTraits(job.id(), token, owner, Map.of(cast.characterIds().getFirst(),
                new CharacterTraits(CharacterGender.FEMALE, CharacterAgeBand.YOUNG)), now.plusSeconds(2));
        assertThat(jdbc.queryForList("SELECT concat_ws('|',name,coalesce(gender,'-'),coalesce(age_band,'-')) FROM script_characters ORDER BY sort_order", String.class))
                .containsExactly("니나|f|adult", "보리스|-|-");
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs", String.class)).isEqualTo("succeeded");

        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", owner);
        assertThat(imports.cast(job.id(), id)).as("닫힌 계정").isNull();
        jdbc.update("UPDATE users SET status='active' WHERE id=?", owner);
        jdbc.update("DELETE FROM scripts");
        assertThat(imports.cast(job.id(), id)).as("지운 대본").isNull();
    }

    @Test
    @DisplayName("fillTraits: 묻는 사이 계정이 닫혔으면 채우지 않고 작업만 취소로 닫는다")
    void aClosedAccountIsNotFilled() {
        save(owner, UUID.randomUUID(), HASH, now);
        UUID token = UUID.randomUUID();
        AiJobLedger.Claimed job = ledger.claimNext("script_split", token, LEASE, now.plusSeconds(1), true);
        UUID character = jdbc.queryForObject("SELECT id FROM script_characters WHERE name='니나'", UUID.class);
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", owner);

        imports.fillTraits(job.id(), token, owner, Map.of(character, new CharacterTraits(CharacterGender.FEMALE, null)), now);

        assertThat(jdbc.queryForObject("SELECT gender FROM script_characters WHERE id=?", String.class, character)).isNull();
        assertThat(jdbc.queryForMap("SELECT status,failure_reason FROM ai_jobs"))
                .containsEntry("status", "failed").containsEntry("failure_reason", "cancelled");
    }

    @Test
    @DisplayName("cancel: 작업을 취소로 닫는다. 대본 없이 남은 요청에는 failed 를 적고 원문을 비우고, 대본이 있는 요청은 그대로 둔다")
    void cancelClosesTheJob() {
        UUID left = leftByTheOldServer(owner);
        UUID done = save(owner, UUID.randomUUID(), HASH, now).importId();
        for (int i = 0; i < 2; i++) {
            UUID token = UUID.randomUUID();
            imports.cancel(ledger.claimNext("script_split", token, LEASE, now.plusSeconds(1), true).id(), token, now.plusSeconds(9));
        }

        assertThat(jdbc.queryForMap("SELECT failure,raw_text FROM script_imports WHERE id=?", left))
                .containsEntry("failure", "failed").containsEntry("raw_text", "");
        assertThat(instant("SELECT updated_at FROM script_imports WHERE id=?", left)).isEqualTo(now.plusSeconds(9));
        assertThat(imports.find(owner, done).status()).isEqualTo("succeeded");
        assertThat(jdbc.queryForList("SELECT failure_reason FROM ai_jobs", String.class)).containsExactly("cancelled", "cancelled");
    }

    @Test
    @DisplayName("sweepExpired: 임대가 지났고 시도를 다 쓴 작업을 닫고, 대본 없이 남은 요청에만 failed 를 적는다. 닫을 작업이 없으면 0 이다")
    void sweepExpiredClosesAbandonedRequests() {
        UUID left = leftByTheOldServer(owner);
        UUID done = save(owner, UUID.randomUUID(), HASH, now).importId();
        assertThat(imports.sweepExpired(now.plusSeconds(1))).isZero();

        jdbc.update("UPDATE ai_jobs SET status='running', attempt_count=?, lease_token=gen_random_uuid(), lease_expires_at=?",
                AiJobLedger.MAX_ATTEMPTS, utc(now.plusSeconds(60)));
        assertThat(imports.sweepExpired(now.plusSeconds(59))).as("임대가 남았다").isZero();
        assertThat(imports.sweepExpired(now.plusSeconds(61))).isEqualTo(1);

        assertThat(jdbc.queryForMap("SELECT failure,raw_text FROM script_imports WHERE id=?", left))
                .containsEntry("failure", "failed").containsEntry("raw_text", "");
        assertThat(instant("SELECT updated_at FROM script_imports WHERE id=?", left)).isEqualTo(now.plusSeconds(61));
        assertThat(imports.find(owner, done).status()).isEqualTo("succeeded");
        assertThat(jdbc.queryForList("SELECT status FROM ai_jobs", String.class)).containsExactly("failed", "failed");
    }

    @Test
    @DisplayName("start 와 finish 는 사람 행을 FOR UPDATE 로 잡고 활성인지 본다 — 바깥 연결이 그 행을 FOR KEY SHARE 로 잡고 있으면 그 뒤에서 기다리고, 활성이 아니면 OwnerNotActive 를 던지고 아무것도 넣지 않는다")
    void saveLocksTheOwner() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            run(probe, "SELECT 1 FROM users WHERE id=? FOR KEY SHARE", owner);
            Future<Requested> blocked = pool.submit(() -> save(owner, UUID.randomUUID(), HASH, now));
            String waiting = awaitWaiting("from users");
            probe.rollback();

            assertThat(waiting).startsWith("select").contains("for update");
            assertThat(blocked.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(Outcome.ACCEPTED);
        } finally {
            pool.shutdownNow();
        }
        UUID closed = member();
        UUID request = UUID.randomUUID();
        UUID started = imports.start(closed, request, FINGERPRINT, text(HASH), LIMITS, now).importId();
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", closed);
        assertThatThrownBy(() -> save(closed, UUID.randomUUID(), HASH, now)).isInstanceOf(ScriptRepository.OwnerNotActive.class);
        assertThatThrownBy(() -> imports.finish(closed, request, started, FINGERPRINT, text(HASH), split(), LIMITS, now))
                .isInstanceOf(ScriptRepository.OwnerNotActive.class);
        assertThat(count("script_imports")).isEqualTo(2);
        assertThat(count("scripts")).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 요청 id 의 저장 둘이 겹치면 뒤의 것이 사람 행에서 앞의 커밋을 기다렸다가 REPLAYED 로 같은 요청을 낸다. 같은 글의 다른 요청이면 DUPLICATE 다. 대본과 요청과 작업은 하나씩이다")
    void twoSavesAtOnce() throws Exception {
        UUID request = UUID.randomUUID();
        String hash = ScriptText.hash(split().draft().rawText());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch saved = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Future<Requested> first = pool.submit(() -> inTransaction(() -> {
                Requested mine = save(owner, request, hash, now);
                saved.countDown();
                await(release);
                return mine;
            }));
            await(saved);
            Future<Requested> replay = pool.submit(() -> save(owner, request, hash, now));
            assertThat(awaitWaiting("from users")).contains("for update");
            release.countDown();
            UUID importId = first.get(20, TimeUnit.SECONDS).importId();
            assertThat(replay.get(20, TimeUnit.SECONDS)).isEqualTo(new Requested(importId, null, Outcome.REPLAYED));
            assertThat(save(owner, UUID.randomUUID(), hash, now).outcome()).isEqualTo(Outcome.DUPLICATE);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("scripts")).isEqualTo(1);
        assertThat(count("script_imports")).isEqualTo(1);
        assertThat(count("ai_jobs")).isEqualTo(1);
    }

    @Test
    @DisplayName("요청 하나가 보내는 문장: 시작은 사람 잠금 뒤에 재전송·같은 글·대본 수·오늘 나눈 수·저장한 대본의 요청 번호를 보고 요청을 넣는다. 재전송은 잠금 뒤 하나, 상태 읽기는 하나다. 끝내기는 사람 잠금 뒤에 같은 글과 대본 수를 다시 본다")
    void eachRequestSendsTheseStatements() {
        UUID request = UUID.randomUUID();
        String imported = "select script_imports";

        assertThat(statementsOf(() -> imports.start(owner, request, FINGERPRINT, text(HASH), LIMITS, now)))
                .as("시작").containsExactly("select users for update", imported, "select scripts", "count scripts", "count script_imports", "select scripts",
                        "insert script_imports");
        UUID id = jdbc.queryForObject("SELECT id FROM script_imports", UUID.class);
        assertThat(statementsOf(() -> imports.finish(owner, request, id, FINGERPRINT, text(HASH), split(), LIMITS, now)))
                .as("끝내기").startsWith("select users for update", "select scripts", "count scripts")
                .contains("insert scripts", "insert ai_jobs", "update script_imports");
        assertThat(statementsOf(() -> imports.start(owner, request, FINGERPRINT, text(HASH), LIMITS, now)))
                .as("재전송").containsExactly("select users for update", imported);
        assertThat(statementsOf(() -> imports.find(owner, id))).as("상태 읽기").containsExactly(imported);
        assertThat(statementsOf(() -> imports.consent(owner))).containsExactly("select (표 없음)");
        UUID job = jdbc.queryForObject("SELECT id FROM ai_jobs", UUID.class);
        assertThat(statementsOf(() -> imports.cast(job, id))).as("성별을 물을 대본").hasSize(3);
    }

    private Requested save(UUID user, UUID request, String hash, Instant at) {
        return save(user, request, FINGERPRINT, text(hash), split(), LIMITS, at);
    }

    /** 나누기를 시작하고, 받아들여지면 그 결과를 적어 끝낸다. */
    private Requested save(UUID user, UUID request, String fingerprint, Submission submission, ScriptSplit.Result split, Limits limits,
            Instant at) {
        Requested started = imports.start(user, request, fingerprint, submission, limits, at);
        return started.outcome() != Outcome.ACCEPTED ? started
                : imports.finish(user, request, started.importId(), fingerprint, submission, split, limits, at);
    }

    private static Submission text(String hash) {
        return new Submission(null, hash, "paste", false, false, null, false);
    }

    /** 배역 둘, 대사 하나씩. */
    private static ScriptSplit.Result split() {
        return new ScriptSplit.Result(new ScriptDraft("제목", "원문", "paste", List.of("니나", "보리스"),
                List.of(new ScriptDraft.Line(1, "dialogue", 0, "안녕"), new ScriptDraft.Line(2, "dialogue", 1, "잘 가"))), null);
    }

    /** 접수만 하고 나누기를 뒤로 미루던 서버가 남긴 요청 — 작업은 있고 대본은 없다. */
    private UUID leftByTheOldServer(UUID user) {
        UUID id = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai_jobs(id,user_id,kind,target_id,request_id,request_fingerprint,status,created_at)
                VALUES (?,?,'script_split',?,?,repeat('a',64),'pending',?)
                """, job, user, id, UUID.randomUUID(), utc(now));
        jdbc.update("""
                INSERT INTO script_imports(id,user_id,request_id,request_fingerprint,source,raw_text,raw_hash,job_id)
                VALUES (?,?,?,repeat('a',64),'paste','남은 원문',repeat('9',64),?)
                """, id, user, UUID.randomUUID(), job);
        return id;
    }

    private UUID upload(UUID user, String objectKey, String fileName) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO script_uploads(id,user_id,object_key,file_name,byte_size,expires_at) VALUES (?,?,?,?,1,?)",
                id, user, objectKey, fileName, utc(now.plusSeconds(600)));
        return id;
    }

    private UUID scriptWithHash(UUID user, String hash, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint,created_at,updated_at)
                VALUES (?,?,'대본','원문',?,'paste',?,repeat('a',64),?,?)
                """, id, user, hash, UUID.randomUUID(), utc(createdAt), utc(createdAt));
        return id;
    }
}
