package com.acttub.actingapi.community.challenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.community.challenge.app.EntryMedia;
import com.acttub.actingapi.community.challenge.app.EntryModerationRepository;
import com.acttub.actingapi.community.challenge.app.EntryModerationVerdict;
import com.acttub.actingapi.community.challenge.app.EntryMosaicWorker;
import com.acttub.actingapi.community.challenge.app.EntryMosaics;
import com.acttub.actingapi.community.challenge.app.EntryRepository;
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

/**
 * 참여·랭킹·피드·조회수·종료 랭킹·P03 (challenge.entry, challenge.browse). 실제 HTTP 와 Postgres 를 쓰고 객체 저장소의
 * 길이 측정만 대체한다 — 기기가 적은 길이와 실제 길이를 따로 줄 수 있게.
 */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ADMIN_OPS_TOKEN=entry-test-ops"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, ChallengeEntryIT.Media.class})
class ChallengeEntryIT {
    static final Instant NOW = Instant.parse("2026-09-23T03:00:00Z");

    private static final String INVALID_CURSOR = "{\"detail\":[{\"type\":\"value_error\",\"loc\":[\"query\",\"cursor\"],"
            + "\"msg\":\"Value error, invalid cursor\",\"input\":\"not-a-cursor\",\"ctx\":{\"error\":{}}}]}";

