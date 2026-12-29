package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.reading.reading.app.script.ScriptUploadRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptUploadRepository.Reserved;
import com.acttub.actingapi.reading.reading.app.script.ScriptUploadRepository.Upload;
import com.acttub.actingapi.reading.reading.domain.script.ScriptFileRules;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 대본 원본 파일 장부가 내는 결과·잠금·문장을 고정한다. 올리기에서 나누기·정리까지의 흐름과 실패 보관, 미연결 정리는
 * {@link ReadingUploadIT} 가 본다. 여기서는 그 테스트가 밟지 않는 시각의 정밀도, 연결된 원본의 글과 요청 id 를 고르는 규칙,
 * 하루에 받을 자리와 오래 두는 실패 원본의 한도, 같은 객체 키, 행 잠금의 세기, 포트 메서드마다 나가는 문장을 본다.
 */
class ScriptUploadRepositoryIT extends ReadingRepositoryFixture {

    @Autowired
    ScriptUploadRepository uploads;

    private UUID owner;

    @BeforeEach
    void setUp() {
        owner = member();
    }

    @Test
    @DisplayName("reserve: 넘긴 값을 적고 시각을 마이크로초로 반올림한다. 글·대본·실패·보관 시한은 비어 있다. find 는 그 행을 연결 전 모양으로 낸다")
    void reserveWritesTheRowAndFindReadsIt() {
        UUID upload = UUID.randomUUID();

        uploads.reserve(owner, upload, "scripts/a.pdf", "대본.pdf", 1234L, now.plusSeconds(600).plusNanos(123_456_789),
                now.plusNanos(987_654_321));

        assertThat(jdbc.queryForMap("SELECT * FROM script_uploads WHERE id=?", upload))
                .containsEntry("user_id", owner).containsEntry("object_key", "scripts/a.pdf")
                .containsEntry("file_name", "대본.pdf").containsEntry("byte_size", 1234L)
                .containsEntry("raw_text", null).containsEntry("script_id", null).containsEntry("failure", null)
                .containsEntry("kept_until", null);
        assertThat(instant("SELECT expires_at FROM script_uploads WHERE id=?", upload))
                .isEqualTo(now.plusSeconds(600).plus(123_457, ChronoUnit.MICROS));
        assertThat(instant("SELECT created_at FROM script_uploads WHERE id=?", upload))
                .isEqualTo(now.plus(987_654, ChronoUnit.MICROS));
        assertThat(instant("SELECT updated_at FROM script_uploads WHERE id=?", upload))
                .isEqualTo(now.plus(987_654, ChronoUnit.MICROS));
        assertThat(uploads.find(owner, upload)).isEqualTo(new Upload(upload, "scripts/a.pdf", "대본.pdf", 1234L, null, null, false, null));
    }

