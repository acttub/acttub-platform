package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.integration.llm.GeneratedText;
import com.acttub.actingapi.integration.llm.GenerationOptions;
import com.acttub.actingapi.integration.llm.OpenAiStatusException;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.integration.llm.TokenUsage;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.reading.reading.app.script.CastTraitsWorker;
import com.acttub.actingapi.reading.reading.app.script.ScriptImportRepository;
import com.acttub.actingapi.reading.reading.domain.script.SampleScript;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;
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
import com.acttub.actingapi.support.RecordingFailureReporter;

/**
 * reading.script 「나누기 작업」을 HTTP·실제 Postgres·{@code ai_jobs} 장부로 본다. 나누기는 접수 응답 안에서 끝나고, 배역의 성별을 묻는 모델만 가짜다 — 지시문과 입력을 기록하고
 * 기본으로 모른다고 답하며, 테스트가 답을 주거나 실패하게 한다.
 */
@SpringBootTest(properties = {"JWT_SECRET=test-secret"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, RecordingFailureReporter.Fixture.class, ReadingImportIT.Model.class})
class ReadingImportIT {
    private static final Instant NOW = Instant.parse("2026-10-06T03:00:00Z");
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final String PROSE = """
            비는 새벽부터 내렸다. 골목 끝 가게의 셔터는 반쯤 내려가 있었고, 그 틈으로 노란 불빛이 새어 나왔다.
            그는 우산을 접지 않은 채 한참을 서 있었다.
            셔터가 조금 더 올라갔다. 안에서 누군가 그를 불렀다.""";
    private static final AtomicInteger ADDRESSES = new AtomicInteger();

    @TestConfiguration
    static class Model {
        static final List<Call> CALLS = new CopyOnWriteArrayList<>();
        static volatile Function<Call, String> answer = Model::unknown;

        record Call(String instructions, String input) {
        }

        /** 성별을 하나도 모르는 답. */
        static String unknown(Call call) {
            return "";
        }

