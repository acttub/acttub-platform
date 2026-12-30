package com.acttub.actingapi.community.challenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.platform.web.CanonicalJson;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.MutableClock;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/** 챌린지 공개 HTTP 계약. 실제 Postgres를 쓰고 모델·스토리지 호출 없이 개설·노출을 검증한다. */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ADMIN_OPS_TOKEN=challenge-test-ops"})
@AutoConfigureMockMvc
@Import(MutableClock.Fixture.class)
class ChallengeIT {
    static final Instant NOW = Instant.parse("2026-09-23T03:00:00Z");
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired MutableClock clock;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    UUID user;
    String bearer;

    @BeforeEach void prepare() {
        clock.set(NOW);
        jdbc.execute("TRUNCATE users,challenges RESTART IDENTITY CASCADE");
        user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), user, user.toString());
        AccountFixtures.passGate(jdbc, user);
        bearer = "Bearer " + jwt.issueAccessToken(user).value();
    }

    @Test void challengeCreate_memberCanOpenASevenDayChallengeAndReadIt() throws Exception {
        JsonNode created = response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "  가지   마. ", "work", "창작", "duration_days", 7))), 201);
        assertThat(LenientJson.asText(created.path("line"))).isEqualTo("가지 마.");
        assertThat(LenientJson.asText(created.path("work"))).isEqualTo("창작");
        assertThat(LenientJson.asText(created.path("origin"))).isEqualTo("member");
        assertThat(LenientJson.asText(created.path("moderation"))).isEqualTo("visible");
        assertThat(LenientJson.asText(created.path("host_name"))).isEqualTo("테스트 배우");
        assertThat(LenientJson.asBoolean(created.path("is_host"))).isTrue();
        assertThat(LenientJson.asInt(created.path("entry_count"))).isZero();
        assertThat(created.path("participants")).isEmpty();
        assertThat(Instant.parse(LenientJson.asText(created.path("starts_at")))).isEqualTo(NOW);
        assertThat(Instant.parse(LenientJson.asText(created.path("ends_at")))).isEqualTo(Instant.parse("2026-09-30T03:00:00Z"));
        assertThat(response(get("/v2/challenges/{id}", LenientJson.asText(created.path("id"))), 200)).isEqualTo(created);
    }

    @Test void challengeCreate_keepsExistingRequestFingerprints(@Autowired CanonicalJson canonical) {
        var draft = new ChallengeRepository.Draft("line", "work", "role", "scene", 14);
        assertThat(canonical.bytes(draft)).isEqualTo("""
                {"line":"line","work":"work","character":"role","sceneNote":"scene","durationDays":14}"""
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test void challengeCreate_replayPrecedesQuotaAndChangedBodiesAreRejected() throws Exception {
        String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "line", "돌아와 줘.",
                "work", "창작", "duration_days", 14));
        JsonNode first = response(post("/v2/challenges").content(body), 201);
        for (String line : new String[]{"두 번째", "세 번째"}) {
            response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                    "request_id", UUID.randomUUID(), "line", line, "work", "창작", "duration_days", 7))), 201);
        }
        assertThat(response(post("/v2/challenges").content(body), 200)).isEqualTo(first);
        assertThat(LenientJson.asText(response(post("/v2/challenges").content(body.replace("돌아와 줘.", "다른 대사")), 422)
                .path("detail"))).isEqualTo("request_fingerprint_mismatch");
        assertThat(LenientJson.asText(response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "네 번째", "work", "창작", "duration_days", 7))), 429)
                .path("detail"))).isEqualTo("daily_challenge_limit");
        assertThat(Instant.parse(LenientJson.asText(first.path("ends_at")))).isEqualTo(Instant.parse("2026-10-07T03:00:00Z"));
    }

    @Test void challengeCreate_concurrentNormalizedDuplicateOnlyCreatesOneChallenge() throws Exception {
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var ready = new java.util.concurrent.CountDownLatch(2);
            var go = new java.util.concurrent.CountDownLatch(1);
            var requests = new java.util.ArrayList<java.util.concurrent.Future<org.springframework.mock.web.MockHttpServletResponse>>();
            for (String line : new String[]{"같은 대사", " 같은   대사 "}) {
                String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "line", line,
                        "work", "창작", "duration_days", 7));
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(go.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                    return mvc.perform(post("/v2/challenges").header("Authorization", bearer)
                            .header("X-Acttub-Client", "app/0.1.0").header("Accept-Language", "ko")
                            .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
                }));
            }
            assertThat(ready.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            go.countDown();
            var responses = new java.util.ArrayList<org.springframework.mock.web.MockHttpServletResponse>();
            for (var request : requests) responses.add(request.get(20, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(responses.stream().map(r -> r.getStatus())).containsExactlyInAnyOrder(201, 422);
            for (var r : responses) if (r.getStatus() == 422) {
                assertThat(LenientJson.asText(json.readTree(r.getContentAsString()).path("detail"))).isEqualTo("duplicate_challenge");
            }
        }
    }

    @Test void challengeCreate_quotaResetsAtKoreanMidnightAndEndedLinesCanBeOpenedAgain() throws Exception {
        clock.set(Instant.parse("2026-09-23T14:59:59Z"));
        for (int i=0; i<3; i++) create("오늘 대사 " + i, 201);
        create("하나 더", 429);
        clock.set(Instant.parse("2026-09-23T15:00:00Z"));
        create("다음 날 대사", 201);
        assertThat(LenientJson.asText(create("오늘 대사 0", 422).path("detail"))).isEqualTo("duplicate_challenge");
        clock.set(Instant.parse("2026-09-30T15:00:00Z"));
        create("오늘 대사 0", 201);
    }

    @Test void challengeCreate_countsUnicodeAfterNormalizationAndRejectsUnsupportedDuration() throws Exception {
        create("  " + "😀".repeat(200) + "  ", 201);
        assertThat(create("😀".repeat(201), 422).path("detail").isArray()).isTrue();
        assertThat(create("   ", 422).path("detail").isArray()).isTrue();
        assertThat(LenientJson.asText(response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "짧은 대사", "work", "창작", "duration_days", 10))), 422)
                .path("detail"))).isEqualTo("invalid_duration");
    }

    private JsonNode create(String line, int status) throws Exception {
        return response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", line, "work", "창작", "duration_days", 7))), status);
    }

    @Test void challengeBrowse_searchesLineAndWorkButNotCharacterAndSeparatesEndedTab() throws Exception {
        JsonNode first = create("달빛 아래서", 201);
        clock.advance(java.time.Duration.ofSeconds(1));
        JsonNode characterOnly = response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "떠나", "work", "창작", "character", "달빛", "duration_days", 7))), 201);
        clock.advance(java.time.Duration.ofSeconds(1));
        JsonNode workMatch = response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "기다려", "work", "달빛", "duration_days", 7))), 201);
        JsonNode search = response(get("/v2/challenges").param("tab", "latest").param("q", "달빛"), 200);
        assertThat(search.path("featured").isNull()).isTrue();
        assertThat(search.path("challenges").findValuesAsString("id"))
                .containsExactly(LenientJson.asText(workMatch.path("id")), LenientJson.asText(first.path("id")));
        JsonNode latest = response(get("/v2/challenges").param("tab", "latest"), 200);
        assertThat(latest.at("/featured/id")).isEqualTo(workMatch.path("id"));
        assertThat(latest.path("challenges").findValuesAsString("id"))
                .containsExactly(LenientJson.asText(characterOnly.path("id")), LenientJson.asText(first.path("id")));
        clock.advance(java.time.Duration.ofDays(8));
        JsonNode ended = response(get("/v2/challenges").param("tab", "ended"), 200);
        assertThat(ended.path("featured").isNull()).isTrue();
        assertThat(ended.path("challenges").findValuesAsString("id"))
                .containsExactly(LenientJson.asText(workMatch.path("id")), LenientJson.asText(characterOnly.path("id")), LenientJson.asText(first.path("id")));
        assertThat(response(get("/v2/challenges").param("tab", "latest"), 200).path("challenges")).isEmpty();
    }

    private JsonNode response(MockHttpServletRequestBuilder request, int expected) throws Exception {
        return response(request, expected, bearer);
    }

    @Test void challengeManagement_featuredDayIsUniqueAndModerationPreservesThePeriod() throws Exception {
        String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "origin", "team",
                "line", "오늘의 대사", "work", "창작", "duration_days", 7, "featured_on", "2026-09-23"));
        response(post("/v2/admin/challenges").content(body), 401);
        JsonNode team = response(post("/v2/admin/challenges").content(body), 201, "Bearer challenge-test-ops");
        assertThat(LenientJson.asText(team.path("origin"))).isEqualTo("team");
        assertThat(team.path("host_name").isNull()).isTrue();
        assertThat(response(post("/v2/admin/challenges").content(body), 200, "Bearer challenge-test-ops")).isEqualTo(team);
        assertThat(response(get("/v2/challenges"), 200).at("/featured/id")).isEqualTo(team.path("id"));
        assertThat(LenientJson.asText(response(post("/v2/admin/challenges").content(json.writeValueAsString(Map.of("request_id", UUID.randomUUID(),
                "line", "겹친 선정", "work", "창작", "duration_days", 7, "featured_on", "2026-09-23"))), 422, "Bearer challenge-test-ops")
                .path("detail"))).isEqualTo("featured_date_conflict");
        assertThat(LenientJson.asText(response(post("/v2/admin/challenges").content(body.replace("오늘의 대사", "바뀐 대사")), 422, "Bearer challenge-test-ops")
                .path("detail"))).isEqualTo("request_fingerprint_mismatch");
        assertThat(LenientJson.asText(response(post("/v2/admin/challenges").content(body.replace("\"duration_days\":7", "\"duration_days\":10")), 422, "Bearer challenge-test-ops")
                .path("detail"))).isEqualTo("invalid_duration");
        String path = "/v2/admin/challenges/" + LenientJson.asText(team.path("id")) + "/moderation";
        response(patch(path).content("{\"moderation\":\"review\"}"), 200, "Bearer challenge-test-ops");
        response(get("/v2/challenges/{id}", LenientJson.asText(team.path("id"))), 404);
        assertThat(response(get("/v2/challenges"), 200).path("featured").isNull()).isTrue();
        clock.advance(java.time.Duration.ofDays(8));
        response(patch(path).content("{\"moderation\":\"visible\"}"), 200, "Bearer challenge-test-ops");
        assertThat(response(get("/v2/challenges").param("tab", "ended"), 200).at("/challenges/0/id")).isEqualTo(team.path("id"));
        assertThat(LenientJson.asText(response(patch("/v2/admin/challenges/{id}/moderation", UUID.randomUUID())
                .content("{\"moderation\":\"visible\"}"), 404, "Bearer challenge-test-ops").path("detail")))
                .isEqualTo("challenge_not_found");
    }

    @Test void challengeAccess_requiresAnAppMemberInAnyLanguage() throws Exception {
        var web = mvc.perform(get("/v2/challenges").header("Authorization", bearer)
                .header("X-Acttub-Client", "web/0.1.0").header("Accept-Language", "ko"))
                .andReturn().getResponse();
        assertThat(web.getStatus()).isEqualTo(403);
        assertThat(LenientJson.asText(json.readTree(web.getContentAsString()).path("detail"))).isEqualTo("member_only");
        var english = mvc.perform(get("/v2/challenges").header("Authorization", bearer)
                .header("X-Acttub-Client", "app/0.1.0").header("Accept-Language", "en"))
                .andReturn().getResponse();
        assertThat(english.getStatus()).isEqualTo(200);
        jdbc.update("UPDATE user_identities SET provider='guest' WHERE user_id=?", user);
        assertThat(LenientJson.asText(response(get("/v2/challenges"), 403).path("detail"))).isEqualTo("member_only");
    }

    @Test void challengeCreate_withdrawalBeforeTheWritePreventsALateChallenge() throws Exception {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "line", "늦은 개설",
                "work", "창작", "duration_days", 7));
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var response = transaction.execute(status -> {
                int locker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, user);
                var request = executor.submit(() -> mvc.perform(post("/v2/challenges").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer).header("X-Acttub-Client", "app/0.1.0")
                        .header("Accept-Language", "ko").content(body)).andReturn().getResponse());
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(() ->
                        jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                                Boolean.class, locker));
                jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", user);
                return request;
            }).get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(LenientJson.asText(json.readTree(response.getContentAsString()).path("detail"))).isEqualTo("account_deactivated");
        }
        jdbc.update("UPDATE users SET status='active',deactivated_at=NULL WHERE id=?", user);
        assertThat(response(get("/v2/challenges"), 200).path("challenges")).isEmpty();
        assertThat(response(get("/v2/challenges"), 200).path("featured").isNull()).isTrue();
    }

    private JsonNode response(MockHttpServletRequestBuilder request, int expected, String authorization) throws Exception {
        var result = mvc.perform(request.header("Authorization", authorization).header("X-Acttub-Client", "app/0.1.0")
                .header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)).andReturn();
        var response = result.getResponse();
        assertThat(response.getStatus()).as("%s (%s)", response.getContentAsString(), result.getResolvedException()).isEqualTo(expected);
        return response.getContentAsString().isBlank() ? json.nullNode() : json.readTree(response.getContentAsString());
    }

    @Test void challengeBrowse_countsPublicEntriesGloballyButFiltersPeopleAndSearchForTheViewer() throws Exception {
        UUID challenge = UUID.fromString(LenientJson.asText(create("같이 읽을 장면", 201).path("id")));
        UUID other = UUID.fromString(LenientJson.asText(create("내 비공개 참여", 201).path("id")));
        UUID blocked = actor("가려진 배우");
        UUID nina = actor("니나");
        likes(entry(challenge, blocked, "public", "visible"), 2);
        likes(entry(challenge, blocked, "public", "visible"), 1);
        likes(entry(challenge, nina, "public", "visible"), 4);
        likes(entry(challenge, actor("비공개 배우"), "private", "visible"), 5);
        likes(entry(challenge, actor("확인 중 배우"), "public", "hidden_by_report"), 5);
        UUID purged = entry(challenge, actor("파기 배우"), "public", "visible");
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=(SELECT video_id FROM challenge_entries WHERE id=?)", purged);
        UUID withdrawn = actor("탈퇴 배우");
        entry(challenge, withdrawn, "public", "visible");
        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", withdrawn);
        entry(other, user, "private", "visible");
        jdbc.update("INSERT INTO user_blocks(id,blocker_id,blocked_id) VALUES (?,?,?)", UUID.randomUUID(), user, blocked);

        JsonNode detail = response(get("/v2/challenges/{id}", challenge), 200);
        assertThat(LenientJson.asLong(detail.path("entry_count"))).isEqualTo(3);
        assertThat(LenientJson.asLong(detail.path("like_sum"))).isEqualTo(7);
        assertThat(detail.path("participants").findValuesAsString("name")).containsExactly("니나");
        assertThat(LenientJson.asLong(detail.path("more_count"))).isZero();
        assertThat(detail.at("/participants/0/photo_url").isNull()).isTrue();
        assertThat(detail.toString()).doesNotContain("bio");
        assertThat(LenientJson.asText(response(get("/v2/challenges").param("tab", "popular"), 200).at("/featured/id")))
                .isEqualTo(challenge.toString());
        assertThat(response(get("/v2/challenges").param("q", "니나"), 200).path("challenges").findValuesAsString("id"))
                .containsExactly(challenge.toString());
        assertThat(response(get("/v2/challenges").param("q", "가려진"), 200).path("challenges")).isEmpty();
        assertThat(response(get("/v2/challenges").param("q", "니"), 200).path("challenges").findValuesAsString("id"))
                .containsExactly(challenge.toString());
        assertThat(response(get("/v2/challenges").param("q", " "), 200)).isEqualTo(response(get("/v2/challenges"), 200));
        jdbc.update("DELETE FROM user_blocks");
        jdbc.update("INSERT INTO user_blocks(id,blocker_id,blocked_id) VALUES (?,?,?)", UUID.randomUUID(), blocked, user);
        assertThat(response(get("/v2/challenges").param("q", "가려진"), 200).path("challenges")).isEmpty();
        JsonNode mine = response(get("/v2/challenges").param("tab", "mine"), 200);
        assertThat(mine.path("featured").isNull()).isTrue();
        assertThat(mine.path("challenges").findValuesAsString("id")).containsExactly(other.toString());
    }

    private UUID actor(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        AccountFixtures.completeProfile(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name=? WHERE user_id=?", name, id);
        return id;
    }

    @Test void challengeDelete_keepsCreationHistoryAndCannotDeleteAnEverEnteredChallenge() throws Exception {
        String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "line", "지울 대사",
                "work", "창작", "duration_days", 7));
        JsonNode created = response(post("/v2/challenges").content(body), 201);
        String id = LenientJson.asText(created.path("id"));
        UUID stranger = actor("다른 배우");
        AccountFixtures.grantAllConsents(jdbc, stranger);
        assertThat(LenientJson.asText(response(delete("/v2/challenges/{id}", id), 404, "Bearer " + jwt.issueAccessToken(stranger).value())
                .path("detail"))).isEqualTo("challenge_not_found");
        response(delete("/v2/challenges/{id}", id), 204);
        response(delete("/v2/challenges/{id}", id), 204);
        response(get("/v2/challenges/{id}", id), 404);
        assertThat(response(post("/v2/challenges").content(body), 200).path("id")).isEqualTo(created.path("id"));
        create("삭제해도 한도에 남음", 201);
        UUID entered = UUID.fromString(LenientJson.asText(create("참여 이력이 있는 대사", 201).path("id")));
        UUID entry = entry(entered, stranger, "public", "visible");
        assertThat(LenientJson.asText(response(delete("/v2/challenges/{id}", entered), 422).path("detail")))
                .isEqualTo("challenge_has_entries");
        jdbc.update("UPDATE challenge_entries SET status='deleted',video_id=NULL,caption=NULL,deleted_at=now() WHERE id=?", entry);
        assertThat(LenientJson.asText(response(delete("/v2/challenges/{id}", entered), 422).path("detail")))
                .isEqualTo("challenge_has_entries");
        assertThat(LenientJson.asText(create("네 번째는 안 됨", 429).path("detail"))).isEqualTo("daily_challenge_limit");
    }

    private UUID entry(UUID challenge, UUID owner, String visibility, String status) {
        UUID video = UUID.randomUUID();
        jdbc.update("INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms) VALUES (?,?,?,'video/mp4',100,30000)",
                video, owner, "videos/" + video);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries(id,challenge_id,user_id,video_id,visibility,status,request_id,
                                              request_fingerprint,published_at)
                VALUES (?,?,?,?,?,?,?, ?,CASE WHEN ?='public' THEN now() ELSE NULL END)
                """, id, challenge, owner, video, visibility, status, UUID.randomUUID(), "0".repeat(64), visibility);
        return id;
    }

    private void likes(UUID entry, int count) {
        for (int i=0; i<count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
            jdbc.update("INSERT INTO entry_likes(id,entry_id,user_id) VALUES (?,?,?)", UUID.randomUUID(), entry, id);
        }
    }

    @Test void challengeBrowse_pagesTwentyCardsWithoutRepeatingThePinnedChallenge() throws Exception {
        var ids = new java.util.ArrayList<String>();
        for (int i=0; i<26; i++) {
            clock.advance(java.time.Duration.ofSeconds(1));
            var created = response(post("/v2/admin/challenges").content(json.writeValueAsString(Map.of(
                    "request_id", UUID.randomUUID(), "line", "페이지 대사 " + i, "work", "창작", "duration_days", 7))),
                    201, "Bearer challenge-test-ops");
            ids.add(LenientJson.asText(created.path("id")));
        }
        JsonNode first = response(get("/v2/challenges").param("tab", "latest"), 200);
        assertThat(first.path("challenges")).hasSize(20);
        assertThat(LenientJson.asText(first.at("/featured/id"))).isEqualTo(ids.getLast());
        assertThat(first.path("next_cursor").isString()).isTrue();
        JsonNode second = response(get("/v2/challenges").param("tab", "latest")
                .param("cursor", LenientJson.asText(first.path("next_cursor"))), 200);
        assertThat(second.path("challenges")).hasSize(5);
        assertThat(second.path("next_cursor").isNull()).isTrue();
        var seen = new java.util.ArrayList<String>();
        seen.add(LenientJson.asText(first.at("/featured/id")));
        seen.addAll(first.path("challenges").findValuesAsString("id"));
        seen.addAll(second.path("challenges").findValuesAsString("id"));
        java.util.Collections.reverse(ids);
        assertThat(seen).containsExactlyElementsOf(ids);
        assertThat(response(get("/v2/challenges").param("tab", "latest").param("q", "다른 검색")
                .param("cursor", LenientJson.asText(first.path("next_cursor"))), 422).path("detail").isArray()).isTrue();
        assertThat(response(get("/v2/challenges").param("cursor", "not-a-cursor"), 422).path("detail").isArray()).isTrue();
    }

    @Test void challengeBrowse_usesTheLatestPastSelectionThenPublicEntryCountAndNeverPinsTomorrowEarly() throws Exception {
        UUID popular = UUID.fromString(LenientJson.asText(response(post("/v2/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", "참여 많은 장면", "work", "창작", "duration_days", 14))), 201)
                .path("id")));
        entry(popular, actor("참여자 하나"), "public", "visible");
        entry(popular, actor("참여자 둘"), "public", "visible");
        UUID yesterday = team("어제 선정", "2026-09-22");
        clock.advance(java.time.Duration.ofSeconds(1));
        UUID tomorrow = team("내일 선정", "2026-09-24");
        assertThat(LenientJson.asText(response(get("/v2/challenges"), 200).at("/featured/id"))).isEqualTo(yesterday.toString());
        clock.advance(java.time.Duration.ofDays(1));
        assertThat(LenientJson.asText(response(get("/v2/challenges"), 200).at("/featured/id"))).isEqualTo(tomorrow.toString());
        clock.advance(java.time.Duration.ofDays(7));
        assertThat(LenientJson.asText(response(get("/v2/challenges"), 200).at("/featured/id"))).isEqualTo(popular.toString());
        assertThat(response(get("/v2/challenges").param("tab", "ended"), 200).path("featured").isNull()).isTrue();
    }

    private UUID team(String line, String day) throws Exception {
        return UUID.fromString(LenientJson.asText(response(post("/v2/admin/challenges").content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "line", line, "work", "창작", "duration_days", 7, "featured_on", day))),
                201, "Bearer challenge-test-ops").path("id")));
    }

}
