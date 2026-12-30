package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.reading.reading.app.CloudVoiceStorage;
import com.acttub.actingapi.reading.reading.app.CloudVoiceRepository;
import com.acttub.actingapi.reading.reading.app.VoiceModelStorage;
import com.acttub.actingapi.reading.reading.app.GeminiVoiceEngine;
import com.acttub.actingapi.reading.reading.app.VoiceEngine;
import com.acttub.actingapi.support.AccountFixtures;
import tools.jackson.databind.JsonNode;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import com.acttub.actingapi.platform.json.LenientJson;

@SpringBootTest(properties = {"JWT_SECRET=test-secret", "GEMINI_TTS_MODEL=test-tts-model",
        "READING_VOICE_MODEL_PREFIX=reading-model/supertonic3-fp16-v1",
        // 무료 기간은 설정하지 않는다(기본 없음). Pro 판정은 결제 도메인이 하고, 결제 기능이 열려 있어야 Pro 를 본다.
        "BILLING_APP_ENABLED=true"})
@AutoConfigureMockMvc
@Import(CloudVoiceIT.Fakes.class)
class CloudVoiceIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired CloudVoiceRepository voices;
    String bearer;
    UUID user;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents,reading_voice_cache RESTART IDENTITY CASCADE");
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention", "cloud_voice")) {
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                    VALUES (?,?,'v1','ko',?,?,?,?)
                    """, UUID.randomUUID(), type, type, type, !List.of("retention", "cloud_voice").contains(type),
                    OffsetDateTime.of(2026, 9, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        }
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        AccountFixtures.passGate(jdbc, user);
        // 합성·캐시·동의를 보는 테스트는 서버가 준 Pro 기간 안의 회원으로 한다(지금 시각 기준이라 날짜가 지나도 깨지지 않는다).
        jdbc.update("""
                INSERT INTO billing_pro_grants(id,user_id,starts_at,ends_at,reason)
                VALUES (?,?,now() - interval '1 day',now() + interval '30 days','test')
                """, UUID.randomUUID(), user);
        bearer = "Bearer " + jwt.issueAccessToken(user).value();
    }

    @Test
    void statusHasContractShape() throws Exception {
        var response = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder(
                "available", "free_until", "consent", "daily_limit", "daily_used", "reason", "pro_only", "voice_model", "voices");
        assertThat(body.path("available").booleanValue(false)).isTrue();
        assertThat(body.path("reason").stringValue(null)).isEqualTo("pro");
        assertThat(body.path("pro_only").booleanValue(false)).isFalse();
        assertThat(body.path("voice_model").stringValue(null)).as("저장본 열쇠에 쓰는 이름").isEqualTo("test-tts-model");
        assertThat(body.path("free_until").isNull()).isTrue();
        assertThat(body.path("consent").stringValue(null)).isEqualTo("granted");
        // Pro 에게 daily_limit 칸은 계정별 월 한도를 담는다(SOMA-949).
        assertThat(LenientJson.intValue(body.path("daily_limit"))).isEqualTo(10_000);
        assertThat(LenientJson.intValue(body.path("daily_used"))).isZero();
        JsonNode voices = body.path("voices");
        assertThat(voices.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder("engine", "female", "male");
        assertThat(voices.path("female").get(0).propertyNames().iterator()).toIterable()
                .containsExactlyInAnyOrder("preset", "name", "sample_url", "device_style");
        assertThat(voices.path("female").get(0).path("name").propertyNames().iterator()).toIterable().containsExactlyInAnyOrder("ko", "en");
    }

    @Test
    @DisplayName("reading.cast: 고품질 목소리를 쓸 수 있고 동의한 회원의 voices 는 cloud, 같은 회원이 cloud_voice=off 로 물으면 device 다")
    void reading_cast_voicesFollowTheEngineTheMemberWillHear() throws Exception {
        JsonNode cloud = status("/v2/reading/voice/status").path("voices");
        assertThat(cloud.path("engine").stringValue(null)).isEqualTo("cloud");
        assertThat(cloud.path("female")).extracting(slot -> slot.path("preset").stringValue(null)).containsExactly("F2", "F4", "F1", "F3", "F5");
        assertThat(cloud.path("female").get(0).path("sample_url").stringValue(null))
                .isEqualTo("/v2/public/reading/voice-samples/gemini-aoede.m4a");

        JsonNode off = status("/v2/reading/voice/status?cloud_voice=off").path("voices");
        assertThat(off.path("engine").stringValue(null)).isEqualTo("device");
        assertThat(off.path("female")).extracting(slot -> slot.path("preset").stringValue(null)).containsExactly("F1", "F2", "F3", "F4", "F5");
    }

    @Test
    @DisplayName("reading.cast: 고품질 목소리를 못 쓰는 회원의 voices 는 device — 여자 자리 1은 「부드러운」(Gentle)·F1, 남자 자리 1은 「따뜻한」(Warm)·M4")
    void reading_cast_aMemberWhoCannotUseCloudVoiceGetsTheDeviceList() throws Exception {
        jdbc.update("DELETE FROM billing_pro_grants WHERE user_id=?", user);
        JsonNode voices = status("/v2/reading/voice/status").path("voices");
        assertThat(voices.path("engine").stringValue(null)).isEqualTo("device");
        assertThat(voices.path("female").get(0)).isEqualTo(mapper.readTree("""
                {"preset":"F1","name":{"ko":"부드러운","en":"Gentle"},
                 "sample_url":"/v2/public/reading/voice-samples/supertonic-F1.mp3","device_style":"F1"}"""));
        assertThat(voices.path("male").get(0)).isEqualTo(mapper.readTree("""
                {"preset":"M1","name":{"ko":"따뜻한","en":"Warm"},
                 "sample_url":"/v2/public/reading/voice-samples/supertonic-M4.mp3","device_style":"M4"}"""));
        assertThat(voices.path("female")).extracting(slot -> slot.path("name").path("ko").stringValue(null))
                .containsExactly("부드러운", "명랑한", "단정한", "밝은", "차분한");
        assertThat(voices.path("male")).extracting(slot -> slot.path("name").path("ko").stringValue(null))
                .containsExactly("따뜻한", "밝은", "묵직한", "담백한", "활기찬");
    }

    private JsonNode status(String url) throws Exception {
        var response = mvc.perform(get(url).header("Authorization", bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return mapper.readTree(response.getContentAsString());
    }

    @Test
    void reading_cloudVoice_aMemberWithoutProIsRefusedOutsideTheFreePeriod() throws Exception {
        jdbc.update("DELETE FROM billing_pro_grants WHERE user_id=?", user);
        var status = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        assertThat(status.getStatus()).isEqualTo(200);
        JsonNode body = mapper.readTree(status.getContentAsString());
        assertThat(body.path("available").booleanValue(false)).isFalse();
        assertThat(body.path("reason").isNull()).isTrue();
        assertThat(body.path("pro_only").booleanValue(false)).isTrue();
        assertThat(body.path("free_until").isNull()).isTrue();

        var refused = synthesize("{\"text\":\"가지 마\",\"voice\":\"F1\"}");
        assertThat(refused.getStatus()).isEqualTo(503);
        assertThat(mapper.readTree(refused.getContentAsString()).path("detail").stringValue(null)).isEqualTo("cloud_voice_unavailable");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_voice_cache", Long.class)).isZero();
    }

    @Test
    void voiceModelListsSignedFiles() throws Exception {
        var response = mvc.perform(get("/v2/reading/voice-model").header("Authorization", bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder("version", "files", "expires_in");
        assertThat(body.path("version").stringValue(null)).isEqualTo("supertonic3-fp16-v1");
        assertThat(LenientJson.intValue(body.path("expires_in"))).isEqualTo(3600);
        assertThat(body.path("files")).hasSize(8);
        JsonNode first = body.path("files").get(0);
        assertThat(first.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder("name", "bytes", "sha256", "url");
        assertThat(first.path("url").stringValue(null))
                .isEqualTo("https://example.test/reading-model/supertonic3-fp16-v1/duration_predictor.graph.onnx");
    }

    @Test
    void voiceModelRequiresAuthentication() throws Exception {
        assertThat(mvc.perform(get("/v2/reading/voice-model")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void statusRequiresAuthentication() throws Exception {
        var response = mvc.perform(get("/v2/reading/voice/status")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(401);
    }

    private org.springframework.mock.web.MockHttpServletResponse synthesize(String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/v2/reading/voice")
                .header("Authorization", bearer).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
    }

    private String consent() throws Exception {
        var response = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString()).path("consent").stringValue(null);
    }

    @Test
    void reading_cloudVoice_freeFirstReadingIsOncePerAccountNotPerScript() {
        // SOMA-1060: 무료 배우의 고품질 목소리 첫 리딩은 대본마다가 아니라 계정당 한 번이다.
        UUID first = scriptWithLine(user);
        UUID second = scriptWithLine(user);
        assertThat(voices.firstReadingScript(user, first, LocalDate.of(2026, 11, 1))).isTrue();
        assertThat(voices.firstReadingScript(user, second, LocalDate.of(2026, 11, 1))).isTrue();

        // 다른 사람의 리딩은 내 첫 리딩을 막지 않는다.
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", other);
        UUID othersScript = scriptWithLine(other);
        readingSession(other, othersScript, Instant.parse("2026-11-01T00:00:00Z"));

        UUID firstSession = readingSession(user, first, Instant.parse("2026-11-02T00:00:00Z"));
        assertThat(voices.firstReadingSession(user, firstSession)).isTrue();
        // 한 번 읽은 계정은 새 대본도 첫 리딩이 아니다.
        assertThat(voices.firstReadingScript(user, second, LocalDate.of(2026, 11, 1))).isFalse();
        UUID secondSession = readingSession(user, second, Instant.parse("2026-11-03T00:00:00Z"));
        assertThat(voices.firstReadingSession(user, secondSession)).isFalse();
        // 같은 대본을 다시 읽어도 첫 리딩이 아니다.
        UUID again = readingSession(user, first, Instant.parse("2026-11-04T00:00:00Z"));
        assertThat(voices.firstReadingSession(user, again)).isFalse();
        // 남의 회차는 내 첫 리딩이 아니다.
        assertThat(voices.firstReadingSession(user, readingSession(other, othersScript, Instant.parse("2026-10-01T00:00:00Z")))).isFalse();
    }

    private UUID scriptWithLine(UUID owner) {
        UUID script = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint)
                VALUES (?,?,'대본','원문',repeat('0',64),'paste',?,?)
                """, script, owner, UUID.randomUUID(), "f".repeat(64));
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,text) VALUES (?,?,0,'direction','지문')", UUID.randomUUID(), script);
        return script;
    }

    private UUID readingSession(UUID owner, UUID script, Instant startedAt) {
        UUID id = UUID.randomUUID();
        UUID line = jdbc.queryForObject("SELECT id FROM script_lines WHERE script_id=? LIMIT 1", UUID.class, script);
        jdbc.update("""
                INSERT INTO reading_sessions(id,script_id,user_id,request_id,my_character_ids,mode,start_line_id,end_line_id,
                                             advance,record,status,started_at,updated_at,ended_at)
                VALUES (?,?,?,?,CAST('{}' AS uuid[]),'read',?,?,'silence',true,'completed',?,?,?)
                """, id, script, owner, UUID.randomUUID(), line, line,
                startedAt.atOffset(ZoneOffset.UTC), startedAt.atOffset(ZoneOffset.UTC), startedAt.atOffset(ZoneOffset.UTC));
        return id;
    }

    @Test
    void reading_cloudVoice_allCachedNeedsEverySavedLine() {
        jdbc.update("INSERT INTO reading_voice_cache(hash,model,voice,byte_size,created_at) VALUES ('h1','m','Kore',4,now()),('h2','m','Kore',4,now())");
        // SOMA-1056: 재연습 회차는 상대 대사가 전부 저장돼 있어야 연다. 같은 줄이 여러 번 나와도 한 번으로 센다.
        assertThat(voices.allCached(List.of("h1", "h2", "h1"))).isTrue();
        assertThat(voices.allCached(List.of("h1", "missing"))).isFalse();
        assertThat(voices.allCached(List.of())).isFalse();
    }

    @Test
    void reading_cloudVoice_aLineIsSynthesizedOnceThenServedFromTheCache() throws Exception {
        var first = synthesize("{\"text\":\" 가지 마. \",\"voice\":\"F1\"}");
        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(first.getContentAsString()).path("audio_url").stringValue(null)).isEqualTo("https://example.test/voice.wav");
        assertThat(mapper.readTree(first.getContentAsString()).path("cached").booleanValue(false)).isFalse();
        var again = synthesize("{\"text\":\"가지 마.\",\"voice\":\"F1\"}");
        assertThat(mapper.readTree(again.getContentAsString()).path("cached").booleanValue(false)).isTrue();
        var status = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        assertThat(LenientJson.intValue(mapper.readTree(status.getContentAsString()).path("daily_used"))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_voice_cache", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT stage FROM reading_voice_cache", String.class))
                .as("만든 단계를 저장 기록에 남긴다").isEqualTo(GeminiVoiceEngine.ID);
    }

    @Test
    @DisplayName("line_id 로 요청하면 서버 대본의 글과 배역 목소리로 읽고 글로 요청한 것과 같은 저장본을 쓴다. 구간에 없는 줄·조각은 400 이다")
    void reading_cloudVoice_aLineIdIsReadWithTheServersScript() throws Exception {
        UUID script = scriptWithLine(user);
        UUID role = UUID.randomUUID();
        jdbc.update("INSERT INTO script_characters(id,script_id,name,sort_order,voice_preset) VALUES (?,?,'지호',0,'M1')", role, script);
        UUID line = UUID.randomUUID();
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,character_id,text) VALUES (?,?,1,'dialogue',?,'(웃으며) 가지 마.')",
                line, script, role);
        UUID mixed = UUID.randomUUID();
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,character_id,text,speech) VALUES (?,?,2,'dialogue',?,'고마워. Thanks.',?)",
                mixed, script, role, "\u27E6ko\u27E7고마워. \u27E6en\u27E7Thanks.");
        UUID session = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO reading_sessions(id,script_id,user_id,request_id,my_character_ids,mode,start_line_id,end_line_id,
                                             advance,record,status,current_line_id,started_at,updated_at)
                VALUES (?,?,?,?,CAST('{}' AS uuid[]),'read',?,?,'silence',true,'in_progress',?,now(),now())
                """, session, script, user, UUID.randomUUID(), line, mixed, line);

        assertThat(cached("{\"session_id\":\"%s\",\"line_id\":\"%s\"}".formatted(session, line))).isFalse();
        assertThat(cached("{\"text\":\"가지 마.\",\"voice\":\"M1\"}")).as("글로 요청하는 옛 앱").isTrue();
        assertThat(cached("{\"session_id\":\"%s\",\"line_id\":\"%s\",\"part\":1}".formatted(session, mixed))).isFalse();
        assertThat(cached("{\"text\":\"Thanks.\",\"voice\":\"M1\"}")).isTrue();

        for (String body : List.of("{\"session_id\":\"%s\",\"line_id\":\"%s\",\"part\":2}".formatted(session, mixed),
                "{\"session_id\":\"%s\",\"line_id\":\"%s\"}".formatted(session, UUID.randomUUID()),
                "{\"line_id\":\"%s\"}".formatted(line))) {
            var response = synthesize(body);
            assertThat(response.getStatus()).as(body).isEqualTo(400);
            assertThat(mapper.readTree(response.getContentAsString()).path("detail").stringValue(null)).isEqualTo("invalid_voice_request");
        }
    }

    private boolean cached(String body) throws Exception {
        var response = synthesize(body);
        assertThat(response.getStatus()).as(body).isEqualTo(200);
        return mapper.readTree(response.getContentAsString()).path("cached").booleanValue(false);
    }

    @Test
    void reading_cloudVoice_aLineOverFiveHundredCharsIsSynthesizedNotRejected() throws Exception {
        var response = synthesize("{\"text\":\"" + ("가".repeat(299) + ". ").repeat(2) + "\",\"voice\":\"F1\"}");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(response.getContentAsString()).path("cached").booleanValue(false)).isFalse();
    }

    @Test
    void reading_cloudVoice_emptyTooLongOrUnknownVoiceRequestsAreInvalid() throws Exception {
        for (String body : List.of("{\"text\":\"  \",\"voice\":\"F1\"}", "{\"text\":\"" + "가".repeat(5001) + "\",\"voice\":\"F1\"}",
                "{\"text\":\"가지 마\",\"voice\":\"X9\"}")) {
            var response = synthesize(body);
            assertThat(response.getStatus()).as(body).isEqualTo(400);
            assertThat(mapper.readTree(response.getContentAsString()).path("detail").stringValue(null)).isEqualTo("invalid_voice_request");
        }
    }

    @Test
    void reading_cloudVoice_aRequestWithoutVoiceIsInvalid() throws Exception {
        for (String body : List.of("{}", "{\"text\":\"가지 마\"}")) {
            var response = synthesize(body);
            assertThat(response.getStatus()).as(body).isEqualTo(400);
            assertThat(mapper.readTree(response.getContentAsString()).path("detail").stringValue(null)).isEqualTo("invalid_voice_request");
        }
    }

    @Test
    void reading_cloudVoice_withdrawnOrUndecidedConsentBlocksSynthesisUntilPrivacyV9Covers() throws Exception {
        UUID document = jdbc.queryForObject("SELECT id FROM consent_documents WHERE type='cloud_voice'", UUID.class);
        jdbc.update("INSERT INTO user_consents(id,user_id,document_id,action,occurred_at) VALUES (?,?,?,'declined',now() + interval '1 second')",
                UUID.randomUUID(), user, document);
        assertThat(consent()).isEqualTo("denied");
        var denied = synthesize("{\"text\":\"가지 마\",\"voice\":\"F1\"}");
        assertThat(denied.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(denied.getContentAsString()).path("detail").stringValue(null)).isEqualTo("cloud_voice_consent_required");

        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", user, document);
        assertThat(consent()).isEqualTo("undecided");

        UUID privacy = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,locale,title,body,required,published_at)
                VALUES (?,'privacy','v9','ko','privacy','privacy',true,?)
                """, privacy, OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        jdbc.update("INSERT INTO user_consents(id,user_id,document_id,action,occurred_at) VALUES (?,?,?,'granted',now())",
                UUID.randomUUID(), user, privacy);
        assertThat(consent()).isEqualTo("granted");
    }

    @Test
    void proStatusAndSynthesisUseOnlyThisAccountsKoreanCalendarMonth() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        YearMonth month = YearMonth.from(today);
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,300)", user, today);
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,9999)", user, month.atDay(1).minusDays(1));
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,9999)", user, month.plusMonths(1).atDay(1));
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", other);
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,80000)", other, today);
        var response = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.path("available").booleanValue(false)).isTrue();
        assertThat(LenientJson.intValue(body.path("daily_limit"))).isEqualTo(10_000);
        assertThat(LenientJson.intValue(body.path("daily_used"))).isEqualTo(300);
        assertThat(synthesize("{\"text\":\"Pro 새 대사\",\"voice\":\"F1\"}").getStatus()).isEqualTo(200);
        assertThat(voices.monthlyUsage(user, month)).isEqualTo(301);
    }

    @Test
    void proTenThousandthLineIsAllowedAndTheNextNewLineIs429ButCacheStillWorks() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,9999)", user, today);
        String body = "{\"text\":\"이번 달 마지막 줄\",\"voice\":\"F1\"}";
        assertThat(synthesize(body).getStatus()).isEqualTo(200);
        var blocked = synthesize("{\"text\":\"한도 다음 줄\",\"voice\":\"F1\"}");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentAsString()).contains("cloud_voice_monthly_limit");
        assertThat(mapper.readTree(synthesize(body).getContentAsString()).path("cached").booleanValue(false)).isTrue();
        assertThat(voices.monthlyUsage(user, YearMonth.from(today))).isEqualTo(10_000);
    }

    @Test
    void concurrentFinalRecordsDoNotExceedTheAccountsMonthlyCap() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        jdbc.update("INSERT INTO reading_voice_usage(user_id,day,lines) VALUES (?,?,9999)", user, today);
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (String hash : List.of("a".repeat(64), "b".repeat(64))) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return voices.recordSuccessWithinMonthlyCap(user, today,
                            new CloudVoiceRepository.CacheEntry(hash, "reading-voice/" + hash + ".wav"),
                            "test-model", "Kore", "gemini", 40, Instant.now(), 10_000);
                }));
            }
            start.countDown();
            int accepted = 0;
            for (var result : futures) if (result.get()) accepted++;
            assertThat(accepted).isEqualTo(1);
        }
        assertThat(voices.monthlyUsage(user, YearMonth.from(today))).isEqualTo(10_000);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fakes {
        @Bean @Primary VoiceModelStorage fakeVoiceModelStorage() {
            return new VoiceModelStorage() {
                public boolean configured() { return true; }
                public String downloadUrl(String key, int expiresInSeconds) { return "https://example.test/" + key; }
            };
        }
        @Bean @Primary VoiceEngine fakeVoiceEngine() {
            return new GeminiVoiceEngine((text, voice) -> new byte[] {1, 2}, "test-tts-model", "test-key");
        }
        @Bean @Primary CloudVoiceStorage fakeCloudVoiceStorage() {
            return new CloudVoiceStorage() {
                public boolean configured() { return true; }
                public void upload(String key, byte[] wav) {}
                public String playbackUrl(String key, int expiresInSeconds) { return "https://example.test/voice.wav"; }
            };
        }
    }
}