        @Bean @Primary TextGenerator stubTextGenerator() {
            return new TextGenerator() {
                @Override public GeneratedText generate(String instructions, String input) {
                    return generate(instructions, input, null);
                }

                @Override public GeneratedText generate(String instructions, String input, GenerationOptions options) {
                    Call call = new Call(instructions, input);
                    CALLS.add(call);
                    return new GeneratedText(answer.apply(call), new TokenUsage(10, 20, 30), options == null ? "" : options.model());
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired MutableClock clock;
    @Autowired CastTraitsWorker worker;
    @Autowired AiJobLedger ledger;
    @Autowired RecordingFailureReporter failures;
    @Autowired ScriptImportRepository imports;

    private final Map<String, UUID> documents = new LinkedHashMap<>();
    private UUID member;
    private String bearer;

    /** 성별을 다시 묻기 전의 쉼. 실제로 자지 않고 길이만 적는다(재시도 테스트가 1·2초를 쉬지 않게). */
    private final List<Duration> pauses = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        worker.pausingWith(pauses::add);
        clock.set(NOW);
        Model.CALLS.clear();
        Model.answer = Model::unknown;
        failures.clear();
        jdbc.execute("TRUNCATE TABLE users,consent_documents,ai_jobs RESTART IDENTITY CASCADE");
        documents.clear();
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention", "cloud_voice", "script_split")) {
            UUID id = UUID.randomUUID();
            documents.put(type, id);
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                    VALUES (?,?,'v1','ko',?,?,?,?)
                    """, id, type, type + " 제목", type + " 본문", List.of("terms", "privacy", "ai_analysis").contains(type), PUBLISHED);
        }
        member = member();
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
    }

    @Test
    @DisplayName("reading.script 나누기: 글을 받아 나눠 저장하고 202 로 결과를 바로 준다 — succeeded 와 script_id. 상태 조회도 같은 값이고, 배역은 대사 많은 순, 대사 글은 머리를 뗀 원문")
    void splitsAColonScriptWithinTheRequest() throws Exception {
        String text = """
                갈매기

                (호숫가의 무대.)

                니나: 저는 갈매기예요.
                트레플레프: 아니, 당신은 배우예요.
                니나: 아니에요.
                제2막
                트레플레프: (한참 보다가) 그래요.
                니나: 가요.
                """;
        JsonNode ticket = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), "갈매기", text, "paste")), 202);
        String importId = ticket.path("import_id").stringValue(null);
        assertThat(ticket.path("duplicate_script_id").isNull()).isTrue();

        assertThat(ticket.path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(ticket.path("failure").isNull()).isTrue();
        assertThat(Model.CALLS).as("나누기는 모델을 부르지 않는다").isEmpty();

        JsonNode done = json(get("/v2/reading/imports/{id}", importId), 200);
        assertThat(done.path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(LenientJson.intValue(done.path("progress").path("done_lines"))).isEqualTo(7);
        assertThat(LenientJson.intValue(done.path("progress").path("total_lines"))).isEqualTo(7);
        assertThat(LenientJson.intValue(done.path("progress").path("percent"))).isEqualTo(100);
        assertThat(done.path("failure").isNull()).isTrue();
        assertThat(done.path("script_id")).isEqualTo(ticket.path("script_id"));

        JsonNode script = json(get("/v2/reading/scripts/{id}", done.path("script_id").stringValue(null)), 200);
        assertThat(script.path("title").stringValue(null)).isEqualTo("갈매기");
        assertThat(script.path("source").stringValue(null)).isEqualTo("paste");
        assertThat(script.path("characters")).extracting(character -> character.path("name").stringValue(null))
                .containsExactly("니나", "트레플레프");
        assertThat(script.path("lines")).extracting(line -> line.path("kind").stringValue(null) + "|" + line.path("text").stringValue(null))
                .containsExactly("direction|(호숫가의 무대.)", "dialogue|저는 갈매기예요.", "dialogue|아니, 당신은 배우예요.",
                        "dialogue|아니에요.", "scene|제2막", "dialogue|(한참 보다가) 그래요.", "dialogue|가요.");
        // A1 의 표시값은 저장 경로가 같아 나누기로 만든 대본에도 채워진다 — 장면 머리 「제2막」으로 장면이 갈리고 목소리는 등장 순 F1·M1.
        assertThat(script.path("scenes")).extracting(scene -> LenientJson.intValue(scene.path("dialogue_count"))).containsExactly(3, 2);
        assertThat(script.path("characters")).extracting(character -> character.path("voice").stringValue(null)).containsExactly("F1", "M1");
        assertThat(jdbc.queryForObject("SELECT raw_text FROM scripts", String.class)).isEqualTo(text);
        assertThat(jdbc.queryForObject("SELECT raw_text FROM script_imports", String.class)).as("원문은 대본에만 있다").isEmpty();
        assertThat(worker.runOnce(clock.instant())).as("성별을 묻는 작업 하나").isTrue();
        assertThat(Model.CALLS).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs", String.class)).isEqualTo("succeeded");
        assertThat(worker.runOnce(clock.instant())).as("남은 작업이 없다").isFalse();
    }

    @Test
    @DisplayName("성별 묻기: 배포로 끊긴 작업은 실패가 아니라 대기로 돌아가고 다음 워커가 다시 묻는다(SOMA-930). 그동안에도 대본은 이미 있다")
    void aJobCutOffByShutdownIsPickedUpAgain() throws Exception {
        String scriptId = imported("니나: 가요.\n트레플레프: 그래요.");
        Model.answer = call -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OpenAI 호출이 중단됐습니다.", new InterruptedException());
        };
        try {
            assertThat(worker.runOnce(clock.instant())).isTrue();
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs", String.class)).isEqualTo("pending");
        assertThat(genders(scriptId)).containsExactly(null, null);
        assertThat(failures.reports()).isEmpty();

        Model.answer = call -> "니나\tf\tyoung\n트레플레프\tm\tyoung";
        assertThat(worker.runOnce(clock.instant())).isTrue();
        assertThat(genders(scriptId)).containsExactly("f", "m");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM ai_jobs", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("reading.script 나누기: 같은 request_id 재전송은 200 같은 import_id 와 결과, 다른 본문이면 422 request_fingerprint_mismatch")
    void replaysTheSameRequestId() throws Exception {
        UUID requestId = UUID.randomUUID();
        JsonNode first = json(post("/v2/reading/imports").content(request(requestId, null, "니나: 안녕\n트레플레프: 응", "paste")), 202);
        assertThat(first.path("script_id").isString()).isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, "니나: 안녕\n트레플레프: 응", "paste")), 200)).isEqualTo(first);
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, "니나: 안녕!\n트레플레프: 응", "paste")), 422)
                .path("detail").stringValue(null)).isEqualTo("request_fingerprint_mismatch");
        assertThat(count("script_imports")).isEqualTo(1);
    }

    @Test
    @DisplayName("SOMA-593 7-12: 같은 사람의 같은 글은 모델 없이 200 duplicate_script_id — 공백만 다른 글·NFD·U+200B 도 같은 글, 한 글자 다르면 새 작업, 다른 사람의 같은 글은 중복 아님")
    void duplicatesAreAnsweredWithoutTheModel() throws Exception {
        String text = "니나: 저는 갈매기예요.\n트레플레프: 아니에요.";
        String scriptId = split(text);
        Model.CALLS.clear();

        for (String same : List.of(
                "  니나:\t저는 갈매기예요.\r\n\r\n트레플레프:  아니에요.  ",
                "니나: 저는 갈매기예요.\n트레플레프: 아니에요.",
                "​니나: 저는 갈매기예요.\n​트레플레프: 아니에요.")) {
            JsonNode duplicate = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, same, "paste")), 200);
            assertThat(duplicate.path("duplicate_script_id").stringValue(null)).as(same).isEqualTo(scriptId);
            assertThat(List.of("import_id", "status", "script_id", "failure")).as(same).allMatch(field -> duplicate.has(field) && duplicate.path(field).isNull());
        }
        assertThat(count("script_imports")).isEqualTo(1);
        assertThat(count("ai_jobs")).isEqualTo(1);

        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, text.replace("아니에요", "맞아요"), "paste")), 202)
                .path("import_id").isString()).isTrue();

        UUID other = member();
        var response = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, text, "paste")), "Bearer " + jwt.issueAccessToken(other).value());
        assertThat(response.getStatus()).isEqualTo(202);
    }

    @Test
    @DisplayName("SOMA-593 7-12: 같은 글을 두 번 눌러 요청 둘이 겹치면 뒤의 것이 앞의 것이 끝나기를 기다려 200 으로 그 대본을 받는다 — 같은 request_id 면 같은 요청이다")
    void twoTapsMakeOneScript() throws Exception {
        for (UUID shared : new UUID[] {null, UUID.randomUUID()}) {
            String text = "니나: 안녕 " + shared + "\n트레플레프: 응";
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                List<Future<MockHttpServletResponse>> taps = new ArrayList<>();
                for (int index = 0; index < 4; index++) {
                    String body = request(shared == null ? UUID.randomUUID() : shared, null, text, "paste");
                    taps.add(pool.submit(() -> perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON).content(body), bearer)));
                }
                List<Integer> statuses = new ArrayList<>();
                List<String> scripts = new ArrayList<>();
                for (Future<MockHttpServletResponse> tap : taps) {
                    JsonNode body = mapper.readTree(tap.get().getContentAsString());
                    statuses.add(tap.get().getStatus());
                    scripts.add(body.path("script_id").isNull() ? body.path("duplicate_script_id").stringValue(null) : body.path("script_id").stringValue(null));
                }
                assertThat(statuses).containsExactlyInAnyOrder(202, 200, 200, 200);
                assertThat(scripts).doesNotContainNull().containsOnly(scripts.getFirst());
            } finally {
                pool.shutdownNow();
            }
        }
        assertThat(count("script_imports")).isEqualTo(2);
        assertThat(count("scripts")).isEqualTo(2);
    }

    @Test
    @DisplayName("SOMA-593 7-2 0번: 예시 대본과 같은 글은 성별도 묻지 않고 하루 한도에 세지 않는다")
    void sampleScriptSkipsTheModel() throws Exception {
        JsonNode ticket = json(post("/v2/reading/imports")
                .content(request(UUID.randomUUID(), null, SampleScript.TEXT.replace("\n", "\r\n"), "sample")), 202);
        JsonNode status = json(get("/v2/reading/imports/{id}", ticket.path("import_id").stringValue(null)), 200);
        assertThat(status.path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(LenientJson.intValue(status.path("progress").path("done_lines"))).isEqualTo(17);
        assertThat(Model.CALLS).isEmpty();
        assertThat(count("ai_jobs")).isZero();
        JsonNode script = json(get("/v2/reading/scripts/{id}", status.path("script_id").stringValue(null)), 200);
        assertThat(script.path("title").stringValue(null)).isEqualTo("옥상, 밤");
        assertThat(script.path("source").stringValue(null)).isEqualTo("sample");
        assertThat(script.path("characters")).extracting(character -> LenientJson.intValue(character.path("dialogue_count"))).containsExactly(8, 7);
        assertThat(script.path("characters")).as("SOMA-670: 묻지 않은 대본은 성별·나이대가 null")
                .allMatch(character -> character.has("gender") && character.path("gender").isNull()
                        && character.has("age_band") && character.path("age_band").isNull());
        assertThat(script.path("lines")).hasSize(17);
        assertThat(worker.runOnce(clock.instant())).isFalse();
    }

    @Test
    @DisplayName("SOMA-593 7-2 0번: 예시 대본은 모델을 부르지 않으므로 동의가 없어도(회원 미결정·게스트·문서 없음) 접수되어 곧 succeeded 다. 예시가 아닌 글은 그대로 403")
    void sampleScriptNeedsNoConsent() throws Exception {
        UUID undecided = member();
        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", undecided, documents.get("script_split"));
        String undecidedBearer = "Bearer " + jwt.issueAccessToken(undecided).value();
        var accepted = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, SampleScript.TEXT, "sample")), undecidedBearer);
        assertThat(accepted.getStatus()).as(accepted.getContentAsString()).isEqualTo(202);
        String importId = mapper.readTree(accepted.getContentAsString()).path("import_id").stringValue(null);
        var status = perform(get("/v2/reading/imports/{id}", importId), undecidedBearer);
        assertThat(mapper.readTree(status.getContentAsString()).path("status").stringValue(null)).isEqualTo("succeeded");

        String guest = consentedGuest();
        var guestAccepted = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, SampleScript.TEXT, "sample")), guest);
        assertThat(guestAccepted.getStatus()).as(guestAccepted.getContentAsString()).isEqualTo(202);
        var guestStatus = perform(get("/v2/reading/imports/{id}", mapper.readTree(guestAccepted.getContentAsString()).path("import_id").stringValue(null)), guest);
        assertThat(mapper.readTree(guestStatus.getContentAsString()).path("status").stringValue(null)).isEqualTo("succeeded");

        jdbc.update("DELETE FROM user_consents WHERE document_id=?", documents.get("script_split"));
        jdbc.update("DELETE FROM consent_documents WHERE type='script_split'");
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, SampleScript.TEXT.replace("\n", "\r\n"), "sample")), 202)
                .path("import_id").isString()).as("문서가 없어도 예시는 된다").isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, SampleScript.TEXT.replace("고마워.", "고마워!"), "sample")), 403)
                .path("detail").stringValue(null)).as("한 글자 고친 예시는 보통 글").isEqualTo("script_split_consent_required");
        assertThat(count("ai_jobs")).isZero();
        assertThat(Model.CALLS).isEmpty();
    }

    @Test
    @DisplayName("동의: 개인정보 수집·이용 동의 v9 이상에 동의한 회원은 script_split 결정이 없어도 나누기를 받는다(SOMA-726) — v8 이하는 아니다")
    void privacyV9CoversTheSplitConsent() throws Exception {
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                VALUES (?,'privacy','v8','ko','privacy v8','본문',true,?)
                """, UUID.randomUUID(), PUBLISHED.plusSeconds(1));
        UUID onV8 = member();
        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", onV8, documents.get("script_split"));
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕", "paste")), 403,
                "Bearer " + jwt.issueAccessToken(onV8).value()).path("detail").stringValue(null)).isEqualTo("script_split_consent_required");

        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                VALUES (?,'privacy','v9','ko','privacy v9','본문',true,?)
                """, UUID.randomUUID(), PUBLISHED.plusSeconds(2));
        UUID onV9 = member();
        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", onV9, documents.get("script_split"));
        json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕", "paste")), 202,
                "Bearer " + jwt.issueAccessToken(onV9).value());
    }

    @Test
    @DisplayName("동의: script_split 현재 판에 동의하지 않은 회원, 게스트(선택 문서를 결정할 수 없다), 문서가 아예 없을 때 모두 403 script_split_consent_required")
    void consentIsRequired() throws Exception {
        UUID undecided = member();
        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", undecided, documents.get("script_split"));
        var response = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, "니나: 안녕", "paste")), "Bearer " + jwt.issueAccessToken(undecided).value());
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(response.getContentAsString()).path("detail").stringValue(null)).isEqualTo("script_split_consent_required");

        String guest = consentedGuest();
        var guestResponse = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, "니나: 안녕", "paste")), guest);
        assertThat(guestResponse.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(guestResponse.getContentAsString()).path("detail").stringValue(null)).isEqualTo("script_split_consent_required");

        jdbc.update("DELETE FROM user_consents WHERE document_id=?", documents.get("script_split"));
        jdbc.update("DELETE FROM consent_documents WHERE type='script_split'");
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕", "paste")), 403)
                .path("detail").stringValue(null)).isEqualTo("script_split_consent_required");
        assertThat(count("script_imports")).isZero();
        assertThat(Model.CALLS).isEmpty();
    }

    @Test
    @DisplayName("하루 한도: 나눈 글 20개 뒤 21번째는 429 script_split_daily_limit — 나누지 못한 글도 세고 중복·예시는 세지 않고, 한국 자정이 지나면 다시 된다")
    void dailyLimitCountsEverySplit() throws Exception {
        json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, PROSE, "paste")), 202);
        for (int index = 1; index < 20; index++) {
            json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 대사 " + index + "\n트레플레프: 응", "paste")), 202);
        }
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 대사 21\n트레플레프: 응", "paste")), 429)
                .path("detail").stringValue(null)).isEqualTo("script_split_daily_limit");
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, SampleScript.TEXT, "sample")), 202)
                .path("import_id").isString()).as("예시 대본은 한도와 무관").isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, SampleScript.TEXT, "paste")), 200)
                .path("duplicate_script_id").isString()).as("중복도 한도와 무관").isTrue();
        assertThat(count("ai_jobs")).as("나누지 못한 글에는 물을 성별이 없다").isEqualTo(19);

        clock.set(Instant.parse("2026-10-06T15:00:00Z"));
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 대사 21\n트레플레프: 응", "paste")), 202)
                .path("import_id").isString()).as("한국 시각 10월 7일 0시부터는 새 날").isTrue();
    }

    @Test
    @DisplayName("하루 한도 경쟁: 같은 회원의 요청 25개가 동시에 와도 나누는 것은 20개를 넘지 않는다")
    void dailyLimitHoldsUnderConcurrentRequests() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> statuses = new ArrayList<>();
            for (int index = 0; index < 25; index++) {
                String body = request(UUID.randomUUID(), null, "니나: 동시 " + index + "\n트레플레프: 응", "paste");
                statuses.add(pool.submit(() -> perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                        .content(body), bearer).getStatus()));
            }
            int accepted = 0;
            int limited = 0;
            for (Future<Integer> status : statuses) {
                if (status.get() == 202) accepted++;
                if (status.get() == 429) limited++;
            }
            assertThat(accepted).isEqualTo(20);
            assertThat(limited).isEqualTo(5);
            assertThat(count("ai_jobs")).isEqualTo(20);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("SOMA-593 7-14: 말하는 배역이 없는 산문은 202 에 failed not_script 로 답하고 원문도 성별 물을 작업도 남기지 않는다")
    void proseIsNotAScript() throws Exception {
        JsonNode ticket = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, PROSE, "paste")), 202);
        JsonNode failed = json(get("/v2/reading/imports/{id}", ticket.path("import_id").stringValue(null)), 200);
        for (JsonNode answer : List.of(ticket, failed)) {
            assertThat(answer.path("status").stringValue(null)).isEqualTo("failed");
            assertThat(answer.path("failure").stringValue(null)).isEqualTo("not_script");
            assertThat(answer.path("script_id").isNull()).isTrue();
        }
        assertThat(LenientJson.intValue(failed.path("progress").path("percent"))).isZero();
        assertThat(count("scripts")).isZero();
        assertThat(jdbc.queryForList("SELECT raw_text FROM script_imports", String.class)).containsExactly("");
        assertThat(worker.runOnce(clock.instant())).isFalse();
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    @DisplayName("SOMA-709 1번: 다른 배역 이름만으로 된 화자는 묶음 배역으로 저장하고 함께 말하는 배역 id 를 싣는다 — 순서만 다른 묶음은 하나, 보통 배역 뒤")
    void groupSpeakersAreStoredWithTheirMembers() throws Exception {
        JsonNode script = json(get("/v2/reading/scripts/{id}",
                split("지해: 가자.\n연수: 응.\n연희: 어디?\n지해,연수: 같이 가!\n연수·지해: 그래!\n모두: 만세!")), 200);
        JsonNode characters = script.path("characters");
        assertThat(characters).extracting(character -> character.path("name").stringValue(null)).containsExactly("지해", "연수", "연희", "지해,연수", "모두");
        String jihae = characters.get(0).path("id").stringValue(null);
        String yeonsu = characters.get(1).path("id").stringValue(null);
        assertThat(characters.get(0).path("member_ids")).isEmpty();
        assertThat(characters.get(3).path("member_ids")).extracting(textNode -> textNode.stringValue(null)).containsExactly(jihae, yeonsu);
        assertThat(characters.get(4).path("member_ids")).as("모두는 모든 배역").extracting(textNode -> textNode.stringValue(null))
                .containsExactly(jihae, yeonsu, characters.get(2).path("id").stringValue(null));
        assertThat(LenientJson.intValue(characters.get(3).path("dialogue_count"))).isEqualTo(2);
        assertThat(characters).extracting(character -> LenientJson.intValue(character.path("dialogue_count")))
                .as("보통 배역은 자기 줄에 그 배역이 든 묶음 줄을 더한다(지해 1+2+1, 연희 1+1), 묶음 배역은 자기 줄만").containsExactly(4, 4, 2, 2, 1);
        assertThat(script.path("lines").get(4).path("character_id").stringValue(null)).isEqualTo(characters.get(3).path("id").stringValue(null));
        assertThat(jdbc.queryForList("SELECT array_length(member_ids, 1) FROM script_characters ORDER BY sort_order", Integer.class))
                .containsExactly(null, null, null, 2, 3);
    }

    @Test
    @DisplayName("SOMA-597 2번: 이름 없는 독백은 「화자」 한 줄이 아니라 문장마다 한 줄로 저장되고 배역에 unnamed 표시가 붙는다. 이름을 고치면 표시가 풀린다")
    void unnamedMonologueIsSplitIntoSentences() throws Exception {
        String scriptId = split("그래서 더 말하기 싫었어. 네가 그걸 아니까. 나도 내가 얼마나 준비했는지 알아.\n그래서 더 아팠어.");

        JsonNode script = json(get("/v2/reading/scripts/{id}", scriptId), 200);
        assertThat(script.path("lines")).extracting(line -> line.path("kind").stringValue(null) + "|" + line.path("text").stringValue(null))
                .containsExactly("dialogue|그래서 더 말하기 싫었어.", "dialogue|네가 그걸 아니까.", "dialogue|나도 내가 얼마나 준비했는지 알아.",
                        "dialogue|그래서 더 아팠어.");
        JsonNode cast = script.path("characters");
        assertThat(cast).extracting(character -> character.path("name").stringValue(null) + "|" + character.path("unnamed").booleanValue(false))
                .containsExactly("화자|true");

        ObjectNode body = mapper.createObjectNode();
        body.putArray("characters").addObject().put("id", cast.get(0).path("id").stringValue(null)).put("name", "민지");
        JsonNode named = json(patch("/v2/reading/scripts/{id}", scriptId).content(body.toString()), 200);
        assertThat(named.path("characters")).extracting(character -> character.path("name").stringValue(null) + "|" + character.path("unnamed").booleanValue(false))
                .containsExactly("민지|false");
    }

    @Test
    @DisplayName("SOMA-597 3번: 이름이 있는 독백이 한 줄로 들어와도 문장마다 나눠 저장한다. 대화 대본의 한 배역 긴 대사는 나누지 않는다(SOMA-663)")
    void namedMonologueIsSplitButDialoguesStayWhole() throws Exception {
        JsonNode monologue = json(get("/v2/reading/scripts/{id}", split("민지: 그래서 더 말하기 싫었어. 네가 그걸 아니까! 왜 몰랐을까?")), 200);
        assertThat(monologue.path("lines")).extracting(line -> line.path("text").stringValue(null))
                .containsExactly("그래서 더 말하기 싫었어.", "네가 그걸 아니까!", "왜 몰랐을까?");
        assertThat(monologue.path("characters")).extracting(character -> character.path("name").stringValue(null) + "|" + character.path("unnamed").booleanValue(false))
                .containsExactly("민지|false");

        JsonNode dialogue = json(get("/v2/reading/scripts/{id}", split("이영: 안녕하세요. 저는 이영입니다. 만나서 반갑습니다.\n태오: 네.")), 200);
        assertThat(dialogue.path("lines")).extracting(line -> line.path("text").stringValue(null))
                .containsExactly("안녕하세요. 저는 이영입니다. 만나서 반갑습니다.", "네.");
    }

    @Test
    @DisplayName("성별 묻기 실패: 붐빔·서버 실패는 두 번 더 보내고 그래도 안 되면 성별을 모름으로 둔다. 대본은 이미 있고 실패는 external 로 보고한다")
    void castTraitFailuresRetryTwiceThenLeaveTheGenderUnknown() throws Exception {
        Model.answer = call -> {
            throw new OpenAiStatusException(503, "OpenAI 생성 실패: 지금 AI가 붐빕니다. 잠시 뒤 다시 시도해 주세요.");
        };
        String scriptId = split("니나: 안녕\n트레플레프: 응");
        assertThat(Model.CALLS).hasSize(3);
        assertThat(pauses).as("다시 묻기 전에 1초, 2초 쉰다").containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2));
        assertThat(genders(scriptId)).containsExactly(null, null);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs", String.class)).isEqualTo("failed");
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.context()).startsWith("CastTraitsWorker.run");
        });

        Model.CALLS.clear();
        AtomicInteger attempts = new AtomicInteger();
        Model.answer = call -> {
            if (attempts.incrementAndGet() == 1) throw new OpenAiStatusException(429, "busy");
            return "니나\tf\t\n";
        };
        String retried = split("니나: 안녕!\n트레플레프: 응");
        assertThat(Model.CALLS).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT gender FROM script_characters WHERE script_id=?::uuid AND name='니나'", String.class, retried))
                .isEqualTo("f");

        Model.CALLS.clear();
        Model.answer = call -> {
            throw new OpenAiStatusException(400, "bad request");
        };
        split("니나: 안녕?\n트레플레프: 응");
        assertThat(Model.CALLS).as("우리가 잘못 보낸 것은 다시 보내지 않는다").hasSize(1);
    }

    @Test
    @DisplayName("CONTRACT §5-7: 성별을 묻던 워커가 죽어도 lease 가 지나면 다른 워커가 다시 집어 채운다 — 그동안에도 요청은 succeeded 다")
    void deadWorkersLeaseIsReclaimedAfterItExpires() throws Exception {
        String scriptId = imported("니나: 안녕\n트레플레프: 응");
        // 다른 워커가 집고 죽었다.
        assertThat(ledger.claimNext("script_split", UUID.randomUUID(), Duration.ofMinutes(10), clock.instant())).isNotNull();
        assertThat(worker.runOnce(clock.instant())).as("lease 가 살아 있는 동안은 집지 않는다").isFalse();

        clock.set(clock.instant().plus(Duration.ofMinutes(11)));
        Model.answer = call -> "니나\tf\t\n";
        assertThat(worker.runOnce(clock.instant())).isTrue();

        assertThat(genders(scriptId)).containsExactly("f", null);
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM ai_jobs", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("CONTRACT §5-7: 시도 셋을 다 쓴 채 lease 가 지난 작업은 다시 집지 않고 sweep 이 닫는다 — 대본이 있는 요청은 그대로 succeeded, 접수만 하던 서버가 남긴 요청은 failed 다")
    void exhaustedJobIsClosedBySweep() throws Exception {
        UUID left = leftByTheOldServer("니나: 남은 요청");
        String importId = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕\n트레플레프: 응", "paste")), 202)
                .path("import_id").stringValue(null);
        jdbc.update("UPDATE ai_jobs SET status='running',attempt_count=3,lease_token=gen_random_uuid(),lease_expires_at=?",
                java.sql.Timestamp.from(clock.instant().minusSeconds(60)));
        assertThat(worker.runOnce(clock.instant())).isFalse();
        assertThat(json(get("/v2/reading/imports/{id}", left), 200).path("status").stringValue(null)).isEqualTo("running");

        assertThat(worker.sweep()).as("대본 없이 남은 요청 하나").isEqualTo(1);

        assertThat(json(get("/v2/reading/imports/{id}", left), 200).path("failure").stringValue(null)).isEqualTo("failed");
        assertThat(json(get("/v2/reading/imports/{id}", importId), 200).path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(jdbc.queryForList("SELECT failure_reason FROM ai_jobs", String.class)).containsOnly("max_attempts");
        assertThat(worker.sweep()).as("다시 쓸 것이 없다").isZero();
        assertThat(Model.CALLS).isEmpty();
    }

    @Test
    @DisplayName("접수만 하던 서버가 남긴 요청은 pending 으로 보이고, 워커가 집으면 failed 로 닫는다 — 앱은 글을 그대로 두고 다시 누르게 한다")
    void aRequestLeftByTheOldServerIsClosed() throws Exception {
        UUID left = leftByTheOldServer("니나: 남은 요청");
        assertThat(json(get("/v2/reading/imports/{id}", left), 200).path("status").stringValue(null)).isEqualTo("pending");

        assertThat(worker.runOnce(clock.instant())).isTrue();

        JsonNode closed = json(get("/v2/reading/imports/{id}", left), 200);
        assertThat(closed.path("status").stringValue(null)).isEqualTo("failed");
        assertThat(closed.path("failure").stringValue(null)).isEqualTo("failed");
        assertThat(jdbc.queryForObject("SELECT raw_text FROM script_imports", String.class)).isEmpty();
        assertThat(Model.CALLS).isEmpty();
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    @DisplayName("성별 묻기: 그사이 지운 대본과 닫힌 계정은 모델에 보내지 않고 작업만 닫는다. 이미 있는 성별은 덮지 않는다")
    void theGenderIsNotAskedForAGoneScript() throws Exception {
        String gone = imported("니나: 안녕\n트레플레프: 응");
        jdbc.update("DELETE FROM scripts WHERE id=?::uuid", gone);
        assertThat(worker.runOnce(clock.instant())).isTrue();
        assertThat(Model.CALLS).isEmpty();
        assertThat(jdbc.queryForObject("SELECT failure_reason FROM ai_jobs", String.class)).isEqualTo("cancelled");

        String kept = imported("니나: 잘 있어\n트레플레프: 응");
        Model.answer = call -> {
            jdbc.update("UPDATE script_characters SET gender='f' WHERE name='니나'");
            return "니나\tm\tyoung\n트레플레프\tm\t";
        };
        assertThat(worker.runOnce(clock.instant())).isTrue();
        assertThat(genders(kept)).containsExactly("f", "m");

        imported("니나: 또 봐\n트레플레프: 응");
        Model.CALLS.clear();
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", member);
        assertThat(worker.runOnce(clock.instant())).isTrue();
        assertThat(Model.CALLS).isEmpty();
    }

    @Test
    @DisplayName("R2.7 「새로 넣기」(allow_duplicate): 같은 글의 대본이 있어도 새로 나누고 하루 한도에 센다. 지문에 들어 같은 request_id 에 플래그만 달라도 422")
    void allowDuplicateSplitsAgain() throws Exception {
        String text = "니나: 저는 갈매기예요.\n트레플레프: 아니에요.";
        split(text);
        UUID requestId = UUID.randomUUID();
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, text, "paste")), 200).path("duplicate_script_id").isString()).isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, text, "paste", "allow_duplicate", true)), 202)
                .path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(count("scripts")).isEqualTo(2);
        assertThat(count("ai_jobs")).as("한도에 센다").isEqualTo(2);
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, text, "paste")), 422).path("detail").stringValue(null))
                .isEqualTo("request_fingerprint_mismatch");
    }

    @Test
    @DisplayName("R2.8 「그래도 나누기」(skip_script_check): 산문처럼 보여도 거르지 않고 한 사람의 독백으로 나눈다")
    void skipScriptCheckSplitsProse() throws Exception {
        JsonNode done = json(post("/v2/reading/imports")
                .content(request(UUID.randomUUID(), null, PROSE, "paste", "skip_script_check", true)), 202);
        assertThat(done.path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(jdbc.queryForObject("SELECT skip_script_check FROM script_imports", Boolean.class)).isTrue();
    }

    @Test
    @DisplayName("한도: 원문 100,001자나 10,001줄은 422 script_too_long, 대본 100개인 회원은 422 script_limit — 둘 다 나누기 전에, 행 없이")
    void limitsAreCheckedBeforeSplitting() throws Exception {
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: " + "가".repeat(99_997), "paste")), 422)
                .path("detail").stringValue(null)).isEqualTo("script_too_long");
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 응\n".repeat(10_001), "paste")), 422)
                .path("detail").stringValue(null)).isEqualTo("script_too_long");
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 가" + "\u302E\u302F".repeat(20), "paste")), 400)
                .path("detail").stringValue(null)).isEqualTo("unreadable_text");
        for (int index = 0; index < 100; index++) {
            jdbc.update("""
                    INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint)
                    VALUES (?,?,?,'원문',?,'paste',?,?)
                    """, UUID.randomUUID(), member, "대본 " + index, String.format("%064d", index), UUID.randomUUID(), "f".repeat(64));
        }
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕\n트레플레프: 응", "paste")), 422)
                .path("detail").stringValue(null)).isEqualTo("script_limit");
        assertThat(count("script_imports")).isZero();
        assertThat(Model.CALLS).isEmpty();
    }

    @Test
    @DisplayName("같은 request_id 로 다른 대본을 이미 저장해 둔 기기의 요청은 422 request_fingerprint_mismatch 이고 행을 남기지 않는다")
    void fingerprintMismatchWithASavedScript() throws Exception {
        UUID requestId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint)
                VALUES (?,?,'다른 대본','다른 원문',repeat('1',64),'paste',?,?)
                """, UUID.randomUUID(), member, requestId, "e".repeat(64));
        assertThat(json(post("/v2/reading/imports").content(request(requestId, null, "니나: 안녕\n트레플레프: 응", "paste")), 422)
                .path("detail").stringValue(null)).isEqualTo("request_fingerprint_mismatch");
        assertThat(count("script_imports")).isZero();
        assertThat(count("ai_jobs")).isZero();
        assertThat(count("scripts")).isEqualTo(1);
    }

    @Test
    @DisplayName("상태 조회: 없는 것과 남의 것은 404 import_not_found. 탈퇴·이관이 먼저 끝난 계정의 접수는 403 account_deactivated")
    void notFoundAndDeactivated() throws Exception {
        String importId = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕\n트레플레프: 응", "paste")), 202)
                .path("import_id").stringValue(null);
        assertThat(json(get("/v2/reading/imports/{id}", UUID.randomUUID()), 404).path("detail").stringValue(null)).isEqualTo("import_not_found");
        var other = perform(get("/v2/reading/imports/{id}", importId), "Bearer " + jwt.issueAccessToken(member()).value());
        assertThat(other.getStatus()).isEqualTo(404);

        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", member);
        var closed = perform(post("/v2/reading/imports").contentType(MediaType.APPLICATION_JSON)
                .content(request(UUID.randomUUID(), null, "니나: 또 안녕\n트레플레프: 응", "paste")), bearer);
        assertThat(closed.getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("PDF 추출기가 매핑 없는 글자로 내는 NUL(U+0000)·Hancom PDF 의 U+F000 이 글에 섞여 와도 나눈다 — 저장 전에 지우고, 같은 글 판정에도 들어가지 않는다")
    void nulCharactersAreDroppedBeforeStorage() throws Exception {
        String clean = "니나: 저는 갈매기예요.\n트레플레프: 아니에요.";
        String scriptId = split(clean);
        JsonNode duplicate = json(post("/v2/reading/imports")
                .content(request(UUID.randomUUID(), "갈\u0000매기", "니나: 저는 갈\u0000매기예요.\n\u0000트레플레프: 아니에요.", "paste")), 200);
        assertThat(duplicate.path("duplicate_script_id").stringValue(null)).as("NUL 만 다른 글은 같은 글").isEqualTo(scriptId);

        JsonNode done = json(post("/v2/reading/imports")
                .content(request(UUID.randomUUID(), "갈\u0000매기", "니나: 저는 \uF000갈\u0000매기\uF000예요!\n\u0000트레플레프: 아니에요.", "paste")), 202);
        assertThat(jdbc.queryForObject("SELECT raw_text FROM scripts WHERE id=?::uuid", String.class, done.path("script_id").stringValue(null)))
                .isEqualTo("니나: 저는 갈매기예요!\n트레플레프: 아니에요.");
        assertThat(done.path("status").stringValue(null)).isEqualTo("succeeded");
        JsonNode script = json(get("/v2/reading/scripts/{id}", done.path("script_id").stringValue(null)), 200);
        assertThat(script.path("title").stringValue(null)).isEqualTo("갈매기");
        assertThat(script.path("lines").get(0).path("text").stringValue(null)).isEqualTo("저는 갈매기예요!");
    }

    @Test
    @DisplayName("요청 모양: raw_text 가 비었거나 보이는 글자가 없거나, 제목이 200자를 넘거나, source 가 목록 밖이면 422 배열")
    void shapeErrorsAreArrays() throws Exception {
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "   ", "paste")), 422).path("detail").isArray()).isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "\u3000\u200B\n\u3000", "paste")), 422).path("detail").isArray()).isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), "제".repeat(201), "니나: 안녕", "paste")), 422).path("detail").isArray()).isTrue();
        assertThat(count("script_imports")).isZero();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, "니나: 안녕", "email")), 422).path("detail").isArray()).isTrue();
        assertThat(json(post("/v2/reading/imports").content(request(UUID.randomUUID(), "\uD83D\uDE00".repeat(200), "니나: 안녕", "paste")), 202)
                .path("import_id").isString()).as("이모지 200자 제목은 받는다").isTrue();
    }

    @Test
    @DisplayName("SOMA-937: 나눈 뒤 배역의 대목으로 성별·나이대를 묻고, 답한 칸만 채운다. 상세가 gender·age_band 와 그에 맞는 자동 목소리를 준다")
    void asksCastTraitsAfterSplitting() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int line = 1; line <= 160; line++) {
            text.append(line % 2 == 0 ? "맥베스: 대사 " : "뱅코우: 대사 ").append(line).append('\n');
        }
        text.append("마녀: 마지막 대사구먼\n");
        Model.answer = call -> "맥베스\tm\tadult\n뱅코우\t?\tsenior\n마녀\tf\tsenior\n없는 배역\tf\tchild\n";

        String scriptId = split(text.toString());

        assertThat(Model.CALLS).singleElement().satisfies(call -> assertThat(call.input())
                .contains("## 맥베스\n", "## 뱅코우\n", "## 마녀\n", "마녀: 마지막 대사구먼"));
        assertThat(json(get("/v2/reading/scripts/{id}", scriptId), 200).path("characters"))
                .extracting(character -> character.path("name").stringValue(null) + "|" + character.path("gender").stringValue(null) + "|"
                        + character.path("age_band").stringValue(null) + "|" + character.path("voice").stringValue(null).charAt(0))
                .contains("맥베스|m|adult|M", "마녀|f|senior|F").anyMatch(row -> row.startsWith("뱅코우|null|senior|"));
    }

    /** 글을 나눠 만든 대본 id. */
    private String imported(String text) throws Exception {
        JsonNode done = json(post("/v2/reading/imports").content(request(UUID.randomUUID(), null, text, "paste")), 202);
        assertThat(done.path("status").stringValue(null)).as(done.toString()).isEqualTo("succeeded");
        return done.path("script_id").stringValue(null);
    }

    /** 글을 나누고 성별까지 물은 대본 id. */
    private String split(String text) throws Exception {
        String scriptId = imported(text);
        assertThat(worker.runOnce(clock.instant())).isTrue();
        return scriptId;
    }

    /** 배역 순서의 성별. */
    private List<String> genders(String scriptId) {
        return jdbc.queryForList("SELECT gender FROM script_characters WHERE script_id=?::uuid ORDER BY sort_order", String.class, scriptId);
    }

    /** 접수만 하고 나누기를 뒤로 미루던 서버가 남긴 요청 — 작업은 있고 대본은 없다. */
    private UUID leftByTheOldServer(String text) {
        UUID id = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai_jobs(id,user_id,kind,target_id,request_id,request_fingerprint,status)
                VALUES (?,?,'script_split',?,?,repeat('a',64),'pending')
                """, job, member, id, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO script_imports(id,user_id,request_id,request_fingerprint,source,raw_text,raw_hash,job_id)
                VALUES (?,?,?,repeat('a',64),'paste',?,repeat('b',64),?)
                """, id, member, UUID.randomUUID(), text, job);
        return id;
    }

    private String request(UUID requestId, String title, String rawText, String source, Object... flags) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("request_id", requestId.toString());
        if (title != null) body.put("title", title);
        body.put("raw_text", rawText);
        body.put("source", source);
        for (int index = 0; index < flags.length; index += 2) body.put((String) flags[index], flags[index + 1]);
        return mapper.writeValueAsString(body);
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)", UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    /** 리딩의 문서 둘에 동의한 웹 게스트의 토큰. */
    private String consentedGuest() throws Exception {
        var created = mvc.perform(post("/v2/auth/guest").with(request -> {
            request.setRemoteAddr("10.48." + ADDRESSES.incrementAndGet() + ".1");
            return request;
        })).andReturn().getResponse();
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode body = mapper.readTree(created.getContentAsString());
        String bearer = "Bearer " + body.path("access_token").stringValue(null);
        boolean first = true;
        for (String type : List.of("terms", "privacy")) {
            Map<String, Object> consent = new LinkedHashMap<>();
            consent.put("document_id", documents.get(type).toString());
            consent.put("action", "granted");
            if (first) consent.put("age_confirmed", true);
            first = false;
            var response = perform(post("/v2/consents").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(consent)), bearer);
            assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        }
        return bearer;
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String authorization) throws Exception {
        return mvc.perform(request.header("Authorization", authorization)).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        return json(request, status, bearer);
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status, String authorization) throws Exception {
        var response = perform(request.contentType(MediaType.APPLICATION_JSON), authorization);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        String body = response.getContentAsString();
        return body.isEmpty() ? mapper.nullNode() : mapper.readTree(body);
    }
}