    @TestConfiguration
    static class Media {
        static final Map<String, Integer> ACTUAL = new ConcurrentHashMap<>();
        @Bean @Primary EntryMedia stubEntryMedia() {
            return new EntryMedia() {
                @Override public int durationMs(String objectKey) { return ACTUAL.getOrDefault(objectKey, 30_000); }
                @Override public String playbackUrl(String objectKey) { return "https://play.test/" + objectKey; }
            };
        }
        /** 얼굴을 찾는가 — 거짓이면 모자이크본을 만들지 못한다. */
        static volatile boolean FACE = true;
        static final List<String> RENDERED = new java.util.concurrent.CopyOnWriteArrayList<>();
        @Bean @Primary EntryMosaics stubEntryMosaics() {
            return new EntryMosaics() {
                @Override public boolean available() { return true; }
                @Override public boolean render(String objectKey, String mosaicKey) {
                    if (!FACE) return false;
                    RENDERED.add(mosaicKey);
                    return true;
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired MutableClock clock;
    @Autowired EntryRepository entryRepository;
    @Autowired EntryMosaicWorker mosaicWorker;
    @Autowired EntryModerationRepository moderations;
    UUID user;
    String bearer;

    @BeforeEach void prepare() {
        clock.set(NOW);
        Media.ACTUAL.clear();
        Media.FACE = true;
        Media.RENDERED.clear();
        jdbc.execute("TRUNCATE users,challenges,upload_intents RESTART IDENTITY CASCADE");
        user = member("나");
        bearer = token(user);
    }

    // ── 얼굴 모자이크 ───────────────────────────────────────────────────────

    @Test void faceMosaic_everyoneSeesTheReadyMosaicAndOnlyTheOwnerGetsTheOriginal() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        JsonNode entry = response(post("/v2/challenges/{id}/entries", challenge).content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "video_id", video, "visibility", "public", "face_mosaic", true))), 201);
        String id = LenientJson.asText(entry.path("id"));
        assertThat(LenientJson.asBoolean(entry.path("face_mosaic"))).isTrue();
        assertThat(LenientJson.asText(entry.path("mosaic_status"))).isEqualTo("pending");
        assertThat(LenientJson.asText(entry.path("playback_url"))).isEqualTo("https://play.test/videos/" + video);
        assertThat(entry.path("original_playback_url").isNull()).isTrue();
        String other = token(member("다른 배우"));
        // 준비 전에는 다른 사람에게 어디서도 보이지 않는다.
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200, other).path("entries")).isEmpty();
        assertThat(response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200, other).path("entries")).isEmpty();
        response(get("/v2/entries/{id}", id), 404, other);
        response(get("/v2/public/entries/{id}", id), 404, other);
        assertThat(LenientJson.asInt(response(get("/v2/challenges/{id}", challenge), 200).path("entry_count"))).isZero();
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", id), 200).path("playback_url"))).isEqualTo("https://play.test/videos/" + video);

        assertThat(mosaicWorker.runOnce()).isTrue();
        assertThat(mosaicWorker.runOnce()).isFalse();
        String mosaic = jdbc.queryForObject("SELECT mosaic_key FROM challenge_entries WHERE id=?::uuid", String.class, id);
        assertThat(mosaic).startsWith("videos/" + video + ".mosaic-" + id + "-");
        assertThat(Media.RENDERED).containsExactly(mosaic);
        JsonNode page = response(get("/v2/challenges/{id}/entries", challenge), 200, other);
        assertThat(ids(page)).containsExactly(id);
        assertThat(LenientJson.asText(page.path("entries").get(0).path("playback_url"))).isEqualTo("https://play.test/" + mosaic);
        assertThat(page.path("entries").get(0).path("original_playback_url").isNull()).isTrue();
        JsonNode seen = response(get("/v2/entries/{id}", id), 200, other);
        assertThat(LenientJson.asText(seen.path("playback_url"))).isEqualTo("https://play.test/" + mosaic);
        assertThat(seen.path("original_playback_url").isNull()).isTrue();
        response(get("/v2/public/entries/{id}", id), 200, other);
        // 본인도 모자이크본으로 보고, 원본 주소는 따로 받는다.
        JsonNode own = response(get("/v2/entries/{id}", id), 200);
        assertThat(LenientJson.asText(own.path("playback_url"))).isEqualTo("https://play.test/" + mosaic);
        assertThat(LenientJson.asText(own.path("original_playback_url"))).isEqualTo("https://play.test/videos/" + video);
        JsonNode ownCard = response(get("/v2/challenges/{id}/entries", challenge), 200).path("entries").get(0);
        assertThat(LenientJson.asText(ownCard.path("playback_url"))).isEqualTo("https://play.test/" + mosaic);
        assertThat(LenientJson.asText(ownCard.path("original_playback_url"))).isEqualTo("https://play.test/videos/" + video);
        JsonNode mine = response(get("/v2/me/challenge-entries"), 200).path("entries").get(0);
        assertThat(LenientJson.asText(mine.path("mosaic_status"))).isEqualTo("ready");
        assertThat(LenientJson.asText(mine.path("playback_url"))).isEqualTo("https://play.test/" + mosaic);
        assertThat(LenientJson.asText(mine.path("original_playback_url"))).isEqualTo("https://play.test/videos/" + video);

        // 끄면 원본이 공개되고 사본은 정리 장부로 간다.
        JsonNode off = response(patch("/v2/entries/{id}", id).content("{\"face_mosaic\":false}"), 200);
        assertThat(LenientJson.asBoolean(off.path("face_mosaic"))).isFalse();
        assertThat(off.path("mosaic_status").isNull()).isTrue();
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", id), 200, other).path("playback_url"))).isEqualTo("https://play.test/videos/" + video);
        assertThat(LenientJson.asText(off.path("playback_url"))).isEqualTo("https://play.test/videos/" + video);
        assertThat(off.path("original_playback_url").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_cleanup_operations WHERE kind='object_delete'", Integer.class))
                .isPositive();

        // 다시 켜면 다른 파일로 만든다 — 장부가 앞 사본을 늦게 지워도 새 사본은 남는다.
        response(patch("/v2/entries/{id}", id).content("{\"face_mosaic\":true}"), 200);
        assertThat(mosaicWorker.runOnce()).isTrue();
        String remade = jdbc.queryForObject("SELECT mosaic_key FROM challenge_entries WHERE id=?::uuid", String.class, id);
        assertThat(Media.RENDERED).containsExactly(mosaic, remade).doesNotHaveDuplicates();
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", id), 200, other).path("playback_url"))).isEqualTo("https://play.test/" + remade);
    }

    @Test void faceMosaic_aVideoWithoutAFaceIsPublishedAsTheOriginalOnlyWhenTheModerationAgrees() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        JsonNode entry = enter(challenge, video, "private", 201);
        String id = LenientJson.asText(entry.path("id"));
        assertThat(LenientJson.asBoolean(entry.path("face_mosaic"))).isFalse();
        assertThat(entry.path("mosaic_status").isNull()).isTrue();
        // 나중에 공개로 바꾸며 모자이크를 켠다.
        Media.FACE = false;
        JsonNode published = response(patch("/v2/entries/{id}", id).content("{\"visibility\":\"public\",\"face_mosaic\":true}"), 200);
        assertThat(LenientJson.asText(published.path("visibility"))).isEqualTo("public");
        assertThat(LenientJson.asText(published.path("mosaic_status"))).isEqualTo("pending");
        assertThat(mosaicWorker.runOnce()).isTrue();
        assertThat(mosaicWorker.runOnce()).isFalse();
        assertThat(Media.RENDERED).isEmpty();
        // AI 검사가 아직 답하지 않았다 — 공개하지 않고 본인에게 묻는다. 옛 앱은 failed 로 읽는다.
        String other = token(member("다른 배우"));
        JsonNode asked = response(get("/v2/me/challenge-entries"), 200).path("entries").get(0);
        assertThat(LenientJson.asBoolean(asked.path("face_mosaic"))).isTrue();
        assertThat(LenientJson.asText(asked.path("mosaic_status"))).isEqualTo("failed");
        assertThat(LenientJson.asText(asked.path("mosaic_failure"))).isEqualTo("no_face");
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200, other).path("entries")).isEmpty();
        response(get("/v2/entries/{id}", id), 404, other);
        response(get("/v2/public/entries/{id}", id), 404, other);

        // 검사도 얼굴이 없다고 하면 모자이크를 끄고 원본으로 공개한다.
        moderations.judged(moderations.claim(3, NOW), new EntryModerationVerdict(EntryModerationVerdict.Decision.PASS, "none", null, false),
                "m", NOW);
        JsonNode mine = edit(id, Map.of("caption", "그대로"), 200);
        assertThat(LenientJson.asBoolean(mine.path("face_mosaic"))).isFalse();
        assertThat(mine.path("mosaic_status").isNull()).isTrue();
        assertThat(mine.path("mosaic_failure").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT mosaic_key FROM challenge_entries WHERE id=?::uuid", String.class, id)).isNull();
        JsonNode page = response(get("/v2/challenges/{id}/entries", challenge), 200, other);
        assertThat(ids(page)).containsExactly(id);
        assertThat(LenientJson.asText(page.path("entries").get(0).path("playback_url"))).isEqualTo("https://play.test/videos/" + video);
        JsonNode seen = response(get("/v2/entries/{id}", id), 200, other);
        assertThat(LenientJson.asText(seen.path("playback_url"))).isEqualTo("https://play.test/videos/" + video);
        assertThat(seen.path("original_playback_url").isNull()).isTrue();
        response(get("/v2/public/entries/{id}", id), 200, other);
    }

    @Test void faceMosaic_theOwnerCanPublishTheOriginalWhenNoFaceWasFoundButTheModerationSawOne() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        Media.FACE = false;
        String id = LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "video_id", video, "visibility", "public", "face_mosaic", true))), 201)
                .path("id"));
        moderations.judged(moderations.claim(3, NOW), new EntryModerationVerdict(EntryModerationVerdict.Decision.PASS, "none", null, true),
                "m", NOW);
        assertThat(mosaicWorker.runOnce()).isTrue();
        String other = token(member("다른 배우"));
        response(get("/v2/entries/{id}", id), 404, other);
        assertThat(LenientJson.asText(response(get("/v2/me/challenge-entries"), 200).path("entries").get(0).path("mosaic_failure")))
                .isEqualTo("no_face");

        JsonNode off = response(patch("/v2/entries/{id}", id).content("{\"face_mosaic\":false}"), 200);
        assertThat(off.path("mosaic_failure").isNull()).isTrue();
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", id), 200, other).path("playback_url")))
                .isEqualTo("https://play.test/videos/" + video);
    }

    @Test void faceMosaic_aLateNoFaceResultLeavesAnEntryTheOwnerChangedMeanwhile() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        String id = LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "video_id", video, "visibility", "public", "face_mosaic", true))), 201)
                .path("id"));
        var stale = entryRepository.claimMosaic(3, NOW);
        assertThat(stale).isNotNull();
        // 그사이 본인이 끄고 다시 켰다 — 시도 수가 0으로 돌아가 늦게 온 결과는 이 참여작을 바꾸지 않는다.
        response(patch("/v2/entries/{id}", id).content("{\"face_mosaic\":false}"), 200);
        response(patch("/v2/entries/{id}", id).content("{\"face_mosaic\":true}"), 200);
        entryRepository.missFace(stale, NOW);
        var row = jdbc.queryForMap("SELECT face_mosaic,mosaic_status,mosaic_attempts FROM challenge_entries WHERE id=?::uuid", id);
        assertThat(row.get("face_mosaic")).isEqualTo(true);
        assertThat(row.get("mosaic_status")).isEqualTo("pending");
        assertThat(((Number) row.get("mosaic_attempts")).intValue()).isZero();
        // 다음 시도는 새로 집혀 원래대로 처리된다.
        var fresh = entryRepository.claimMosaic(3, NOW);
        assertThat(fresh).isNotNull();
        assertThat(fresh.attempts()).isEqualTo(1);
        entryRepository.missFace(fresh, NOW);
        assertThat(jdbc.queryForObject("SELECT mosaic_status FROM challenge_entries WHERE id=?::uuid", String.class, id)).isEqualTo("no_face");
    }

    @Test void faceMosaic_aDeletedEntryDropsItsMosaicAndALateRenderIsNotAttached() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        String id = LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "video_id", video, "visibility", "public", "face_mosaic", true))), 201)
                .path("id"));
        var job = entryRepository.claimMosaic(3, NOW);
        assertThat(job).isNotNull();
        response(delete("/v2/entries/{id}", id), 204);
        String late = "videos/" + video + ".mosaic-" + id + ".mp4";
        assertThat(entryRepository.attachMosaic(job, late, entryRepository.holdRendered(user, late, NOW), NOW)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT mosaic_key FROM challenge_entries WHERE id=?::uuid", String.class, id)).isNull();
    }

    // ── challenge.entry ────────────────────────────────────────────────────

    @Test void challengeEntry_publicEntryFromTheLibraryIsRankedAndExactlySixtySecondsIsAllowed() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        JsonNode entry = enter(challenge, video(user, 45_000), "public", 201);
        assertThat(LenientJson.asText(entry.path("visibility"))).isEqualTo("public");
        assertThat(LenientJson.asText(entry.path("status"))).isEqualTo("visible");
        assertThat(LenientJson.asText(entry.path("category"))).isEqualTo("public");
        assertThat(Instant.parse(LenientJson.asText(entry.path("published_at")))).isEqualTo(NOW);
        assertThat(LenientJson.asText(entry.path("challenge").path("id"))).isEqualTo(challenge.toString());
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200))).containsExactly(LenientJson.asText(entry.path("id")));
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200)))
                .containsExactly(LenientJson.asText(entry.path("id")));
        assertThat(LenientJson.asInt(response(get("/v2/challenges/{id}", challenge), 200).path("entry_count"))).isEqualTo(1);
        UUID sixty = video(user, 60_000);
        Media.ACTUAL.put("videos/" + sixty, 60_000);
        enter(challenge, sixty, "public", 201);
    }

    @Test void challengeEntry_privateEntryIsOnlyInMyRecord() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        JsonNode entry = enter(challenge, video(user, 30_000), "private", 201);
        assertThat(entry.path("published_at").isNull()).isTrue();
        assertThat(LenientJson.asText(entry.path("category"))).isEqualTo("private");
        UUID other = member("다른 배우");
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200, token(other)).path("entries")).isEmpty();
        assertThat(LenientJson.asInt(response(get("/v2/challenges/{id}", challenge), 200).path("entry_count"))).isZero();
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", LenientJson.asText(entry.path("id"))), 404, token(other)).path("detail")))
                .isEqualTo("entry_not_found");
        JsonNode mine = response(get("/v2/me/challenge-entries"), 200);
        assertThat(LenientJson.asInt(mine.path("counts").path("private"))).isEqualTo(1);
        assertThat(LenientJson.asInt(mine.path("counts").path("all"))).isEqualTo(1);
        assertThat(ids(mine)).containsExactly(LenientJson.asText(entry.path("id")));
    }

    @Test void myEntries_carryTheVideoPosterOnceItExists() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        enter(challenge, video, "public", 201);
        assertThat(response(get("/v2/me/challenge-entries"), 200).path("entries").get(0).path("poster_url").isNull()).isTrue();
        jdbc.update("UPDATE videos SET poster_key=? WHERE id=?", "videos/" + video + ".poster.jpg", video);
        assertThat(LenientJson.asText(response(get("/v2/me/challenge-entries"), 200).path("entries").get(0).path("poster_url")))
                .isEqualTo("https://play.test/videos/" + video + ".poster.jpg");
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", video);
        assertThat(response(get("/v2/me/challenge-entries"), 200).path("entries").get(0).path("poster_url").isNull()).isTrue();
    }

    @Test void challengeEntry_replaysBeforeQuotaAndRejectsChangedBodiesAndTheSameVideoTwice() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        UUID request = UUID.randomUUID();
        String body = json.writeValueAsString(Map.of("request_id", request, "video_id", video, "visibility", "public"));
        JsonNode first = response(post("/v2/challenges/{id}/entries", challenge).content(body), 201);
        enter(challenge, video(user, 30_000), "public", 201);
        enter(challenge, video(user, 30_000), "private", 201);
        assertThat(response(post("/v2/challenges/{id}/entries", challenge).content(body), 200).path("id")).isEqualTo(first.path("id"));
        assertThat(LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(body.replace("public", "private")), 422)
                .path("detail"))).isEqualTo("request_fingerprint_mismatch");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM challenge_entries", Integer.class)).isEqualTo(3);
        clock.advance(Duration.ofDays(1));
        assertThat(LenientJson.asText(enter(challenge, video, "public", 422).path("detail"))).isEqualTo("duplicate_entry");
    }

    @Test void challengeEntry_dailyLimitCountsLiveEntriesAndCapsAttemptsWithDeleted() throws Exception {
        UUID open = challenge(NOW.plus(Duration.ofDays(7)));
        // 하나 올리고 지우기를 세 번 — 지운 것은 살아 있는 한도(3)에 들지 않는다.
        for (int i = 0; i < 3; i++) {
            String id = LenientJson.asText(enter(open, video(user, 30_000), "public", 201).path("id"));
            response(delete("/v2/entries/{id}", id), 204);
        }
        for (int i = 0; i < 2; i++) enter(open, video(user, 30_000), "public", 201);
        // 지운 3 + 살아 있는 2 = 시도 5. 하나 더(시도 6, 살아 있는 3)는 받는다.
        enter(open, video(user, 30_000), "public", 201);
        // 살아 있는 3개도, 시도 6번도 찼다.
        assertThat(LenientJson.asText(enter(open, video(user, 30_000), "public", 429).path("detail"))).isEqualTo("daily_entry_limit");
        clock.advance(Duration.ofDays(1));
        enter(open, video(user, 30_000), "public", 201);
    }

    @Test void challengeEntry_dailyAttemptCapStopsEndlessUploadAndDelete() throws Exception {
        UUID open = challenge(NOW.plus(Duration.ofDays(7)));
        for (int i = 0; i < 6; i++) {
            String id = LenientJson.asText(enter(open, video(user, 30_000), "public", 201).path("id"));
            response(delete("/v2/entries/{id}", id), 204);
        }
        // 살아 있는 참여작은 0개지만 오늘 시도 6번을 다 썼다.
        assertThat(LenientJson.asText(enter(open, video(user, 30_000), "public", 429).path("detail"))).isEqualTo("daily_entry_limit");
    }

    @Test void challengeEntry_rejectsAFourthEntryClosedHiddenLongUnreadyAndForeignVideos() throws Exception {
        UUID open = challenge(NOW.plus(Duration.ofDays(7)));
        for (int i = 0; i < 3; i++) enter(open, video(user, 30_000), "public", 201);
        assertThat(LenientJson.asText(enter(open, video(user, 30_000), "public", 429).path("detail"))).isEqualTo("daily_entry_limit");
        clock.advance(Duration.ofDays(1));
        UUID review = challenge(NOW.plus(Duration.ofDays(9)));
        jdbc.update("UPDATE challenges SET moderation='review' WHERE id=?", review);
        assertThat(LenientJson.asText(enter(review, video(user, 30_000), "public", 404).path("detail"))).isEqualTo("challenge_not_found");
        assertThat(LenientJson.asText(response(get("/v2/challenges/{id}/entries", review), 404).path("detail"))).isEqualTo("challenge_not_found");
        UUID declaredLong = video(user, 61_000);
        assertThat(LenientJson.asText(enter(open, declaredLong, "public", 422).path("detail"))).isEqualTo("video_too_long");
        UUID actuallyLong = video(user, 30_000);
        Media.ACTUAL.put("videos/" + actuallyLong, 61_000);
        assertThat(LenientJson.asText(enter(open, actuallyLong, "public", 422).path("detail"))).isEqualTo("video_too_long");
        UUID purged = video(user, 30_000);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", purged);
        assertThat(LenientJson.asText(enter(open, purged, "public", 422).path("detail"))).isEqualTo("video_not_ready");
        UUID pending = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO upload_intents(id,user_id,request_id,storage_provider,object_key,mime_type,size_bytes,duration_ms,
                                           expires_at,status)
                VALUES (?,?,?,'s3',?,'video/mp4',100,30000,?,'pending')
                """, pending, user, UUID.randomUUID(), "videos/" + pending, java.sql.Timestamp.from(NOW.plus(Duration.ofDays(2))));
        assertThat(LenientJson.asText(enter(open, pending, "public", 422).path("detail"))).isEqualTo("video_not_ready");
        assertThat(LenientJson.asText(enter(open, video(member("남"), 30_000), "public", 404).path("detail"))).isEqualTo("video_not_found");
        clock.set(NOW.plus(Duration.ofDays(7)).plusSeconds(1));
        UUID late = video(user, 30_000);
        assertThat(LenientJson.asText(enter(open, late, "public", 422).path("detail"))).isEqualTo("challenge_closed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos WHERE id=?", Integer.class, late)).isEqualTo(1);
    }

    @Test void challengeEntry_visibilityTogglesKeepReactionsAndTheFirstPublicationTime() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String entry = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        likes(UUID.fromString(entry), 2);
        UUID other = member("관객");
        clock.advance(Duration.ofHours(1));
        assertThat(LenientJson.asText(edit(entry, Map.of("visibility", "private"), 200).path("visibility"))).isEqualTo("private");
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200, token(other)).path("entries")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_likes WHERE entry_id=?::uuid", Integer.class, entry)).isEqualTo(2);
        clock.advance(Duration.ofHours(1));
        JsonNode reopened = edit(entry, Map.of("visibility", "public"), 200);
        assertThat(Instant.parse(LenientJson.asText(reopened.path("published_at")))).isEqualTo(NOW);
        assertThat(LenientJson.asInt(response(get("/v2/challenges/{id}/entries", challenge), 200, token(other)).at("/entries/0/like_count")))
                .isEqualTo(2);
        jdbc.update("UPDATE challenge_entries SET visibility='private',status='hidden_by_report' WHERE id=?::uuid", entry);
        assertThat(LenientJson.asText(edit(entry, Map.of("visibility", "public"), 422).path("detail"))).isEqualTo("entry_hidden");
        jdbc.update("UPDATE challenge_entries SET status='visible' WHERE id=?::uuid", entry);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=(SELECT video_id FROM challenge_entries WHERE id=?::uuid)", entry);
        assertThat(LenientJson.asText(edit(entry, Map.of("visibility", "public"), 422).path("detail"))).isEqualTo("video_not_ready");
        jdbc.update("UPDATE videos SET purged_at=NULL");
        clock.set(NOW.plus(Duration.ofDays(8)));
        assertThat(LenientJson.asText(edit(entry, Map.of("visibility", "public"), 422).path("detail"))).isEqualTo("challenge_closed");
        assertThat(LenientJson.asText(edit(entry, Map.of("visibility", "private"), 200).path("visibility"))).isEqualTo("private");
    }

    @Test void challengeEntry_publicEntriesShowAtOnceAndAreQueuedForTheAiCheck() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String open = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        String closed = LenientJson.asText(enter(challenge, video(user, 30_000), "private", 201).path("id"));
        assertThat(moderationOf(open)).isEqualTo("pending");
        assertThat(moderationOf(closed)).isNull();
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200, token(member("관객"))))).containsExactly(open);
        // 한 번 본 영상은 비공개→공개로 다시 열어도 다시 보지 않는다. 캡션이 바뀌면 다시 본다.
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed',moderation_attempts=2 WHERE id=?::uuid", open);
        edit(open, Map.of("visibility", "private"), 200);
        edit(open, Map.of("visibility", "public"), 200);
        assertThat(moderationOf(open)).isEqualTo("passed");
        edit(open, Map.of("caption", "새 캡션"), 200);
        assertThat(jdbc.queryForMap("SELECT moderation_status,moderation_attempts FROM challenge_entries WHERE id=?::uuid", open))
                .containsEntry("moderation_status", "pending").containsEntry("moderation_attempts", 0);
        edit(closed, Map.of("caption", "비공개 캡션"), 200);
        assertThat(moderationOf(closed)).isNull();
        edit(closed, Map.of("visibility", "public"), 200);
        assertThat(moderationOf(closed)).isEqualTo("pending");
    }

    @Test void challengeEntry_captionChangesThatNeedAnotherAiCheckAreLimitedPerDay() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String open = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        String closed = LenientJson.asText(enter(challenge, video(user, 30_000), "private", 201).path("id"));
        for (int change = 1; change <= 20; change++) edit(open, Map.of("caption", "캡션 " + change), 200);
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed' WHERE id=?::uuid", open);

        assertThat(LenientJson.asText(edit(open, Map.of("caption", "하나 더"), 429).path("detail"))).isEqualTo("daily_entry_limit");
        assertThat(jdbc.queryForMap("SELECT caption,moderation_status FROM challenge_entries WHERE id=?::uuid", open))
                .as("막힌 수정은 아무것도 바꾸지 않는다").containsEntry("caption", "캡션 20").containsEntry("moderation_status", "passed");

        // 검사를 다시 부르지 않는 것은 막지 않는다.
        edit(open, Map.of("caption", "캡션 20"), 200);
        edit(open, Map.of("visibility", "private"), 200);
        edit(open, Map.of("visibility", "public"), 200);
        edit(open, Map.of("caption", "비공개 캡션", "visibility", "private"), 200);
        // 비공개에서 바꾼 캡션도 공개할 때 검사하므로 같은 한도다.
        assertThat(LenientJson.asText(edit(open, Map.of("visibility", "public"), 429).path("detail"))).isEqualTo("daily_entry_limit");
        assertThat(jdbc.queryForObject("SELECT visibility FROM challenge_entries WHERE id=?::uuid", String.class, open)).isEqualTo("private");
        // 처음 공개하는 참여작의 첫 검사는 세지 않는다.
        edit(closed, Map.of("visibility", "public"), 200);
        assertThat(moderationOf(closed)).isEqualTo("pending");
    }

    private String moderationOf(String entry) {
        return jdbc.queryForObject("SELECT moderation_status FROM challenge_entries WHERE id=?::uuid", String.class, entry);
    }

    @Test void challengeEntry_onlyTheAuthorEditsTheCaptionAndEachChangeBumpsTheVersion() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String entry = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        JsonNode edited = edit(entry, Map.of("caption", "  두 번째 테이크  "), 200);
        assertThat(LenientJson.asText(edited.path("caption"))).isEqualTo("두 번째 테이크");
        assertThat(LenientJson.asInt(edited.path("content_version"))).isEqualTo(2);
        assertThat(LenientJson.asInt(edit(entry, Map.of("caption", "두 번째 테이크"), 200).path("content_version"))).isEqualTo(2);
        assertThat(edit(entry, Map.of("caption", ""), 200).path("caption").isNull()).isTrue();
        assertThat(LenientJson.asText(response(patch("/v2/entries/{id}", entry).content("{\"caption\":\"남의 것\"}"), 404, token(member("남")))
                .path("detail"))).isEqualTo("entry_not_found");
        edit(entry, Map.of("caption", "😀".repeat(300)), 200);
        edit(entry, Map.of("caption", "😀".repeat(301)), 422);
    }

    @Test void challengeEntry_deleteReleasesTheVideoAndRemovesReactionsButKeepsTheRow() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID video = video(user, 30_000);
        UUID request = UUID.randomUUID();
        String body = json.writeValueAsString(Map.of("request_id", request, "video_id", video, "visibility", "public"));
        String entry = LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(body), 201).path("id"));
        likes(UUID.fromString(entry), 3);
        assertThat(LenientJson.asText(response(delete("/v2/videos/{id}", video), 422).path("detail"))).isEqualTo("video_in_use");
        response(delete("/v2/entries/{id}", entry), 204);
        response(delete("/v2/entries/{id}", entry), 204);
        var row = jdbc.queryForMap("SELECT status,video_id,caption,deleted_at FROM challenge_entries WHERE id=?::uuid", entry);
        assertThat(row.get("status")).isEqualTo("deleted");
        assertThat(row.get("video_id")).isNull();
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_likes WHERE entry_id=?::uuid", Integer.class, entry)).isZero();
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200).path("entries")).isEmpty();
        assertThat(LenientJson.asInt(response(get("/v2/me/challenge-entries"), 200).path("counts").path("all"))).isZero();
        assertThat(LenientJson.asText(response(post("/v2/challenges/{id}/entries", challenge).content(body), 200).path("status")))
                .isEqualTo("deleted");
        String again = LenientJson.asText(enter(challenge, video, "public", 201).path("id"));
        assertThat(again).isNotEqualTo(entry);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM challenge_entries", Integer.class)).isEqualTo(2);
        response(delete("/v2/entries/{id}", again), 204);
        response(delete("/v2/videos/{id}", video), 204);
    }

    @Test void challengeEntry_firstEntryAndHostDeletionRaceOnTheChallengeRow() throws Exception {
        for (int round = 0; round < 5; round++) {
            String host = token(member("주최 " + round));
            JsonNode opened = response(post("/v2/challenges").content(json.writeValueAsString(Map.of("request_id", UUID.randomUUID(),
                    "line", "경합 " + round, "work", "창작", "duration_days", 7))), 201, host);
            UUID challenge = UUID.fromString(LenientJson.asText(opened.path("id")));
            UUID actor = member("참여 " + round);
            String entryBody = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "video_id", video(actor, 30_000),
                    "visibility", "public"));
            try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var go = new java.util.concurrent.CountDownLatch(1);
                var entry = executor.submit(() -> { go.await(); return raw(post("/v2/challenges/{id}/entries", challenge)
                        .content(entryBody), token(actor)); });
                var removal = executor.submit(() -> { go.await(); return raw(delete("/v2/challenges/{id}", challenge), host); });
                go.countDown();
                int entered = entry.get(20, java.util.concurrent.TimeUnit.SECONDS).getStatus();
                int removed = removal.get(20, java.util.concurrent.TimeUnit.SECONDS).getStatus();
                assertThat(List.of(entered, removed)).as("한쪽만 성공한다").isIn(List.of(201, 422), List.of(404, 204));
                int rows = jdbc.queryForObject("SELECT count(*) FROM challenge_entries WHERE challenge_id=?", Integer.class, challenge);
                boolean deleted = jdbc.queryForObject("SELECT deleted_at IS NOT NULL FROM challenges WHERE id=?", Boolean.class, challenge);
                assertThat(rows == 1).isNotEqualTo(deleted);
            }
        }
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test void challengeEntry_withdrawalBeforeTheWritePreventsALateEntry() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String body = json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "video_id", video(user, 30_000),
                "visibility", "public"));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var late = transaction.execute(status -> {
                int locker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, user);
                var request = executor.submit(() -> raw(post("/v2/challenges/{id}/entries", challenge).content(body), bearer));
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() ->
                        jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                                Boolean.class, locker));
                jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", user);
                return request;
            }).get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(late.getStatus()).isEqualTo(403);
            assertThat(LenientJson.asText(json.readTree(late.getContentAsString()).path("detail"))).isEqualTo("account_deactivated");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM challenge_entries", Integer.class)).isZero();
    }

    // ── challenge.browse ───────────────────────────────────────────────────

    @Test void challengeBrowse_ranksLikesWithSharedPlacesAndShowsLatestWithOneNewBadge() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID five = seeded(challenge, member("다섯"), 1, 5);
        UUID threeEarly = seeded(challenge, member("셋 먼저"), 2, 3);
        UUID threeLate = seeded(challenge, member("셋 나중"), 3, 3);
        JsonNode likes = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(likes)).containsExactly(five.toString(), threeEarly.toString(), threeLate.toString());
        assertThat(ranks(likes)).containsExactly("1", "2", "2");
        assertThat(LenientJson.asInt(likes.at("/entries/0/like_count"))).isEqualTo(5);
        assertThat(LenientJson.asText(likes.at("/entries/0/author/name"))).isEqualTo("다섯");
        // 작성자 사진: 없으면 null, 있으면 짧은 주소. 얼굴 가림을 켠 참여작은 목록·참여자 어디에도 사진을 싣지 않는다.
        assertThat(likes.at("/entries/0/author/photo_url").isNull()).isTrue();
        String photo = "users/five/profile/photo.jpg";
        jdbc.update("UPDATE user_profiles SET photo_key=? WHERE user_id=(SELECT user_id FROM challenge_entries WHERE id=?)", photo, five);
        assertThat(LenientJson.asText(response(get("/v2/challenges/{id}/entries", challenge), 200).at("/entries/0/author/photo_url")))
                .isEqualTo("https://play.test/" + photo);
        assertThat(response(get("/v2/challenges/{id}", challenge), 200).path("participants").findValuesAsString("photo_url"))
                .contains("https://play.test/" + photo);
        jdbc.update("UPDATE challenge_entries SET face_mosaic=true,mosaic_status='ready',mosaic_key='videos/five.mosaic.mp4' WHERE id=?", five);
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200).at("/entries/0/author/photo_url").isNull()).isTrue();
        assertThat(response(get("/v2/challenges/{id}", challenge), 200).path("participants").findValuesAsString("photo_url"))
                .doesNotContain("https://play.test/" + photo);
        jdbc.update("UPDATE challenge_entries SET face_mosaic=false,mosaic_status=NULL,mosaic_key=NULL WHERE id=?", five);
        JsonNode latest = response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200);
        assertThat(ids(latest)).containsExactly(threeLate.toString(), threeEarly.toString(), five.toString());
        assertThat(latest.path("entries").findValues("rank")).allMatch(JsonNode::isNull);
        assertThat(latest.path("entries").findValuesAsString("is_new")).containsExactly("true", "false", "false");
        UUID zero = challenge(NOW.plus(Duration.ofDays(7)));
        seeded(zero, member("영 하나"), 1, 0);
        seeded(zero, member("영 둘"), 2, 0);
        assertThat(response(get("/v2/challenges/{id}/entries", zero), 200).path("entries").findValues("rank"))
                .allMatch(JsonNode::isNull);
    }

    @Test void challengeBrowse_blocksHideEntriesForTheViewerButKeepGlobalPlaces() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID blockedAuthor = member("차단된 배우");
        UUID leader = seeded(challenge, blockedAuthor, 1, 5);
        UUID second = seeded(challenge, member("둘째"), 2, 3);
        UUID blockedMe = member("나를 차단");
        UUID third = seeded(challenge, blockedMe, 3, 1);
        jdbc.update("INSERT INTO user_blocks(id,blocker_id,blocked_id) VALUES (?,?,?)", UUID.randomUUID(), user, blockedAuthor);
        jdbc.update("INSERT INTO user_blocks(id,blocker_id,blocked_id) VALUES (?,?,?)", UUID.randomUUID(), blockedMe, user);
        JsonNode mine = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(mine)).containsExactly(second.toString());
        assertThat(LenientJson.asInt(mine.at("/entries/0/rank"))).isEqualTo(2);
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200, token(member("관객")))))
                .containsExactly(leader.toString(), second.toString(), third.toString());
        assertThat(LenientJson.asInt(response(get("/v2/challenges/{id}", challenge), 200).path("like_sum"))).isEqualTo(9);
        response(get("/v2/entries/{id}", leader), 404);
        assertThat(LenientJson.asText(response(post("/v2/entries/{id}/views", third).content(view(UUID.randomUUID())), 404).path("detail")))
                .isEqualTo("entry_not_found");
    }

    @Test void challengeBrowse_feedPagesTwentyAtATimeAndCanStartFromAnEntry() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        var byRank = new ArrayList<String>();
        for (int i = 0; i < 25; i++) byRank.add(seeded(challenge, member("배우 " + i), i, 30 - i).toString());
        JsonNode first = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(first)).containsExactlyElementsOf(byRank.subList(0, 20));
        JsonNode second = response(get("/v2/challenges/{id}/entries", challenge).param("cursor", LenientJson.asText(first.path("next_cursor"))), 200);
        assertThat(ids(second)).containsExactlyElementsOf(byRank.subList(20, 25));
        assertThat(second.path("next_cursor").isNull()).isTrue();
        JsonNode fromThird = response(get("/v2/challenges/{id}/entries", challenge).param("from_entry", byRank.get(2)), 200);
        assertThat(ids(fromThird)).containsExactlyElementsOf(byRank.subList(2, 22));
        assertThat(LenientJson.asInt(fromThird.at("/entries/0/rank"))).isEqualTo(3);
        JsonNode latest = response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200);
        JsonNode rest = response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest")
                .param("cursor", LenientJson.asText(latest.path("next_cursor"))), 200);
        assertThat(ids(latest).size() + ids(rest).size()).isEqualTo(25);
        UUID empty = challenge(NOW.plus(Duration.ofDays(7)));
        assertThat(response(get("/v2/challenges/{id}/entries", empty), 200).path("entries")).isEmpty();
        assertThat(response(get("/v2/challenges/{id}/entries", challenge).param("cursor", "not-a-cursor"), 422)).isNotNull();
    }

    @Test void challengeBrowse_likesOrderSlotsBarelySeenNewEntriesIntoEveryThirdPlaceWithoutARank() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        var byRank = new ArrayList<String>();
        for (int i = 0; i < 12; i++) byRank.add(seeded(challenge, member("배우 " + i), i, 30 - i).toString());
        String oldest = seeded(challenge, member("덜 본 하나"), 20, 0, 4).toString();
        String middle = seeded(challenge, member("덜 본 둘"), 21, 0, 0).toString();
        String newest = seeded(challenge, member("덜 본 셋"), 22, 0, 0).toString();
        String crowded = seeded(challenge, member("많이 본"), 23, 0, 5).toString();
        String already = seeded(challenge, member("이미 본"), 24, 0, 0).toString();
        jdbc.update("INSERT INTO entry_view_events(event_id,entry_id,user_id,created_at) VALUES (?,?::uuid,?,?)",
                UUID.randomUUID(), already, user, java.sql.Timestamp.from(NOW));
        String mine = seeded(challenge, user, 25, 0, 0).toString();
        JsonNode likes = response(get("/v2/challenges/{id}/entries", challenge), 200);
        var expected = new ArrayList<String>(byRank);
        expected.add(2, newest);
        expected.add(5, middle);
        expected.add(8, oldest);
        expected.add(crowded);
        expected.add(already);
        expected.add(mine);
        assertThat(ids(likes)).containsExactlyElementsOf(expected);
        assertThat(likes.at("/entries/2/rank").isNull()).isTrue();
        assertThat(likes.at("/entries/5/rank").isNull()).isTrue();
        assertThat(likes.at("/entries/8/rank").isNull()).isTrue();
        assertThat(LenientJson.asInt(likes.at("/entries/3/rank"))).isEqualTo(3);
        assertThat(LenientJson.asInt(likes.at("/entries/14/rank"))).isEqualTo(12);
        assertThat(LenientJson.asInt(likes.at("/entries/15/rank"))).isEqualTo(13);
        JsonNode fromNewest = response(get("/v2/challenges/{id}/entries", challenge).param("from_entry", newest), 200);
        assertThat(ids(fromNewest)).containsExactlyElementsOf(expected.subList(2, expected.size()));
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200)).getFirst())
                .isEqualTo(mine);
    }

    @Test void challengeBrowse_liveLikesPutVisibleFacesFirstButPlacesStayByLikes() throws Exception {
        Instant deadline = NOW.plus(Duration.ofHours(2));
        UUID challenge = challenge(deadline);
        UUID many = seeded(challenge, member("벽 많이"), 1, 10);
        UUID mid = seeded(challenge, member("벽 중간"), 2, 5);
        UUID faceZero = seeded(challenge, member("얼굴 영"), 3, 0);
        UUID faceThree = seeded(challenge, member("얼굴 셋"), 4, 3);
        UUID unknown = seeded(challenge, member("모름"), 5, 1);
        jdbc.update("UPDATE challenge_entries SET face_visible=true WHERE id IN (?,?)", faceZero, faceThree);
        jdbc.update("UPDATE challenge_entries SET face_visible=false WHERE id IN (?,?)", many, mid);
        JsonNode live = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(live)).containsExactly(faceThree.toString(), faceZero.toString(), many.toString(), mid.toString(),
                unknown.toString());
        assertThat(ranks(live)).containsExactly("3", "5", "1", "2", "4");
        JsonNode latest = response(get("/v2/challenges/{id}/entries", challenge).param("sort", "latest"), 200);
        assertThat(ids(latest)).containsExactly(unknown.toString(), faceThree.toString(), faceZero.toString(), mid.toString(),
                many.toString());

        clock.set(deadline.plus(Duration.ofMinutes(1)));
        entryRepository.settle(clock.instant());
        JsonNode settled = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(LenientJson.asText(settled.path("ranking_state"))).isEqualTo("final");
        var byLikes = List.of(many.toString(), mid.toString(), faceThree.toString(), unknown.toString(), faceZero.toString());
        assertThat(ids(settled)).containsExactlyElementsOf(byLikes);
        jdbc.update("UPDATE challenges SET ranking_state='pending' WHERE id=?", challenge);
        JsonNode pending = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(pending)).containsExactlyElementsOf(byLikes);
        assertThat(pending.path("entries").findValues("rank")).allMatch(JsonNode::isNull);
    }

    @Test void challengeBrowse_barelySeenSlotsAreCountedAfterTheLeadingFaces() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        var faces = new ArrayList<String>();
        for (int i = 0; i < 2; i++) faces.add(seeded(challenge, member("얼굴 " + i), i, 1).toString());
        jdbc.update("UPDATE challenge_entries SET face_visible=true WHERE challenge_id=?", challenge);
        var byRank = new ArrayList<String>();
        for (int i = 0; i < 12; i++) byRank.add(seeded(challenge, member("배우 " + i), 10 + i, 30 - i).toString());
        String older = seeded(challenge, member("덜 본 하나"), 30, 0, 0).toString();
        String newer = seeded(challenge, member("덜 본 둘"), 31, 0, 0).toString();
        JsonNode likes = response(get("/v2/challenges/{id}/entries", challenge), 200);
        var expected = new ArrayList<String>(faces);
        expected.addAll(byRank);
        expected.add(2 + 2, newer);
        expected.add(2 + 5, older);
        assertThat(ids(likes)).containsExactlyElementsOf(expected);
        assertThat(LenientJson.asInt(likes.at("/entries/0/rank"))).isEqualTo(13);
        assertThat(LenientJson.asInt(likes.at("/entries/2/rank"))).isEqualTo(1);
        assertThat(likes.at("/entries/4/rank").isNull()).isTrue();
        assertThat(likes.at("/entries/7/rank").isNull()).isTrue();
    }

    @Test void challengeBrowse_heldOrderSurvivesOvertakingButRechecksVisibilityAndExpiresWhenTheBasisChanges() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofHours(1)));
        var byRank = new ArrayList<UUID>();
        for (int i = 0; i < 22; i++) byRank.add(seeded(challenge, member("배우 " + i), i, 40 - i));
        JsonNode first = response(get("/v2/challenges/{id}/entries", challenge), 200);
        String cursor = LenientJson.asText(first.path("next_cursor"));
        likes(byRank.get(21), 100);
        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", byRank.get(20));
        clock.advance(Duration.ofMinutes(9));
        JsonNode next = response(get("/v2/challenges/{id}/entries", challenge).param("cursor", cursor), 200);
        assertThat(ids(next)).containsExactly(byRank.get(21).toString());
        assertThat(LenientJson.asInt(next.at("/entries/0/rank"))).isEqualTo(22);
        assertThat(LenientJson.asInt(next.at("/entries/0/like_count"))).isEqualTo(119);
        clock.advance(Duration.ofMinutes(2));
        assertThat(LenientJson.asText(response(get("/v2/challenges/{id}/entries", challenge).param("cursor", cursor), 410).path("detail")))
                .isEqualTo("cursor_expired");
        String fresh = LenientJson.asText(response(get("/v2/challenges/{id}/entries", challenge), 200).path("next_cursor"));
        clock.set(NOW.plus(Duration.ofHours(1)));
        assertThat(LenientJson.asText(response(get("/v2/challenges/{id}/entries", challenge).param("cursor", fresh), 410).path("detail")))
                .isEqualTo("cursor_expired");
    }

    @Test void challengeBrowse_countsAPersonsViewsOncePerDayAndNeverForTheAuthor() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        String entry = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        String viewer = token(member("관객"));
        response(post("/v2/entries/{id}/views", entry).content(view(UUID.randomUUID())), 204, viewer);
        response(post("/v2/entries/{id}/views", entry).content(view(UUID.randomUUID())), 204, viewer);
        response(post("/v2/entries/{id}/views", entry).content(view(UUID.randomUUID())), 204);
        assertThat(jdbc.queryForObject("SELECT view_count FROM challenge_entries WHERE id=?::uuid", Long.class, entry)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_view_events", Integer.class)).isEqualTo(1);
        response(post("/v2/entries/{id}/views", entry).content(view(UUID.randomUUID())), 204, token(member("다른 관객")));
        assertThat(LenientJson.asInt(response(get("/v2/entries/{id}", entry), 200, viewer).path("view_count"))).isEqualTo(2);
        clock.advance(Duration.ofDays(8));
        entryRepository.settle(clock.instant());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM entry_view_events", Integer.class)).isZero();
    }

    @Test void challengeBrowse_firstChangeAfterTheDeadlineFreezesLikesAndPlacesAreNotPulledUp() throws Exception {
        Instant deadline = NOW.plus(Duration.ofHours(2));
        UUID challenge = challenge(deadline);
        String mine = LenientJson.asText(enter(challenge, video(user, 30_000), "public", 201).path("id"));
        likes(UUID.fromString(mine), 4);
        UUID second = seeded(challenge, member("둘째"), 1, 3);
        UUID third = seeded(challenge, member("셋째"), 2, 1);
        clock.set(deadline.plus(Duration.ofMinutes(5)));
        jdbc.update("DELETE FROM entry_likes WHERE id=(SELECT id FROM entry_likes WHERE entry_id=? LIMIT 1)", second);
        edit(mine, Map.of("caption", "마감 뒤 첫 변경"), 200);
        assertThat(jdbc.queryForObject("SELECT ranking_state FROM challenges WHERE id=?", String.class, challenge)).isEqualTo("final");
        assertThat(jdbc.queryForObject("SELECT final_like_count FROM challenge_entries WHERE id=?", Long.class, second)).isEqualTo(2);
        edit(mine, Map.of("visibility", "private"), 200);
        likes(third, 10);
        JsonNode ranking = response(get("/v2/challenges/{id}/entries", challenge), 200, token(member("관객")));
        assertThat(ids(ranking)).containsExactly(second.toString(), third.toString());
        assertThat(ranks(ranking)).containsExactly("2", "3");
        assertThat(LenientJson.asText(ranking.path("ranking_state"))).isEqualTo("final");
        assertThat(LenientJson.asInt(ranking.at("/entries/1/final_like_count"))).isEqualTo(1);
        assertThat(LenientJson.asInt(ranking.at("/entries/1/like_count"))).isEqualTo(11);
    }

    @Test void challengeBrowse_reviewAtTheDeadlineKeepsRanksPendingUntilItEnds() throws Exception {
        Instant deadline = NOW.plus(Duration.ofHours(2));
        UUID challenge = challenge(deadline);
        UUID hidden = seeded(challenge, member("확인 중"), 1, 10);
        UUID shown = seeded(challenge, member("공개"), 2, 4);
        jdbc.update("UPDATE challenge_entries SET status='hidden_by_report' WHERE id=?", hidden);
        UUID report = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO entry_reports(id,target_type,target_id,reporter_id,reason,target_version,request_id,request_fingerprint)
                VALUES (?,'entry',?,?,'spam',1,?,?)
                """, report, hidden, member("신고자"), UUID.randomUUID(), "0".repeat(64));
        clock.set(deadline.plus(Duration.ofMinutes(1)));
        assertThat(entryRepository.settle(clock.instant())).isEqualTo(1);
        JsonNode pending = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(LenientJson.asText(pending.path("ranking_state"))).isEqualTo("pending");
        assertThat(pending.path("entries").findValues("rank")).allMatch(JsonNode::isNull);
        response(patch("/v2/admin/reports/{id}", report).content("{\"resolution\":\"dismissed\",\"reviewer\":\"운영\"}"), 200,
                "Bearer entry-test-ops");
        JsonNode settled = response(get("/v2/challenges/{id}/entries", challenge), 200);
        assertThat(ids(settled)).containsExactly(hidden.toString(), shown.toString());
        assertThat(ranks(settled)).containsExactly("1", "2");
        assertThat(entryRepository.settle(clock.instant())).isZero();

        UUID reviewed = challenge(clock.instant().plus(Duration.ofHours(1)));
        seeded(reviewed, member("검토 참여"), 1, 2);
        jdbc.update("UPDATE challenges SET moderation='review' WHERE id=?", reviewed);
        clock.advance(Duration.ofHours(2));
        entryRepository.settle(clock.instant());
        assertThat(jdbc.queryForObject("SELECT ranking_state FROM challenges WHERE id=?", String.class, reviewed)).isEqualTo("pending");
        response(patch("/v2/admin/challenges/{id}/moderation", reviewed).content("{\"moderation\":\"visible\"}"), 200,
                "Bearer entry-test-ops");
        assertThat(jdbc.queryForObject("SELECT ranking_state FROM challenges WHERE id=?", String.class, reviewed)).isEqualTo("final");
    }

    @Test void challengeBrowse_myRecordCountsEachEntryInOneCategory() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID other = challenge(NOW.plus(Duration.ofDays(7)));
        String hiddenPrivate = LenientJson.asText(enter(challenge, video(user, 30_000), "private", 201).path("id"));
        jdbc.update("UPDATE challenge_entries SET status='hidden_by_report' WHERE id=?::uuid", hiddenPrivate);
        enter(challenge, video(user, 30_000), "public", 201);
        enter(other, video(user, 30_000), "private", 201);
        clock.advance(Duration.ofDays(1));
        enter(other, video(user, 30_000), "public", 201);
        jdbc.update("UPDATE challenges SET moderation='review' WHERE id=?", other);
        JsonNode record = response(get("/v2/me/challenge-entries"), 200);
        assertThat(LenientJson.asInt(record.path("counts").path("all"))).isEqualTo(4);
        assertThat(LenientJson.asInt(record.path("counts").path("under_review"))).isEqualTo(3);
        assertThat(LenientJson.asInt(record.path("counts").path("public"))).isEqualTo(1);
        assertThat(LenientJson.asInt(record.path("counts").path("private"))).isZero();
        assertThat(ids(response(get("/v2/me/challenge-entries").param("visibility", "under_review"), 200))).hasSize(3);
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}", hiddenPrivate), 200).path("id"))).isEqualTo(hiddenPrivate);
    }

    @Test void challengeBrowse_guestsAndWebClientsAreRefused() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        var result = mvc.perform(get("/v2/challenges/{id}/entries", challenge).header("Authorization", bearer)
                .header("X-Acttub-Client", "web/0.1.0").header("Accept-Language", "ko")).andReturn().getResponse();
        assertThat(result.getStatus()).isEqualTo(403);
        assertThat(LenientJson.asText(json.readTree(result.getContentAsString()).path("detail"))).isEqualTo("member_only");
    }

    // ── challenge.share ────────────────────────────────────────────────────

    @Test void challengeShare_publicLookupShowsTheSceneOfPubliclyVisibleEntriesOnlyWithoutLogin() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        jdbc.update("UPDATE challenges SET work='햄릿',line='죽느냐 사느냐',\"character\"='햄릿' WHERE id=?", challenge);
        UUID author = member("공개한 배우");
        UUID shown = seeded(challenge, author, 1, 2);
        var ok = publicLookup(shown);
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(ok.getHeader("X-Robots-Tag")).isEqualTo("noindex, nofollow");
        // 작성자의 이름·사진은 싣지 않는다 — 미리보기는 작품·대사·장면만 보여 준다.
        assertThat(json.readTree(ok.getContentAsString())).isEqualTo(json.readTree("""
                {"work":"햄릿","line":"죽느냐 사느냐","character":"햄릿","poster_url":null}"""));
        // 보는 사람이 없으니 차단은 따지지 않는다. 만료된 토큰이 붙어 와도 검증하지 않는다.
        jdbc.update("INSERT INTO user_blocks(id,blocker_id,blocked_id) VALUES (?,?,?)", UUID.randomUUID(), user, author);
        var withStaleToken = mvc.perform(get("/v2/public/entries/{id}", shown).header("Authorization", "Bearer expired")
                .header("X-Acttub-Client", "web/0.1.0")).andReturn().getResponse();
        assertThat(withStaleToken.getStatus()).isEqualTo(200);

        UUID secret = seeded(challenge, member("비공개"), 2, 0);
        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", secret);
        UUID reported = seeded(challenge, member("신고로 숨김"), 3, 0);
        jdbc.update("UPDATE challenge_entries SET status='hidden_by_report' WHERE id=?", reported);
        UUID removed = seeded(challenge, member("삭제"), 4, 0);
        jdbc.update("UPDATE challenge_entries SET status='deleted',deleted_at=now(),video_id=NULL WHERE id=?", removed);
        UUID leaver = member("탈퇴");
        UUID withdrawn = seeded(challenge, leaver, 5, 0);
        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", leaver);
        UUID purged = seeded(challenge, member("영상 파기"), 6, 0);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=(SELECT video_id FROM challenge_entries WHERE id=?)", purged);
        UUID hiddenChallenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID underHidden = seeded(hiddenChallenge, member("숨긴 챌린지"), 1, 0);
        jdbc.update("UPDATE challenges SET moderation='hidden' WHERE id=?", hiddenChallenge);
        UUID reviewChallenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID underReview = seeded(reviewChallenge, member("검토 챌린지"), 1, 0);
        jdbc.update("UPDATE challenges SET moderation='review' WHERE id=?", reviewChallenge);
        UUID deletedChallenge = challenge(NOW.plus(Duration.ofDays(7)));
        UUID underDeleted = seeded(deletedChallenge, member("지운 챌린지"), 1, 0);
        jdbc.update("UPDATE challenges SET deleted_at=now() WHERE id=?", deletedChallenge);

        for (UUID gone : List.of(secret, reported, removed, withdrawn, purged, underHidden, underReview, underDeleted,
                UUID.randomUUID())) {
            var missing = publicLookup(gone);
            assertThat(missing.getStatus()).as("%s", gone).isEqualTo(404);
            assertThat(LenientJson.asText(json.readTree(missing.getContentAsString()).path("detail"))).isEqualTo("entry_not_found");
        }
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    /** 로그인 없는 웹 서버의 조회 — 토큰을 싣지 않는다. */
    private org.springframework.mock.web.MockHttpServletResponse publicLookup(UUID entry) throws Exception {
        return mvc.perform(get("/v2/public/entries/{id}", entry).header("X-Acttub-Client", "web/0.1.0")
                .header("Accept-Language", "ko")).andReturn().getResponse();
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, id.toString());
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name=? WHERE user_id=?", name, id);
        return id;
    }

    private String token(UUID id) { return "Bearer " + jwt.issueAccessToken(id).value(); }

    private UUID challenge(Instant endsAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at)
                VALUES (?,?,'창작',7,'team',?,?,?,?)
                """, id, "대사 " + id, UUID.randomUUID(), "0".repeat(64), java.sql.Timestamp.from(NOW.minus(Duration.ofDays(1))),
                java.sql.Timestamp.from(endsAt));
        return id;
    }

    private UUID video(UUID owner, int declaredMs) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms) VALUES (?,?,?,'video/mp4',100,?)",
                id, owner, "videos/" + id, declaredMs);
        return id;
    }

    /**
     * 다른 배우의 공개 참여작. 공개 시각은 NOW 뒤 {@code order} 분이다. 조회수는 기본 10이라 덜 본 참여작 끼우기
     * (SOMA-957) 대상이 아니다 — 끼우기를 보는 테스트만 조회수를 직접 정한다.
     */
    private UUID seeded(UUID challenge, UUID owner, int order, int likeCount) {
        return seeded(challenge, owner, order, likeCount, 10);
    }

    private UUID seeded(UUID challenge, UUID owner, int order, int likeCount, int views) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries(id,challenge_id,user_id,video_id,visibility,status,request_id,request_fingerprint,
                                              published_at,created_at,view_count)
                VALUES (?,?,?,?,'public','visible',?,?,?,?,?)
                """, id, challenge, owner, video(owner, 30_000), UUID.randomUUID(), "0".repeat(64),
                java.sql.Timestamp.from(NOW.minus(Duration.ofHours(1)).plus(Duration.ofMinutes(order))),
                java.sql.Timestamp.from(NOW.minus(Duration.ofHours(1))), views);
        likes(id, likeCount);
        return id;
    }

    private void likes(UUID entry, int count) {
        for (int i = 0; i < count; i++) {
            UUID fan = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", fan);
            jdbc.update("INSERT INTO entry_likes(id,entry_id,user_id) VALUES (?,?,?)", UUID.randomUUID(), entry, fan);
        }
    }

    private JsonNode enter(UUID challenge, UUID video, String visibility, int status) throws Exception {
        return response(post("/v2/challenges/{id}/entries", challenge).content(json.writeValueAsString(Map.of(
                "request_id", UUID.randomUUID(), "video_id", video, "visibility", visibility))), status);
    }

    private JsonNode edit(String entry, Map<String, String> body, int status) throws Exception {
        return response(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/v2/entries/{id}", entry)
                .content(json.writeValueAsString(body)), status);
    }

    private String view(UUID event) throws Exception { return json.writeValueAsString(Map.of("event_id", event)); }

    private static List<String> ids(JsonNode page) {
        var ids = new ArrayList<String>();
        page.path("entries").forEach(entry -> ids.add(LenientJson.asText(entry.path("id"))));
        return ids;
    }

    private static List<String> ranks(JsonNode page) {
        var ranks = new ArrayList<String>();
        page.path("entries").forEach(entry -> ranks.add(LenientJson.asText(entry.path("rank"))));
        return ranks;
    }

    private org.springframework.mock.web.MockHttpServletResponse raw(MockHttpServletRequestBuilder request, String authorization)
            throws Exception {
        return mvc.perform(request.header("Authorization", authorization).header("X-Acttub-Client", "app/0.1.0")
                .header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    }

    /** 읽을 수 없는 커서의 422 본문은 바이트 그대로다(키 순서·ctx 포함). */
    @Test void challengeBrowse_invalidCursorBodyStaysByteIdentical() throws Exception {
        UUID challenge = challenge(NOW.plus(Duration.ofDays(7)));
        seeded(challenge, member("배우"), 0, 1);
        assertThat(raw(get("/v2/challenges/{id}/entries", challenge).param("cursor", "not-a-cursor"), 422))
                .isEqualTo(INVALID_CURSOR);
    }

    private JsonNode response(MockHttpServletRequestBuilder request, int expected) throws Exception {
        return response(request, expected, bearer);
    }

    private JsonNode response(MockHttpServletRequestBuilder request, int expected, String authorization) throws Exception {
        var result = mvc.perform(request.header("Authorization", authorization).header("X-Acttub-Client", "app/0.1.0")
                .header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)).andReturn();
        var response = result.getResponse();
        assertThat(response.getStatus()).as("%s (%s)", response.getContentAsString(), result.getResolvedException()).isEqualTo(expected);
        return response.getContentAsString().isBlank() ? json.nullNode() : json.readTree(response.getContentAsString());
    }

    /** 본문을 바이트 그대로 돌려준다 — 422 본문의 키 순서까지 견줄 때 쓴다. */
    private String raw(MockHttpServletRequestBuilder request, int expected) throws Exception {
        var response = mvc.perform(request.header("Authorization", bearer).header("X-Acttub-Client", "app/0.1.0")
                .header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
}