    @Test
    @DisplayName("reserve: 파일 이름이 없어도 된다. 같은 객체 키를 다시 넣으면 DataIntegrityViolationException 이고 행은 하나다")
    void reserveRefusesTheSameObjectKey() {
        uploads.reserve(owner, UUID.randomUUID(), "scripts/a.pdf", null, 1L, now.plusSeconds(600), now);

        assertThatThrownBy(() -> uploads.reserve(owner, UUID.randomUUID(), "scripts/a.pdf", null, 1L, now.plusSeconds(600), now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(count("script_uploads")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT file_name FROM script_uploads", String.class)).isNull();
    }

    @Test
    @DisplayName("reserve: 24시간 안에 받은 자리가 한도면 OVER_LIMIT, 닫힌 계정이면 INACTIVE 이고 행을 넣지 않는다. 하루가 지난 자리와 남의 자리는 세지 않는다")
    void reserveStopsAtTheDailyLimit() {
        reserve(owner, now.minus(1, ChronoUnit.DAYS));
        reserve(member(), now);
        for (int i = 0; i < ScriptFileRules.DAILY_UPLOADS; i++) {
            assertThat(reserve(owner, now)).isEqualTo(Reserved.YES);
        }

        assertThat(reserve(owner, now)).isEqualTo(Reserved.OVER_LIMIT);
        assertThat(count("script_uploads")).isEqualTo(ScriptFileRules.DAILY_UPLOADS + 2);
        assertThat(reserve(owner, now.plus(1, ChronoUnit.DAYS))).isEqualTo(Reserved.YES);
        UUID closed = member();
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", closed);
        assertThat(reserve(closed, now)).isEqualTo(Reserved.INACTIVE);
    }

    @Test
    @DisplayName("recordFailure: 동의한 사람의 실패 원본도 정한 수까지만 오래 둔다. 넘은 것과 시한을 주지 않은 것은 이유만 남는다")
    void recordFailureKeepsOnlySome() {
        // 다른 시험이 남긴 더 새로운 문서가 있으면 아래의 동의가 지금 문서의 것이 아니게 된다.
        jdbc.execute("TRUNCATE TABLE consent_documents CASCADE");
        UUID document = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                VALUES (?,'script_split','v1','ko','제목','본문',false,?)
                """, document, utc(now.minusSeconds(60)));
        jdbc.update("INSERT INTO user_consents(id,user_id,document_id,action,occurred_at) VALUES (?,?,?,'granted',?)",
                UUID.randomUUID(), owner, document, utc(now));
        for (int i = 0; i <= ScriptFileRules.FAILED_KEPT; i++) {
            UUID upload = UUID.randomUUID();
            uploads.reserve(owner, upload, "scripts/" + upload, null, 1L, now.plusSeconds(600), now);
            uploads.recordFailure(upload, "script_too_long", null, now);
            uploads.recordFailure(upload, "no_text", now.plusSeconds(60), now);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM script_uploads WHERE failure='no_text'", Integer.class))
                .isEqualTo(ScriptFileRules.FAILED_KEPT + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM script_uploads WHERE kept_until IS NOT NULL", Integer.class))
                .isEqualTo(ScriptFileRules.FAILED_KEPT);
    }

    private Reserved reserve(UUID user, java.time.Instant at) {
        UUID upload = UUID.randomUUID();
        return uploads.reserve(user, upload, "scripts/" + upload, null, 1L, at.plusSeconds(600), at);
    }

    @Test
    @DisplayName("find: 없는 id 와 남의 원본은 null 이다")
    void findHidesMissingAndOthersRows() {
        UUID upload = UUID.randomUUID();
        uploads.reserve(owner, upload, "scripts/a.pdf", null, 1L, now.plusSeconds(600), now);

        assertThat(uploads.find(member(), upload)).isNull();
        assertThat(uploads.find(owner, UUID.randomUUID())).isNull();
    }

    @Test
    @DisplayName("find: 연결 전에는 원본 행의 글을, 연결 뒤에는 대본의 원문을 낸다. 연결한 요청 id 는 그 대본으로 이어진 나누기 요청 가운데 가장 먼저 만든 것이다")
    void findReadsTheLinkedScriptsTextAndRequest() {
        UUID upload = UUID.randomUUID();
        uploads.reserve(owner, upload, "scripts/a.pdf", null, 1L, now.plusSeconds(600), now);
        uploads.saveText(upload, "뽑은 글", now);
        assertThat(uploads.find(owner, upload)).isEqualTo(new Upload(upload, "scripts/a.pdf", null, 1L, "뽑은 글", null, false, null));

        UUID script = script(owner);
        UUID otherScript = script(owner);
        UUID later = scriptImport(owner, upload, script, now.plusSeconds(2));
        UUID earlier = scriptImport(owner, upload, script, now.plusSeconds(1));
        scriptImport(owner, upload, otherScript, now);
        scriptImport(owner, upload, null, now.minusSeconds(5));
        jdbc.update("UPDATE script_uploads SET script_id=?, raw_text=NULL WHERE id=?", script, upload);

        assertThat(uploads.find(owner, upload)).isEqualTo(new Upload(upload, "scripts/a.pdf", null, 1L, "원문", null, true,
                jdbc.queryForObject("SELECT request_id FROM script_imports WHERE id=?", UUID.class, earlier)));
        assertThat(later).isNotEqualTo(earlier);
    }

    @Test
    @DisplayName("saveText: 글과 고친 시각을 적는다. 다른 행은 그대로다")
    void saveTextWritesOneRow() {
        UUID upload = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        uploads.reserve(owner, upload, "scripts/a.pdf", null, 1L, now.plusSeconds(600), now);
        uploads.reserve(owner, other, "scripts/b.pdf", null, 1L, now.plusSeconds(600), now);
        uploads.saveText(upload, "뽑은 글", now.plusSeconds(30).plusNanos(1_500));

        assertThat(jdbc.queryForObject("SELECT raw_text FROM script_uploads WHERE id=?", String.class, upload)).isEqualTo("뽑은 글");
        assertThat(instant("SELECT updated_at FROM script_uploads WHERE id=?", upload))
                .isEqualTo(now.plusSeconds(30).plus(2, ChronoUnit.MICROS));
        assertThat(jdbc.queryForObject("SELECT raw_text FROM script_uploads WHERE id=?", String.class, other)).isNull();
    }

    @Test
    @DisplayName("saveText 의 잠금은 FOR NO KEY UPDATE 세기다 — 바깥 연결의 FOR KEY SHARE 는 막지 않고 FOR SHARE 뒤에서는 기다린다")
    void saveTextLocksLikeAnUpdateOfANonKeyColumn() throws Exception {
        UUID upload = UUID.randomUUID();
        uploads.reserve(owner, upload, "scripts/a.pdf", null, 1L, now.plusSeconds(600), now);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            run(probe, "SELECT 1 FROM script_uploads WHERE id=? FOR KEY SHARE", upload);
            pool.submit(() -> uploads.saveText(upload, "하나", now)).get(20, TimeUnit.SECONDS);
            probe.rollback();

            run(probe, "SELECT 1 FROM script_uploads WHERE id=? FOR SHARE", upload);
            Future<?> blocked = pool.submit(() -> uploads.saveText(upload, "둘", now));
            String waiting = awaitWaiting("script_uploads");
            probe.rollback();

            assertThat(waiting).startsWith("update script_uploads");
            blocked.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT raw_text FROM script_uploads", String.class)).isEqualTo("둘");
    }

    @Test
    @DisplayName("포트 메서드마다 나가는 문장: 자리 잡기는 사람 잠금·24시간 안의 수·INSERT, 읽기는 SELECT 하나, 글 두기와 실패 남기기는 UPDATE 하나다")
    void eachPortMethodSendsTheseStatements() {
        UUID upload = UUID.randomUUID();

        assertThat(statementsOf(() -> uploads.reserve(owner, upload, "scripts/a.pdf", null, 1L, now.plusSeconds(600), now)))
                .containsExactly("select users for update", "count script_uploads", "insert script_uploads");
        assertThat(statementsOf(() -> uploads.find(owner, upload))).containsExactly("select script_uploads");
        assertThat(statementsOf(() -> uploads.find(owner, UUID.randomUUID()))).containsExactly("select script_uploads");
        assertThat(statementsOf(() -> uploads.saveText(upload, "글", now))).containsExactly("update script_uploads");
        assertThat(statementsOf(() -> uploads.recordFailure(upload, "failed", now.plusSeconds(60), now)))
                .containsExactly("update script_uploads");
    }

    private UUID scriptImport(UUID user, UUID upload, UUID script, java.time.Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO script_imports(id,user_id,request_id,request_fingerprint,source,raw_text,raw_hash,script_id,upload_id,
                                           created_at,updated_at)
                VALUES (?,?,?,repeat('f',64),'file','',repeat('h',64),?,?,?,?)
                """, id, user, UUID.randomUUID(), script, upload, utc(createdAt), utc(createdAt));
        return id;
    }
}
