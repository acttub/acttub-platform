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
import com.acttub.actingapi.reading.reading.app.VoiceSynthesizer;
import com.acttub.actingapi.reading.reading.app.VoiceTagRepository;
import com.acttub.actingapi.support.AccountFixtures;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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
    @Autowired VoiceTagRepository tags;
    String bearer;
    UUID user;
    /** 가짜 합성기가 받은 글(SOMA-1231 — 말투 태그가 붙었는지 본다). */
    static final List<String> PROMPTS = new java.util.concurrent.CopyOnWriteArrayList<>();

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
        PROMPTS.clear();
    }

    // ── SOMA-1231: 상대역 말투 ──

    /** 배역 하나와 그 대사 한 줄의 대본. 줄 id 를 준다. */
    private UUID scriptWithDialogue(UUID owner, UUID script, String text) {
        UUID character = UUID.randomUUID();
        UUID line = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO scripts(id,user_id,title,raw_text,raw_hash,source,request_id,request_fingerprint)
                VALUES (?,?,'대본','원문',repeat('0',64),'paste',?,?)
                """, script, owner, UUID.randomUUID(), "f".repeat(64));
        jdbc.update("INSERT INTO script_characters(id,script_id,name,sort_order) VALUES (?,?,'지호',0)", character, script);
        jdbc.update("INSERT INTO script_lines(id,script_id,ordinal,kind,character_id,text) VALUES (?,?,1,'dialogue',?,?)",
                line, script, character, text);
        return line;
    }

    private org.springframework.mock.web.MockHttpServletResponse patchScript(UUID script, String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/v2/reading/scripts/" + script)
                .header("Authorization", bearer).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
    }

    @Test
    void reading_cloudVoice_scriptToneIsNeutralUntilPatched() throws Exception {
        UUID script = UUID.randomUUID();
        scriptWithDialogue(user, script, "가지 마.");
        var shown = mvc.perform(get("/v2/reading/scripts/" + script).header("Authorization", bearer)).andReturn().getResponse();
        assertThat(mapper.readTree(shown.getContentAsString()).path("voice_tone").stringValue(null)).isEqualTo("neutral");

        var scene = patchScript(script, "{\"voice_tone\":\"scene\"}");
        assertThat(scene.getStatus()).isEqualTo(200);
        assertThat(mapper.readTree(scene.getContentAsString()).path("voice_tone").stringValue(null)).isEqualTo("scene");
        // 키가 없거나 null 이면 그대로다.
        var kept = patchScript(script, "{\"title\":\"새 제목\",\"voice_tone\":null}");
        assertThat(mapper.readTree(kept.getContentAsString()).path("voice_tone").stringValue(null)).isEqualTo("scene");
        assertThat(patchScript(script, "{\"voice_tone\":\"loud\"}").getStatus()).isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT voice_tone FROM scripts WHERE id=?", String.class, script)).isEqualTo("scene");
    }

    @Test
    void reading_cloudVoice_toneTagsAreKeptPerLineAndOnlyForMyLines() {
        UUID script = UUID.randomUUID();
        UUID line = scriptWithDialogue(user, script, "가지 마.");
        jdbc.update("UPDATE scripts SET voice_tone='scene' WHERE id=?", script);
        Instant now = Instant.parse("2026-12-08T00:00:00Z");

        assertThat(tags.lineTones(user, List.of(line)).get(line))
                .isEqualTo(new VoiceTagRepository.LineTone(script, "scene", "가지 마.", null, null));
        tags.save(java.util.Map.of(line, new VoiceTagRepository.StoredTag("a".repeat(64), "quiet, pleading")), "m1", now);
        tags.save(java.util.Map.of(line, new VoiceTagRepository.StoredTag("b".repeat(64), "cold, firm")), "m2", now);
        assertThat(tags.lineTones(user, List.of(line)).get(line).stored())
                .isEqualTo(new VoiceTagRepository.StoredTag("b".repeat(64), "cold, firm"));
        assertThat(jdbc.queryForObject("SELECT model FROM reading_voice_tags WHERE line_id=?", String.class, line)).isEqualTo("m2");

        // 남의 줄은 보이지 않는다. 그사이 지워진 줄의 태그는 넣지 않고 나머지는 넣는다.
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", other);
        assertThat(tags.lineTones(other, List.of(line))).isEmpty();
        UUID second = scriptWithDialogue(user, UUID.randomUUID(), "놔.");
        var batch = new java.util.LinkedHashMap<UUID, VoiceTagRepository.StoredTag>();
        batch.put(UUID.randomUUID(), new VoiceTagRepository.StoredTag("c".repeat(64), "warm"));
        batch.put(second, new VoiceTagRepository.StoredTag("d".repeat(64), "flat"));
        tags.save(batch, "m3", now);
        assertThat(tags.tags(List.of(second))).containsOnlyKeys(second);
        // 줄을 지우면 태그도 지워진다.
        jdbc.update("DELETE FROM script_lines WHERE id=?", line);
        assertThat(tags.tags(List.of(line))).isEmpty();
    }

    @Test
    void reading_cloudVoice_lineIdAddsTheScriptToneTagAndOldRequestsStayPlain() throws Exception {
        UUID line = scriptWithDialogue(user, UUID.randomUUID(), "가지 마.");

        var toned = synthesize("{\"text\":\"가지 마.\",\"voice\":\"F1\",\"line_id\":\"" + line + "\"}");
        assertThat(toned.getStatus()).isEqualTo(200);
        assertThat(PROMPTS).containsExactly("[calm, even, neutral tone] 가지 마.");
        // 줄 id 가 없는 옛 앱은 태그 없이, 말투 음성과 섞이지 않게 따로 만든다.
        assertThat(synthesize("{\"text\":\"가지 마.\",\"voice\":\"F1\"}").getStatus()).isEqualTo(200);
        assertThat(PROMPTS).containsExactly("[calm, even, neutral tone] 가지 마.", "가지 마.");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reading_voice_cache", Long.class)).isEqualTo(2L);

        // 남의 줄·모르는 값은 없는 것과 같다 — 태그 없는 저장본을 준다.
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", other);
        UUID othersLine = scriptWithDialogue(other, UUID.randomUUID(), "가지 마.");
        for (String id : List.of(othersLine.toString(), "not-a-uuid")) {
            var plain = synthesize("{\"text\":\"가지 마.\",\"voice\":\"F1\",\"line_id\":\"" + id + "\"}");
            assertThat(mapper.readTree(plain.getContentAsString()).path("cached").booleanValue(false)).isTrue();
        }
        assertThat(PROMPTS).hasSize(2);
    }

    @Test
    void statusHasContractShape() throws Exception {
        var response = mvc.perform(get("/v2/reading/voice/status").header("Authorization", bearer)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode body = mapper.readTree(response.getContentAsString());
        assertThat(body.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder(
                "available", "free_until", "consent", "daily_limit", "daily_used", "reason", "pro_only");
        assertThat(body.path("available").booleanValue(false)).isTrue();
        assertThat(body.path("reason").stringValue(null)).isEqualTo("pro");
        assertThat(body.path("pro_only").booleanValue(false)).isFalse();
        assertThat(body.path("free_until").isNull()).isTrue();
        assertThat(body.path("consent").stringValue(null)).isEqualTo("granted");
        // Pro 에게 daily_limit 칸은 계정별 월 한도를 담는다(SOMA-949).
        assertThat(LenientJson.intValue(body.path("daily_limit"))).isEqualTo(10_000);
        assertThat(LenientJson.intValue(body.path("daily_used"))).isZero();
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
        assertThat(voices.firstReadingScript(user, first)).isTrue();
        assertThat(voices.firstReadingScript(user, second)).isTrue();

        // 다른 사람의 리딩은 내 첫 리딩을 막지 않는다.
        UUID other = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", other);
        UUID othersScript = scriptWithLine(other);
        readingSession(other, othersScript, Instant.parse("2026-11-01T00:00:00Z"));

        UUID firstSession = readingSession(user, first, Instant.parse("2026-11-02T00:00:00Z"));
        assertThat(voices.firstReadingSession(user, firstSession)).isTrue();
        // 한 번 읽은 계정은 새 대본도 첫 리딩이 아니다.
        assertThat(voices.firstReadingScript(user, second)).isFalse();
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
    void reading_cloudVoice_cachedAmongGivesOnlySavedLines() {
        jdbc.update("INSERT INTO reading_voice_cache(hash,model,voice,byte_size,created_at) VALUES ('h1','m','Kore',4,now()),('h2','m','Kore',4,now())");
        // SOMA-1056: 재연습 회차는 상대 대사가 전부 저장돼 있어야 연다 — 서비스가 줄마다 저장된 열쇠가 있는지 본다.
        assertThat(voices.cachedAmong(List.of("h1", "h2", "h1"))).containsExactlyInAnyOrder("h1", "h2");
        assertThat(voices.cachedAmong(List.of("h1", "missing"))).containsExactly("h1");
        assertThat(voices.cachedAmong(List.of())).isEmpty();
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
                            "test-model", "Kore", 40, Instant.now(), 10_000);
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
        @Bean @Primary VoiceSynthesizer fakeVoiceSynthesizer() {
            return (text, voice) -> {
                PROMPTS.add(text);
                return new byte[] {1, 2};
            };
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
