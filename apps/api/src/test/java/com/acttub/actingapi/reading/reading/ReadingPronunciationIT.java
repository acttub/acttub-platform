package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.reading.reading.app.PronunciationAudio;
import com.acttub.actingapi.reading.reading.app.PronunciationReportRepository;
import com.acttub.actingapi.reading.reading.app.PronunciationScorer;
import com.acttub.actingapi.reading.reading.app.PronunciationWorker;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Phone;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Word;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * reading.pronunciation(실험, SOMA-606) — 허용 사용자가 끝낸 회차를 조회하면 큐에 들고, 일꾼이 줄 녹음을 채점해 보고서로
 * 닫는 것을 HTTP 와 실제 Postgres 로 본다. 채점 서비스와 스토리지는 가짜다. 예약 일꾼은 한 시간에 한 번이라 테스트가 직접 돌린다.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    "PRON_REPORT_ENABLED=true",
    "PRON_SCORER_URL=http://pron.test",
    "PRON_REPORT_ALLOWED_USERS=" + ReadingPronunciationIT.OWNER + ", " + ReadingPronunciationIT.OTHER,
    "PRON_REPORT_MAX_ATTEMPTS=2",
    "PRON_REPORT_POLL_MS=3600000"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, ReadingPronunciationIT.Fakes.class})
class ReadingPronunciationIT {
    static final String OWNER = "11111111-1111-4111-8111-111111111111";
    static final String OTHER = "22222222-2222-4222-8222-222222222222";
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes {
        static final List<String> DOWNLOADED = new CopyOnWriteArrayList<>();
        static final List<String> SCORED = new CopyOnWriteArrayList<>();
        /** 줄은 모두 실패하지만 서비스는 살아 있다. */
        static volatile boolean failing;
        /** 서비스가 멈췄다. */
        static volatile boolean down;
        /** 이 글을 받으면 서비스가 멈춘다. */
        static volatile String downAt;

        @Bean
        @Primary
        PronunciationAudio fakePronunciationAudio() {
            return (key, destination) -> {
                DOWNLOADED.add(key);
                try {
                    Files.writeString(destination, "audio");
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            };
        }

        @Bean
        @Primary
        PronunciationScorer fakePronunciationScorer() {
            return new PronunciationScorer() {
                @Override
                public Scored score(java.nio.file.Path path, String contentType, String text) {
                    down |= text.equals(downAt);
                    if (failing || down) {
                        throw new IllegalStateException("pronunciation scorer returned 503");
                    }
                    SCORED.add(text);
                    Phone phone = new Phone("ㄷ", "ㄷ", 1.0, false, 0, 0, 100);
                    return new Scored(new ScoredLine(text, List.of(new Word(0, text, false, List.of(phone)))), modelVersion());
                }

                @Override
                public String modelVersion() {
                    if (down) {
                        throw new IllegalStateException("pronunciation scorer is down");
                    }
                    return "pron-fake";
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JwtService jwt;
    @Autowired
    MutableClock clock;
    @Autowired
    PronunciationWorker worker;
    @Autowired
    PronunciationReportRepository reports;

    private String bearer;
    private UUID session;
    private List<UUID> ninaLines;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                    VALUES (?,?,'v1',?,?,?,?)
                    """, UUID.randomUUID(), type, type + " 제목", type + " 본문", !"retention".equals(type), PUBLISHED);
        }
        clock.set(Instant.parse("2026-10-21T08:00:00Z"));
        Fakes.DOWNLOADED.clear();
        Fakes.SCORED.clear();
        Fakes.failing = false;
        Fakes.down = false;
        Fakes.downAt = null;
        member(UUID.fromString(OWNER));
        member(UUID.fromString(OTHER));
        bearer = bearer(UUID.fromString(OWNER));
        session = startSession(bearer);
    }

    @Test
    @DisplayName("reading.pronunciation: 끝나지 않은 회차는 not_ready, 끝낸 회차를 처음 조회하면 queued 로 한 번만 큐에 들고, "
            + "일꾼이 받아쓴 줄만 채점해 done 보고서를 낸다")
    void finishedSessionIsQueuedOnceAndScored() throws Exception {
        record(List.of("대사 1", "대사 3", "대사 5"));
        assertThat(json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200).path("status").stringValue(null))
                .isEqualTo("not_ready");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_pronunciation_reports", Integer.class)).isZero();

        complete();
        JsonNode queued = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(queued.path("status").stringValue(null)).isEqualTo("queued");
        assertThat(queued.path("report").isNull()).isTrue();
        json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_pronunciation_reports", Integer.class)).isEqualTo(1);

        assertThat(worker.runOnce()).isTrue();
        assertThat(worker.runOnce()).isFalse();
        assertThat(Fakes.SCORED).containsExactly("대사 1", "대사 3", "대사 5");
        assertThat(Fakes.DOWNLOADED).containsExactly("rec/" + ninaLines.get(0), "rec/" + ninaLines.get(1), "rec/" + ninaLines.get(2));

        JsonNode done = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(done.path("status").stringValue(null)).isEqualTo("done");
        assertThat(LenientJson.intValue(done.path("report").path("summary").path("linesUsed"))).isEqualTo(3);
        assertThat(done.path("report").path("lines").valueStream().map(line -> line.path("line_id").stringValue(null)))
                .as("보고서의 줄마다 대본의 그 줄 id 가 있다").containsExactlyElementsOf(ninaLines.stream().map(UUID::toString).toList());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT model_version, attempt_count, lease_token, failure FROM reading_pronunciation_reports");
        assertThat(row.get("model_version")).isEqualTo("pron-fake");
        assertThat(row.get("attempt_count")).isEqualTo(1);
        assertThat(row.get("lease_token")).isNull();
        assertThat(row.get("failure")).isNull();
    }

    @Test
    @DisplayName("reading.pronunciation: 받아쓴 글이 없는 줄만 있으면 채점하지 않고 skipped 로 닫는다")
    void withoutTranscriptsTheReportIsSkipped() throws Exception {
        record(java.util.Arrays.asList(null, " ", null));
        complete();
        json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);

        assertThat(worker.runOnce()).isTrue();

        assertThat(Fakes.SCORED).isEmpty();
        JsonNode skipped = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(skipped.path("status").stringValue(null)).isEqualTo("skipped");
        assertThat(skipped.path("report").path("skippedLines")).hasSize(3);
    }

    @Test
    @DisplayName("reading.pronunciation: 채점하던 중에 채점 서비스가 멈추면 시도를 쓰지 않고 다시 줄을 서고, 살아나면 남은 줄만 채점해 빠진 줄 없는 "
            + "보고서를 낸다")
    void aReportResumesWhereTheScorerWentDown() throws Exception {
        record(List.of("대사 1", "대사 3", "대사 5"));
        complete();
        json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        Fakes.downAt = "대사 3";

        assertThatThrownBy(worker::runOnce).isInstanceOf(IllegalStateException.class);

        assertThat(json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200).path("status").stringValue(null))
                .isEqualTo("queued");
        assertThat(jdbc.queryForMap("SELECT attempt_count, release_count FROM reading_pronunciation_reports"))
                .containsEntry("attempt_count", 0).containsEntry("release_count", 1);
        Fakes.down = false;
        Fakes.downAt = null;
        assertThat(worker.runOnce()).as("쉬는 동안은 집지 않는다").isFalse();
        clock.advance(Duration.ofSeconds(30));

        assertThat(worker.runOnce()).isTrue();

        assertThat(Fakes.SCORED).as("채점해 둔 줄은 다시 하지 않는다").containsExactly("대사 1", "대사 3", "대사 5");
        JsonNode done = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(done.path("status").stringValue(null)).isEqualTo("done");
        assertThat(LenientJson.intValue(done.path("report").path("summary").path("linesUsed"))).isEqualTo(3);
        assertThat(done.path("report").path("skippedLines")).isEmpty();
    }

    @Test
    @DisplayName("reading.pronunciation: 채점이 실패하면 시도가 남았을 때 queued 로 돌아가고, 마지막 시도면 failed 로 닫는다")
    void failuresAreRetriedThenClosed() throws Exception {
        record(List.of("대사 1", "대사 3", "대사 5"));
        complete();
        json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        Fakes.failing = true;

        assertThatThrownBy(worker::runOnce).isInstanceOf(IllegalStateException.class);
        Map<String, Object> retried = jdbc.queryForMap("SELECT status, failure, attempt_count FROM reading_pronunciation_reports");
        assertThat(retried.get("status")).isEqualTo("queued");
        assertThat(retried.get("failure")).isEqualTo("IllegalStateException");
        assertThat(retried.get("attempt_count")).isEqualTo(1);

        assertThatThrownBy(worker::runOnce).isInstanceOf(IllegalStateException.class);
        assertThat(json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200).path("status").stringValue(null))
                .isEqualTo("failed");
        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    @DisplayName("reading.pronunciation: 임대가 끝난 running 은 다른 일꾼이 다시 집고, 옛 임대로는 닫지 못하며, 시도를 다 쓰고 "
            + "임대가 끝나면 lease_expired 로 실패한다")
    void expiredLeasesAreReclaimedOrClosed() throws Exception {
        record(List.of("대사 1", "대사 3", "대사 5"));
        complete();
        json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        Instant now = clock.instant();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        var claimed = reports.claimNext(first, Duration.ofMinutes(1), 2, now);
        assertThat(claimed.sessionId()).isEqualTo(session);
        assertThat(claimed.attempt()).isEqualTo(1);
        assertThat(reports.claimNext(second, Duration.ofMinutes(1), 2, now.plusSeconds(30))).isNull();

        var again = reports.claimNext(second, Duration.ofMinutes(1), 2, now.plusSeconds(120));
        assertThat(again.reportId()).isEqualTo(claimed.reportId());
        assertThat(again.attempt()).isEqualTo(2);
        assertThat(reports.fail(claimed.reportId(), first, "late", true, now.plusSeconds(130))).isFalse();
        assertThat(reports.lines(session)).extracting(PronunciationReportRepository.LineSource::lineNo).containsExactly(1, 3, 5);

        assertThat(reports.claimNext(UUID.randomUUID(), Duration.ofMinutes(1), 2, now.plusSeconds(600))).isNull();
        Map<String, Object> row = jdbc.queryForMap("SELECT status, failure FROM reading_pronunciation_reports");
        assertThat(row.get("status")).isEqualTo("failed");
        assertThat(row.get("failure")).isEqualTo("lease_expired");
    }

    @Test
    @DisplayName("reading.pronunciation: 채점 중이면 일꾼이 적은 진행을 {done, total} 로 내고, 기다리거나 끝났으면 null 이다. "
            + "다시 집으면 앞 시도의 진행은 비고, 임대를 잃은 일꾼은 진행을 적지 못한다(SOMA-1171)")
    void runningReportShowsProgress() throws Exception {
        record(List.of("대사 1", "대사 3", "대사 5"));
        complete();
        JsonNode queued = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(queued.has("progress")).isTrue();
        assertThat(queued.path("progress").isNull()).isTrue();
        Instant now = clock.instant();
        UUID token = UUID.randomUUID();
        var claimed = reports.claimNext(token, Duration.ofMinutes(1), 3, now);

        assertThat(json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200).path("progress").isNull())
                .as("집었지만 아직 적지 않았다").isTrue();
        assertThat(reports.progress(claimed.reportId(), token, 1, 3)).isTrue();
        assertThat(reports.progress(claimed.reportId(), UUID.randomUUID(), 2, 3)).isFalse();
        JsonNode running = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(running.path("status").stringValue(null)).isEqualTo("running");
        assertThat(LenientJson.intValue(running.path("progress").path("done"))).isEqualTo(1);
        assertThat(LenientJson.intValue(running.path("progress").path("total"))).isEqualTo(3);

        reports.claimNext(UUID.randomUUID(), Duration.ofMinutes(1), 3, now.plusSeconds(120));
        assertThat(json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200).path("progress").isNull())
                .as("임대가 끝나 다시 집었다").isTrue();

        jdbc.update("UPDATE reading_pronunciation_reports SET status='queued', lease_token=NULL, lease_until=NULL, attempt_count=0");
        assertThat(worker.runOnce()).isTrue();
        JsonNode done = json(get("/v2/reading/sessions/{id}/pronunciation", session), bearer, 200);
        assertThat(done.path("status").stringValue(null)).isEqualTo("done");
        assertThat(done.path("progress").isNull()).isTrue();
        assertThat(jdbc.queryForMap("SELECT progress_done, progress_total FROM reading_pronunciation_reports"))
                .containsEntry("progress_done", 3).containsEntry("progress_total", 3);
    }

    @Test
    @DisplayName("reading.pronunciation: 허용 목록 밖이면 404 pronunciation_not_available, 남의 회차는 404 session_not_found")
    void accessIsLimited() throws Exception {
        complete();
        UUID stranger = UUID.randomUUID();
        member(stranger);

        assertThat(perform(get("/v2/reading/sessions/{id}/pronunciation", session), bearer(stranger), 404).getContentAsString())
                .contains("pronunciation_not_available");
        assertThat(perform(get("/v2/reading/sessions/{id}/pronunciation", session), bearer(UUID.fromString(OTHER)), 404)
                .getContentAsString()).contains("session_not_found");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_pronunciation_reports", Integer.class)).isZero();
    }

    private void complete() {
        jdbc.update("UPDATE reading_sessions SET status='completed', ended_at=now(), current_line_id=NULL WHERE id=?", session);
    }

    private void record(List<String> transcripts) {
        for (int index = 0; index < ninaLines.size(); index++) {
            UUID line = ninaLines.get(index);
            String transcript = transcripts.get(index);
            jdbc.update("""
                    INSERT INTO reading_recordings(id,user_id,reading_session_id,line_id,request_id,attempt_no,object_key,
                                                   content_type,byte_size,duration_ms,transcript,transcript_source)
                    VALUES (?,?,?,?,?,1,?,'audio/mp4',20000,1500,?,?)
                    """, UUID.randomUUID(), UUID.fromString(OWNER), session, line, UUID.randomUUID(), "rec/" + line,
                    transcript, transcript == null ? "none" : "stt");
        }
    }

    /** 배역 둘, 대사 여섯(니나·트레플레프 번갈아). 니나를 읽는 회차를 대본 전체 구간으로 시작한다. */
    private UUID startSession(String authorization) throws Exception {
        ObjectNode body = mapper.createObjectNode();
        body.put("request_id", UUID.randomUUID().toString());
        body.put("title", "갈매기");
        body.put("source", "paste");
        body.put("raw_text", "원문");
        ArrayNode characters = body.putArray("characters");
        for (String name : List.of("니나", "트레플레프")) {
            characters.addObject().put("name", name);
        }
        ArrayNode lines = body.putArray("lines");
        for (int index = 0; index < 6; index++) {
            lines.addObject().put("ordinal", index + 1).put("kind", "dialogue").put("character_index", index % 2)
                    .put("text", "대사 " + (index + 1));
        }
        JsonNode saved = json(post("/v2/reading/scripts").content(body.toString()), authorization, 201);
        List<UUID> all = new ArrayList<>();
        for (JsonNode line : saved.path("lines")) {
            all.add(UUID.fromString(line.path("id").stringValue(null)));
        }
        ninaLines = List.of(all.get(0), all.get(2), all.get(4));
        UUID scriptId = UUID.fromString(saved.path("id").stringValue(null));
        String nina = saved.path("characters").get(0).path("id").stringValue(null);

        ObjectNode start = mapper.createObjectNode();
        start.put("request_id", UUID.randomUUID().toString());
        start.putArray("my_character_ids").add(nina);
        start.put("mode", "read");
        start.put("start_line_id", all.getFirst().toString());
        start.put("end_line_id", all.getLast().toString());
        start.put("advance", "silence");
        start.put("record", true);
        JsonNode started = json(post("/v2/reading/scripts/{id}/sessions", scriptId).content(start.toString()),
                authorization, 201);
        return UUID.fromString(started.path("id").stringValue(null));
    }

    private void member(UUID id) {
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwt.issueAccessToken(userId).value();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, String authorization, int status) throws Exception {
        String body = perform(request, authorization, status).getContentAsString();
        return body.isEmpty() ? mapper.nullNode() : mapper.readTree(body);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String authorization, int status)
            throws Exception {
        MockHttpServletResponse response = mvc.perform(request
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON))
                .andReturn()
                .getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response;
    }
}
