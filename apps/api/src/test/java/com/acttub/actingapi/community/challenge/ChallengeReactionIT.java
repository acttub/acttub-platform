package com.acttub.actingapi.community.challenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.community.challenge.app.EntryMedia;
import com.acttub.actingapi.community.challenge.app.EntryFaceBackfill;
import com.acttub.actingapi.community.challenge.app.EntryModerationModel;
import com.acttub.actingapi.community.challenge.app.EntryModerationRepository;
import com.acttub.actingapi.community.challenge.app.EntryModerationVerdict;
import com.acttub.actingapi.community.challenge.app.EntryModerationWorker;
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
 * 좋아요·저장·댓글·차단·신고와 운영 처리 (challenge.react, challenge.block, challenge.report). 실제 HTTP 와 Postgres 로
 * 노출 조건·멱등·한도·숨김·해제를 본다.
 */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", "ADMIN_OPS_TOKEN=reaction-test-ops"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, ChallengeReactionIT.Media.class})
class ChallengeReactionIT {
    static final Instant NOW = Instant.parse("2026-09-23T03:00:00Z");
    static final String OPS = "Bearer reaction-test-ops";

    private static final String INVALID_CURSOR = "{\"detail\":[{\"type\":\"value_error\",\"loc\":[\"query\",\"cursor\"],"
            + "\"msg\":\"Value error, invalid cursor\",\"input\":\"not-a-cursor\",\"ctx\":{\"error\":{}}}]}";

    @TestConfiguration
    static class Media {
        /** AI 검사 모델이 차례로 낼 출력. 문자열은 출력, 예외는 실패다. 비면 통과를 낸다. */
        static final java.util.Deque<Object> MODERATION = new java.util.concurrent.ConcurrentLinkedDeque<>();

        @Bean @Primary EntryModerationModel stubModerationModel() {
            return new EntryModerationModel() {
                @Override public boolean available() { return true; }
                @Override public Output judge(EntryModerationModel.Video video, String instruction, String material) {
                    Object next = MODERATION.poll();
                    if (next == null) next = "{\"verdict\":\"pass\",\"category\":\"none\"}";
                    if (next instanceof RuntimeException failure) throw failure;
                    return new Output((String) next, "stub-moderation");
                }
            };
        }

        @Bean @Primary EntryMedia stubReactionMedia() {
            return new EntryMedia() {
                @Override public int durationMs(String objectKey) { return 30_000; }
                @Override public String playbackUrl(String objectKey) { return "https://play.test/" + objectKey; }
            };
        }

        /** 하루 한도(댓글 100·신고 20)를 보려면 분당 요청 제한을 넘어야 한다 — 요청마다 창이 바뀌는 시계를 준다. */
        @Bean @Primary com.acttub.actingapi.platform.security.FixedWindowRateLimiter everyRequestInANewWindow() {
            var nanos = new java.util.concurrent.atomic.AtomicLong();
            return new com.acttub.actingapi.platform.security.FixedWindowRateLimiter(() -> nanos.addAndGet(61_000_000_000L));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired MutableClock clock;
    @Autowired EntryRepository entryRepository;
    @Autowired EntryModerationWorker moderationWorker;
    @Autowired EntryModerationRepository moderationRepository;
    @Autowired EntryFaceBackfill faceBackfill;
    UUID me;
    String bearer;
    UUID challenge;

    @BeforeEach void prepare() {
        clock.set(NOW);
        Media.MODERATION.clear();
        jdbc.execute("TRUNCATE users,challenges RESTART IDENTITY CASCADE");
        me = member("나");
        bearer = token(me);
        challenge = challenge(NOW.plus(Duration.ofDays(7)));
    }

    // ── challenge.react ────────────────────────────────────────────────────

    @Test void challengeReact_likesAreIdempotentAndRecounted() throws Exception {
        UUID entry = entry(challenge, member("배우"));
        assertThat(LenientJson.asInt(response(put("/v2/entries/{id}/like", entry), 200).path("like_count"))).isEqualTo(1);
        assertThat(LenientJson.asInt(response(put("/v2/entries/{id}/like", entry), 200).path("like_count"))).isEqualTo(1);
        assertThat(count("entry_likes")).isEqualTo(1);
        assertThat(LenientJson.asBoolean(response(get("/v2/entries/{id}", entry), 200).path("liked"))).isTrue();
        JsonNode off = response(delete("/v2/entries/{id}/like", entry), 200);
        assertThat(LenientJson.asInt(off.path("like_count"))).isZero();
        assertThat(LenientJson.asBoolean(off.path("liked"))).isFalse();
        response(delete("/v2/entries/{id}/like", entry), 200);
        assertThat(count("entry_likes")).isZero();
    }

    @Test void challengeReact_reactionsNeedAVisibleEntryOfSomeoneElse() throws Exception {
        UUID mine = entry(challenge, me);
        assertThat(detail(put("/v2/entries/{id}/like", mine), 422)).isEqualTo("self_like");
        assertThat(detail(put("/v2/entries/{id}/save", mine), 422)).isEqualTo("self_save");
        UUID hidden = entry(challenge, member("비공개"));
        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", hidden);
        assertThat(detail(put("/v2/entries/{id}/like", hidden), 404)).isEqualTo("entry_not_found");
        UUID deleted = entry(challenge, member("삭제"));
        jdbc.update("UPDATE challenge_entries SET status='deleted',video_id=NULL,deleted_at=now() WHERE id=?", deleted);
        assertThat(detail(put("/v2/entries/{id}/like", deleted), 404)).isEqualTo("entry_not_found");
        UUID review = challenge(NOW.plus(Duration.ofDays(7)));
        UUID inReview = entry(review, member("검토"));
        jdbc.update("UPDATE challenges SET moderation='review' WHERE id=?", review);
        assertThat(detail(put("/v2/entries/{id}/save", inReview), 404)).isEqualTo("entry_not_found");
        UUID blockedByMe = member("내가 차단");
        UUID blocksMe = member("나를 차단");
        UUID first = entry(challenge, blockedByMe);
        UUID second = entry(challenge, blocksMe);
        response(put("/v2/me/blocks/{id}", blockedByMe), 200);
        response(put("/v2/me/blocks/{id}", me), 200, token(blocksMe));
        assertThat(detail(put("/v2/entries/{id}/like", first), 404)).isEqualTo("entry_not_found");
        assertThat(detail(post("/v2/entries/{id}/comments", second).content(comment("안녕")), 404)).isEqualTo("entry_not_found");
        assertThat(detail(get("/v2/entries/{id}/comments", hidden), 404)).isEqualTo("entry_not_found");
    }

    @Test void challengeReact_likesAfterTheDeadlineChangeTheCountButNotTheFinalRanking() throws Exception {
        Instant deadline = NOW.plus(Duration.ofHours(1));
        UUID ending = challenge(deadline);
        UUID entry = entry(ending, member("배우"));
        response(put("/v2/entries/{id}/like", entry), 200, token(member("팬")));
        clock.set(deadline.plus(Duration.ofMinutes(5)));
        assertThat(LenientJson.asInt(response(put("/v2/entries/{id}/like", entry), 200).path("like_count"))).isEqualTo(2);
        var row = jdbc.queryForMap("SELECT final_like_count,final_rank FROM challenge_entries WHERE id=?", entry);
        assertThat(row.get("final_like_count")).isEqualTo(1L);
        assertThat(row.get("final_rank")).isEqualTo(1);
        response(delete("/v2/entries/{id}/like", entry), 200);
        assertThat(jdbc.queryForObject("SELECT final_like_count FROM challenge_entries WHERE id=?", Long.class, entry)).isEqualTo(1);
    }

    @Test void challengeReact_savedEntriesFollowVisibilityAndDisappearWithTheEntry() throws Exception {
        UUID author = member("배우");
        UUID older = entry(challenge, author);
        UUID newer = entry(challenge, member("다른 배우"));
        entry(challenge, me);
        response(put("/v2/entries/{id}/save", older), 200);
        clock.advance(Duration.ofMinutes(1));
        response(put("/v2/entries/{id}/save", newer), 200);
        response(put("/v2/entries/{id}/save", newer), 200);
        assertThat(count("entry_saves")).isEqualTo(2);
        JsonNode saved = response(get("/v2/me/saved-entries"), 200);
        assertThat(ids(saved, "entries")).containsExactly(newer.toString(), older.toString());
        assertThat(LenientJson.asInt(saved.path("my_entry_count"))).isEqualTo(1);
        assertThat(LenientJson.asInt(saved.path("saved_count"))).isEqualTo(2);
        assertThat(LenientJson.asBoolean(saved.at("/entries/0/saved"))).isTrue();
        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", older);
        assertThat(ids(response(get("/v2/me/saved-entries"), 200), "entries")).containsExactly(newer.toString());
        assertThat(count("entry_saves")).isEqualTo(2);
        jdbc.update("UPDATE challenge_entries SET visibility='public' WHERE id=?", older);
        assertThat(ids(response(get("/v2/me/saved-entries"), 200), "entries")).hasSize(2);
        response(delete("/v2/entries/{id}", older), 204, token(author));
        assertThat(count("entry_saves")).isEqualTo(1);
        response(delete("/v2/entries/{id}/save", newer), 200);
        response(delete("/v2/entries/{id}/save", newer), 200);
        assertThat(count("entry_saves")).isZero();
    }

    @Test void challengeReact_commentsAreIdempotentLimitedAndShowOnlyTheCurrentName() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        UUID request = UUID.randomUUID();
        String body = json.writeValueAsString(Map.of("request_id", request, "body", "  좋은 호흡이에요  "));
        JsonNode created = response(post("/v2/entries/{id}/comments", entry).content(body), 201);
        assertThat(LenientJson.asText(created.path("body"))).isEqualTo("좋은 호흡이에요");
        assertThat(LenientJson.asText(created.path("author").path("name"))).isEqualTo("나");
        // 사진이 없으면 null. 사진을 넣으면 댓글 작성자에 짧은 주소가 실린다.
        assertThat(created.path("author").path("photo_url").isNull()).isTrue();
        jdbc.update("UPDATE user_profiles SET photo_key=? WHERE user_id=?", "users/me/profile/photo.jpg", me);
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}/comments", entry), 200).at("/comments/0/author/photo_url")))
                .isEqualTo("https://play.test/users/me/profile/photo.jpg");
        assertThat(LenientJson.asBoolean(created.path("is_mine"))).isTrue();
        assertThat(response(post("/v2/entries/{id}/comments", entry).content(body), 200).path("id")).isEqualTo(created.path("id"));
        assertThat(detail(post("/v2/entries/{id}/comments", entry).content(body.replace("좋은", "나쁜")), 422))
                .isEqualTo("request_fingerprint_mismatch");
        assertThat(count("entry_comments")).isEqualTo(1);
        jdbc.update("UPDATE user_profiles SET name='새 이름' WHERE user_id=?", me);
        assertThat(LenientJson.asText(response(get("/v2/entries/{id}/comments", entry), 200).at("/comments/0/author/name"))).isEqualTo("새 이름");
        response(post("/v2/entries/{id}/comments", entry).content(comment("   ")), 422);
        response(post("/v2/entries/{id}/comments", entry).content(comment("가".repeat(501))), 422);
        response(post("/v2/entries/{id}/comments", entry).content(comment("😀".repeat(500))), 201);
        UUID mine = entry(challenge, me);
        response(post("/v2/entries/{id}/comments", mine).content(comment("내 참여작에도")), 201);
        for (int i = 3; i < 100; i++) {
            clock.advance(Duration.ofSeconds(1));
            response(post("/v2/entries/{id}/comments", entry).content(comment("댓글 " + i)), 201);
        }
        assertThat(detail(post("/v2/entries/{id}/comments", entry).content(comment("101번째")), 429)).isEqualTo("daily_comment_limit");
        JsonNode first = response(get("/v2/entries/{id}/comments", entry), 200);
        assertThat(first.path("comments")).hasSize(20);
        assertThat(LenientJson.asText(first.at("/comments/0/body"))).isEqualTo("댓글 99");
        JsonNode next = response(get("/v2/entries/{id}/comments", entry).param("cursor", LenientJson.asText(first.path("next_cursor"))), 200);
        assertThat(LenientJson.asText(next.at("/comments/0/body"))).isEqualTo("댓글 79");
        clock.advance(Duration.ofDays(1));
        response(post("/v2/entries/{id}/comments", entry).content(comment("다음 날")), 201);
        assertThat(LenientJson.asInt(response(get("/v2/entries/{id}", entry), 200).path("comment_count"))).isEqualTo(100);
    }

    /** 쓴 직후의 답도 목록도 같다. 다른 사람의 댓글에는 그대로 싣는다. */
    @Test void challengeReact_theAuthorsCommentCarriesNoPhotoOnAnEntryWithTheFaceMasked() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        jdbc.update("UPDATE user_profiles SET photo_key=? WHERE user_id=?", "users/author/profile/photo.jpg", author);
        jdbc.update("UPDATE user_profiles SET photo_key=? WHERE user_id=?", "users/me/profile/photo.jpg", me);
        response(post("/v2/entries/{id}/comments", entry).content(comment("좋아요")), 201);
        jdbc.update("UPDATE challenge_entries SET face_mosaic=true,mosaic_status='ready',mosaic_key='videos/masked.mp4' WHERE id=?", entry);

        JsonNode byAuthor = response(post("/v2/entries/{id}/comments", entry).content(comment("고마워요")), 201, token(author));

        assertThat(byAuthor.path("author").path("photo_url").isNull()).isTrue();
        assertThat(response(get("/v2/entries/{id}/comments", entry), 200).path("comments").findValuesAsString("photo_url"))
                .contains("https://play.test/users/me/profile/photo.jpg").doesNotContain("https://play.test/users/author/profile/photo.jpg");
    }

    @Test void challengeReact_onlyTheAuthorDeletesAndHiddenOwnCommentsStayVisibleToThem() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        String id = LenientJson.asText(response(post("/v2/entries/{id}/comments", entry).content(comment("지울 댓글")), 201).path("id"));
        assertThat(detail(delete("/v2/comments/{id}", id), 404, token(author))).isEqualTo("comment_not_found");
        response(delete("/v2/comments/{id}", id), 204);
        response(delete("/v2/comments/{id}", id), 204);
        var row = jdbc.queryForMap("SELECT body,deleted_at FROM entry_comments WHERE id=?::uuid", id);
        assertThat(row.get("body")).isNull();
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(response(get("/v2/entries/{id}/comments", entry), 200).path("comments")).isEmpty();
        String reported = LenientJson.asText(response(post("/v2/entries/{id}/comments", entry).content(comment("신고될 댓글")), 201).path("id"));
        response(post("/v2/reports").content(report("comment", reported, "inappropriate", null)), 201, token(author));
        JsonNode mine = response(get("/v2/entries/{id}/comments", entry), 200);
        assertThat(LenientJson.asText(mine.at("/comments/0/status"))).isEqualTo("hidden");
        assertThat(LenientJson.asText(mine.at("/comments/0/body"))).isEqualTo("신고될 댓글");
        assertThat(response(get("/v2/entries/{id}/comments", entry), 200, token(member("관객"))).path("comments")).isEmpty();
        response(delete("/v2/comments/{id}", reported), 204);
        assertThat(response(get("/v2/entries/{id}/comments", entry), 200).path("comments")).isEmpty();
    }

    @Test void challengeReact_withdrawnAuthorsKeepTheirCommentsUnderAPlaceholderName() throws Exception {
        UUID entry = entry(challenge, member("배우"));
        UUID leaving = member("떠날 사람");
        response(post("/v2/entries/{id}/comments", entry).content(comment("남는 댓글")), 201, token(leaving));
        // 사진 키가 아직 남아 있어도(파기 전) 탈퇴한 작성자의 사진은 싣지 않는다.
        jdbc.update("UPDATE user_profiles SET photo_key=? WHERE user_id=?", "users/leaving/profile/photo.jpg", leaving);
        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", leaving);
        JsonNode comments = response(get("/v2/entries/{id}/comments", entry), 200);
        assertThat(LenientJson.asText(comments.at("/comments/0/author/name"))).isEqualTo("탈퇴한 사용자");
        assertThat(LenientJson.asBoolean(comments.at("/comments/0/author_withdrawn"))).isTrue();
        assertThat(comments.at("/comments/0/author/photo_url").isNull()).isTrue();
        assertThat(LenientJson.asText(comments.at("/comments/0/body"))).isEqualTo("남는 댓글");
    }

    @Test void challengeReact_crossingCommentsAndLikesBetweenTwoAuthorsNeverDeadlock() throws Exception {
        for (int round = 0; round < 8; round++) {
            UUID a = member("가 " + round), b = member("나 " + round);
            UUID ofA = entry(challenge, a), ofB = entry(challenge, b);
            String tokenA = token(a), tokenB = token(b);
            try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
                var go = new java.util.concurrent.CountDownLatch(1);
                var calls = List.of(
                        executor.submit(() -> { go.await(); return raw(post("/v2/entries/{id}/comments", ofB).content(comment("a→b")), tokenA); }),
                        executor.submit(() -> { go.await(); return raw(put("/v2/entries/{id}/like", ofA), tokenB); }),
                        executor.submit(() -> { go.await(); return raw(post("/v2/entries/{id}/comments", ofA).content(comment("b→a")), tokenB); }),
                        executor.submit(() -> { go.await(); return raw(put("/v2/entries/{id}/like", ofB), tokenA); }));
                go.countDown();
                for (var call : calls) {
                    var response = call.get(30, java.util.concurrent.TimeUnit.SECONDS);
                    assertThat(response.getStatus()).as(response.getContentAsString()).isIn(200, 201);
                }
            }
        }
    }

    private org.springframework.mock.web.MockHttpServletResponse raw(MockHttpServletRequestBuilder request, String authorization)
            throws Exception {
        return mvc.perform(request.header("Authorization", authorization).header("X-Acttub-Client", "app/0.1.0")
                .header("Accept-Language", "ko").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    }

    // ── challenge.block ────────────────────────────────────────────────────

    @Test void challengeBlock_hidesBothWaysKeepsOldLikesCountedAndIsIdempotent() throws Exception {
        UUID other = member("A");
        String otherToken = token(other);
        UUID theirs = entry(challenge, other);
        UUID mine = entry(challenge, me);
        response(put("/v2/entries/{id}/like", mine), 200, otherToken);
        response(post("/v2/entries/{id}/comments", mine).content(comment("A의 댓글")), 201, otherToken);
        response(put("/v2/entries/{id}/save", theirs), 200);
        response(put("/v2/me/blocks/{id}", other), 200);
        response(put("/v2/me/blocks/{id}", other), 200);
        assertThat(count("user_blocks")).isEqualTo(1);
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200), "entries")).containsExactly(mine.toString());
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200, otherToken), "entries"))
                .containsExactly(theirs.toString());
        assertThat(response(get("/v2/me/saved-entries"), 200).path("entries")).isEmpty();
        assertThat(response(get("/v2/entries/{id}/comments", mine), 200).path("comments")).isEmpty();
        assertThat(LenientJson.asInt(response(get("/v2/entries/{id}", mine), 200).path("like_count"))).isEqualTo(1);
        assertThat(detail(delete("/v2/entries/{id}/like", mine), 404, otherToken)).isEqualTo("entry_not_found");
        assertThat(detail(post("/v2/entries/{id}/comments", theirs).content(comment("못 씀")), 404)).isEqualTo("entry_not_found");
        JsonNode list = response(get("/v2/me/blocks"), 200);
        assertThat(LenientJson.asText(list.at("/users/0/name"))).isEqualTo("A");
        assertThat(list.at("/users/0").has("photo_url")).isFalse();
        assertThat(response(get("/v2/me/blocks"), 200, otherToken).path("users")).isEmpty();
        response(delete("/v2/me/blocks/{id}", other), 200);
        response(delete("/v2/me/blocks/{id}", other), 200);
        assertThat(ids(response(get("/v2/challenges/{id}/entries", challenge), 200), "entries")).hasSize(2);
        assertThat(detail(put("/v2/me/blocks/{id}", me), 422)).isEqualTo("self_block");
        assertThat(detail(delete("/v2/me/blocks/{id}", me), 422)).isEqualTo("self_block");
        assertThat(detail(put("/v2/me/blocks/{id}", UUID.randomUUID()), 404)).isEqualTo("user_not_found");
        UUID withdrawn = member("탈퇴한 사람");
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", withdrawn);
        assertThat(detail(put("/v2/me/blocks/{id}", withdrawn), 404)).isEqualTo("user_not_found");
        response(delete("/v2/me/blocks/{id}", withdrawn), 200);
        assertThat(count("user_blocks")).isZero();
    }

    // ── challenge.report ───────────────────────────────────────────────────

    @Test void challengeReport_anEntryReportHidesItAtOnceAndTheAuthorSeesUnderReview() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        jdbc.update("UPDATE challenge_entries SET content_version=2,caption='수정한 캡션' WHERE id=?", entry);
        JsonNode receipt = response(post("/v2/reports").content(report("entry", entry.toString(), "inappropriate", null)), 201);
        assertThat(LenientJson.asText(receipt.path("status"))).isEqualTo("received");
        var row = jdbc.queryForMap("SELECT status,target_version,target_text FROM entry_reports WHERE id=?::uuid", LenientJson.asText(receipt.path("id")));
        assertThat(row).containsEntry("status", "received").containsEntry("target_version", 2).containsEntry("target_text", "수정한 캡션");
        assertThat(jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry)).isEqualTo("hidden_by_report");
        assertThat(response(get("/v2/challenges/{id}/entries", challenge), 200, token(member("관객"))).path("entries")).isEmpty();
        JsonNode record = response(get("/v2/me/challenge-entries"), 200, token(author));
        assertThat(LenientJson.asInt(record.path("counts").path("under_review"))).isEqualTo(1);
        assertThat(response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 200).path("id"))
                .isEqualTo(receipt.path("id"));
        assertThat(detail(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 404, token(member("다른 신고자"))))
                .isEqualTo("entry_not_found");
        assertThat(count("entry_reports")).isEqualTo(1);
        String sameRequest = report("entry", entry.toString(), "spam", null);
        UUID other = entry(challenge, member("다른 배우"));
        response(post("/v2/reports").content(sameRequest.replace(entry.toString(), other.toString())), 201, token(member("재전송")));
        assertThat(detail(post("/v2/reports").content(report("challenge", UUID.randomUUID().toString(), "spam", null)), 404))
                .isEqualTo("challenge_not_found");
        assertThat(detail(post("/v2/reports").content(report("comment", UUID.randomUUID().toString(), "spam", null)), 404))
                .isEqualTo("comment_not_found");
        assertThat(detail(patch("/v2/admin/reports/{id}", UUID.randomUUID()).content(resolution("dismissed")), 404, OPS))
                .isEqualTo("report_not_found");
    }

    @Test void challengeReport_sameRequestIdWithAnotherBodyIsRejected() throws Exception {
        UUID request = UUID.randomUUID();
        UUID first = entry(challenge, member("첫째"));
        UUID second = entry(challenge, member("둘째"));
        String body = json.writeValueAsString(Map.of("request_id", request, "target_type", "entry", "target_id", first, "reason", "spam"));
        response(post("/v2/reports").content(body), 201);
        assertThat(detail(post("/v2/reports").content(body.replace(first.toString(), second.toString())), 422))
                .isEqualTo("request_fingerprint_mismatch");
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test void challengeReact_withdrawalBeforeTheWritePreventsALateLike() throws Exception {
        UUID entry = entry(challenge, member("배우"));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var late = transaction.execute(status -> {
                int locker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE", UUID.class, me);
                var request = executor.submit(() -> mvc.perform(put("/v2/entries/{id}/like", entry).header("Authorization", bearer)
                        .header("X-Acttub-Client", "app/0.1.0").header("Accept-Language", "ko")).andReturn().getResponse());
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() ->
                        jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                                Boolean.class, locker));
                jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", me);
                return request;
            }).get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(late.getStatus()).isEqualTo(403);
            assertThat(LenientJson.asText(json.readTree(late.getContentAsString()).path("detail"))).isEqualTo("account_deactivated");
        }
        assertThat(count("entry_likes")).isZero();
    }

    @Test void challengeReport_challengesGoToReviewOnlyAtThreeOpenReportsFromDifferentPeople() throws Exception {
        for (int i = 0; i < 2; i++) {
            response(post("/v2/reports").content(report("challenge", challenge.toString(), "spam", null)), 201, token(member("신고 " + i)));
        }
        assertThat(moderation(challenge)).isEqualTo("visible");
        response(post("/v2/reports").content(report("challenge", challenge.toString(), "other", "대사가 부적절")), 201);
        assertThat(moderation(challenge)).isEqualTo("review");
        String any = jdbc.queryForObject("SELECT CAST(id AS text) FROM entry_reports WHERE target_id=? LIMIT 1", String.class, challenge);
        resolve(any, "kept_hidden", 200);
        assertThat(moderation(challenge)).isEqualTo("review");
        assertThat(response(get("/v2/challenges"), 200).path("challenges")).isEmpty();

        UUID another = challenge(NOW.plus(Duration.ofDays(7)));
        var reports = new ArrayList<String>();
        for (int i = 0; i < 2; i++) {
            reports.add(LenientJson.asText(response(post("/v2/reports").content(report("challenge", another.toString(), "spam", null)), 201,
                    token(member("처리될 " + i))).path("id")));
        }
        for (String id : reports) resolve(id, "dismissed", 200);
        response(post("/v2/reports").content(report("challenge", another.toString(), "spam", null)), 201);
        assertThat(moderation(another)).isEqualTo("visible");
    }

    @Test void challengeReport_selfReportsDailyLimitAndNoteLength() throws Exception {
        UUID mine = entry(challenge, me);
        assertThat(detail(post("/v2/reports").content(report("entry", mine.toString(), "spam", null)), 422)).isEqualTo("self_report");
        response(post("/v2/reports").content(report("entry", entry(challenge, member("x")).toString(), "other", "가".repeat(201))), 422);
        response(post("/v2/reports").content(report("entry", entry(challenge, member("y")).toString(), "other", "가".repeat(200))), 201);
        response(post("/v2/reports").content(report("entry", entry(challenge, member("z")).toString(), "rude", null)), 422);
        for (int i = 1; i < 20; i++) {
            response(post("/v2/reports").content(report("entry", entry(challenge, member("대상 " + i)).toString(), "spam", null)), 201);
        }
        assertThat(detail(post("/v2/reports").content(report("entry", entry(challenge, member("21")).toString(), "spam", null)), 429))
                .isEqualTo("daily_report_limit");
    }

    @Test void challengeReport_resolutionsReleaseOnlyWhenNoOpenReportRemainsAndKeepTheAuthorsChoices() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        String first = LenientJson.asText(response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 201,
                token(member("첫 신고자"))).path("id"));
        String secondReporter = token(member("둘째 신고자"));
        jdbc.update("""
                INSERT INTO entry_reports(id,target_type,target_id,reporter_id,reason,target_version,request_id,request_fingerprint)
                VALUES (?,'entry',?,?,'spam',1,?,?)
                """, UUID.randomUUID(), entry, member("동시 신고자"), UUID.randomUUID(), "0".repeat(64));
        assertThat(resolve(first, "restored", 422).path("detail").isArray()).as("restored 는 dismissed 에 합쳤다").isTrue();
        JsonNode stillOpen = resolve(first, "dismissed", 200);
        assertThat(LenientJson.asText(stillOpen.path("status"))).isEqualTo("reviewed");
        assertThat(LenientJson.asText(stillOpen.path("reviewed_by"))).isEqualTo("운영");
        assertThat(stillOpen.path("reviewed_at").isNull()).isFalse();
        assertThat(jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry)).isEqualTo("hidden_by_report");
        assertThat(detail(patch("/v2/admin/reports/{id}", first).content(resolution("dismissed")), 422, OPS))
                .isEqualTo("report_already_reviewed");
        JsonNode queue = response(get("/v2/admin/reports"), 200, OPS);
        String open = LenientJson.asText(queue.at("/reports/0/id"));
        assertThat(LenientJson.asInt(queue.at("/reports/0/open_reports"))).isEqualTo(1);
        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", entry);
        resolve(open, "dismissed", 200);
        var row = jdbc.queryForMap("SELECT status,visibility FROM challenge_entries WHERE id=?", entry);
        assertThat(row).containsEntry("status", "visible").containsEntry("visibility", "private");
        jdbc.update("UPDATE challenge_entries SET visibility='public' WHERE id=?", entry);
        response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 200, token(UUID.fromString(
                jdbc.queryForObject("SELECT reporter_id FROM entry_reports WHERE id=?::uuid", String.class, first))));
        assertThat(jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry)).isEqualTo("visible");
        String again = LenientJson.asText(response(post("/v2/reports").content(report("entry", entry.toString(), "copyright", null)), 201, secondReporter)
                .path("id"));
        assertThat(jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry)).isEqualTo("hidden_by_report");
        jdbc.update("UPDATE challenge_entries SET caption='나중 캡션',content_version=content_version+1 WHERE id=?", entry);
        JsonNode kept = resolve(again, "kept_hidden", 200);
        assertThat(LenientJson.asInt(kept.path("target_version"))).isEqualTo(1);
        assertThat(LenientJson.asInt(kept.path("current_version"))).isEqualTo(2);
        assertThat(LenientJson.asText(kept.path("current_text"))).isEqualTo("나중 캡션");
        assertThat(LenientJson.asText(kept.path("target_state"))).isEqualTo("hidden_by_report");
        assertThat(jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry)).isEqualTo("hidden_by_report");
        assertThat(kept.has("reporter_id")).isFalse();
    }

    @Test void challengeReport_reportsOutliveDeletionAndReviewedOnesExpireAfterNinetyDays() throws Exception {
        UUID author = member("배우");
        UUID entry = entry(challenge, author);
        String id = LenientJson.asText(response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 201).path("id"));
        response(delete("/v2/entries/{id}", entry), 204, token(author));
        assertThat(jdbc.queryForObject("SELECT target_text IS NULL FROM entry_reports WHERE id=?::uuid", Boolean.class, id)).isTrue();
        JsonNode reviewed = resolve(id, "kept_hidden", 200);
        assertThat(LenientJson.asText(reviewed.path("target_state"))).isEqualTo("deleted");
        clock.advance(Duration.ofDays(91));
        entryRepository.settle(clock.instant());
        assertThat(count("entry_reports")).isZero();
    }

    @Test void challengeReport_keptHiddenEntriesAreLeftOutWhenTheFinalRankingIsConfirmed() throws Exception {
        Instant deadline = NOW.plus(Duration.ofHours(1));
        UUID ending = challenge(deadline);
        UUID hidden = entry(ending, member("가려질"));
        UUID shown = entry(ending, member("남을"));
        for (int i = 0; i < 3; i++) response(put("/v2/entries/{id}/like", hidden), 200, token(member("팬 " + i)));
        String id = LenientJson.asText(response(post("/v2/reports").content(report("entry", hidden.toString(), "spam", null)), 201).path("id"));
        clock.set(deadline.plus(Duration.ofMinutes(1)));
        entryRepository.settle(clock.instant());
        assertThat(jdbc.queryForObject("SELECT ranking_state FROM challenges WHERE id=?", String.class, ending)).isEqualTo("pending");
        resolve(id, "kept_hidden", 200);
        assertThat(jdbc.queryForObject("SELECT ranking_state FROM challenges WHERE id=?", String.class, ending)).isEqualTo("final");
        assertThat(jdbc.queryForObject("SELECT final_rank FROM challenge_entries WHERE id=?", Integer.class, shown)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT final_rank FROM challenge_entries WHERE id=?", Integer.class, hidden)).isNull();
    }

    // ── 도우미 ──────────────────────────────────────────────────────────────

    // ── 공개 참여작 AI 검사 (SOMA-907) ─────────────────────────────────────

    @Test void challengeModeration_aHideVerdictHidesTheEntryAndQueuesAnAiReportThatOpsCanRestore() throws Exception {
        UUID entry = entry(challenge, member("배우"));
        pending(entry);
        Media.MODERATION.add("{\"verdict\":\"hide\",\"category\":\"sexual\",\"reason\":\"노출이 있다\"}");
        assertThat(moderationWorker.runOnce()).isTrue();
        assertThat(moderationWorker.runOnce()).isFalse();
        assertThat(jdbc.queryForMap("SELECT status,moderation_status,moderation_model FROM challenge_entries WHERE id=?", entry))
                .containsEntry("status", "hidden_by_report").containsEntry("moderation_status", "flagged")
                .containsEntry("moderation_model", "stub-moderation");
        var ai = jdbc.queryForMap("SELECT id,reporter_id,source,reason,note,status FROM entry_reports WHERE target_id=?", entry);
        assertThat(ai).containsEntry("source", "ai").containsEntry("reason", "inappropriate").containsEntry("status", "received");
        assertThat(ai.get("reporter_id")).isNull();
        assertThat((String) ai.get("note")).isEqualTo("AI 검사: 숨김 (sexual) 노출이 있다");
        JsonNode queue = response(get("/v2/admin/reports"), 200, OPS);
        assertThat(LenientJson.asText(queue.at("/reports/0/id"))).isEqualTo(ai.get("id").toString());
        assertThat(LenientJson.asText(queue.at("/reports/0/target_state"))).isEqualTo("hidden_by_report");
        resolve(ai.get("id").toString(), "dismissed", 200);
        assertThat(jdbc.queryForMap("SELECT status,moderation_status FROM challenge_entries WHERE id=?", entry))
                .containsEntry("status", "visible").containsEntry("moderation_status", "passed");
        // 사람이 보고 푼 영상은 한 사람의 신고로 내려가지 않는다.
        response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 201, token(member("첫 신고자")));
        assertThat(entryStatus(entry)).isEqualTo("visible");
        response(post("/v2/reports").content(report("entry", entry.toString(), "spam", null)), 201, token(member("둘째 신고자")));
        assertThat(entryStatus(entry)).isEqualTo("hidden_by_report");
    }

    @Test void challengeModeration_passReviewAndFailureKeepTheEntryVisibleAndOnlyNonPassedOnesHideOnOneReport() throws Exception {
        UUID passed = entry(challenge, member("통과"));
        pending(passed);
        assertThat(moderationWorker.runOnce()).isTrue();
        assertThat(moderationOf(passed)).isEqualTo("passed");
        assertThat(count("entry_reports")).isZero();
        String single = LenientJson.asText(response(post("/v2/reports").content(report("entry", passed.toString(), "inappropriate", null)), 201,
                token(member("신고 1"))).path("id"));
        assertThat(entryStatus(passed)).isEqualTo("visible");
        // 운영이 숨김 유지를 고르면 아직 보이던 참여작도 숨긴다.
        resolve(single, "kept_hidden", 200);
        assertThat(entryStatus(passed)).isEqualTo("hidden_by_report");

        UUID unsure = entry(challenge, member("애매"));
        pending(unsure);
        Media.MODERATION.add("{\"verdict\":\"review\",\"category\":\"unrelated\",\"reason\":\"연기가 아닌 화면 녹화\"}");
        assertThat(moderationWorker.runOnce()).isTrue();
        assertThat(entryStatus(unsure)).isEqualTo("visible");
        assertThat(moderationOf(unsure)).isEqualTo("review");
        assertThat(jdbc.queryForObject("SELECT reason FROM entry_reports WHERE target_id=? AND source='ai'", String.class, unsure))
                .isEqualTo("other");
        response(post("/v2/reports").content(report("entry", unsure.toString(), "spam", null)), 201, token(member("신고 2")));
        assertThat(entryStatus(unsure)).isEqualTo("hidden_by_report");

        UUID broken = entry(challenge, member("실패"));
        pending(broken);
        for (int i = 0; i < 3; i++) {
            Media.MODERATION.add(new IllegalStateException("model timeout"));
            assertThat(moderationWorker.runOnce()).isTrue();
            assertThat(moderationWorker.runOnce()).as("바로 다시 집지 않는다").isFalse();
            clock.advance(Duration.ofMinutes(10));
        }
        assertThat(moderationWorker.runOnce()).isFalse();
        assertThat(jdbc.queryForMap("SELECT status,moderation_status,moderation_attempts FROM challenge_entries WHERE id=?", broken))
                .containsEntry("status", "visible").containsEntry("moderation_status", "failed").containsEntry("moderation_attempts", 3);
        assertThat(jdbc.queryForObject("SELECT note FROM entry_reports WHERE target_id=? AND source='ai'", String.class, broken))
                .isEqualTo(EntryModerationVerdict.failureNote());
    }

    @Test void challengeModeration_aVerdictForAnOlderCaptionIsDropped() {
        UUID entry = entry(challenge, member("배우"));
        pending(entry);
        var job = moderationRepository.claim(3, NOW);
        assertThat(job.entryId()).isEqualTo(entry);
        assertThat(job.line()).startsWith("대사 ");
        jdbc.update("UPDATE challenge_entries SET caption='바뀐 캡션',content_version=2,moderation_attempts=0 WHERE id=?", entry);
        moderationRepository.judged(job, new EntryModerationVerdict(EntryModerationVerdict.Decision.HIDE, "spam", "광고"),
                "stub-moderation", NOW);
        assertThat(entryStatus(entry)).isEqualTo("visible");
        assertThat(moderationOf(entry)).isEqualTo("pending");
        assertThat(count("entry_reports")).isZero();
    }

    // ── 얼굴 여부 (SOMA-1066) ──────────────────────────────────────────────

    @Test void challengeModeration_theVerdictCarriesTheFaceAndAMissingFaceStaysUnknown() {
        UUID face = entry(challenge, member("얼굴"));
        pending(face);
        Media.MODERATION.add("{\"verdict\":\"pass\",\"category\":\"none\",\"face\":true}");
        assertThat(moderationWorker.runOnce()).isTrue();
        UUID wall = entry(challenge, member("벽"));
        pending(wall);
        Media.MODERATION.add("{\"verdict\":\"review\",\"category\":\"unrelated\",\"reason\":\"벽만 보인다\",\"face\":false}");
        assertThat(moderationWorker.runOnce()).isTrue();
        UUID unknown = entry(challenge, member("모름"));
        pending(unknown);
        Media.MODERATION.add("{\"verdict\":\"pass\",\"category\":\"none\",\"face\":\"maybe\"}");
        assertThat(moderationWorker.runOnce()).isTrue();
        assertThat(jdbc.queryForMap("SELECT moderation_status,face_visible FROM challenge_entries WHERE id=?", face))
                .containsEntry("moderation_status", "passed").containsEntry("face_visible", true);
        assertThat(jdbc.queryForMap("SELECT moderation_status,face_visible FROM challenge_entries WHERE id=?", wall))
                .containsEntry("moderation_status", "review").containsEntry("face_visible", false);
        assertThat(jdbc.queryForMap("SELECT moderation_status,face_visible FROM challenge_entries WHERE id=?", unknown))
                .containsEntry("moderation_status", "passed").containsEntry("face_visible", null);
    }

    @Test void challengeModeration_faceBackfillOnlyFillsTheFaceOfCheckedPublicEntries() {
        UUID checked = entry(challenge, member("검사 끝"));
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed',moderation_model='old-model',moderated_at=?,"
                + "moderation_attempts=1 WHERE id=?", java.sql.Timestamp.from(NOW.minus(Duration.ofDays(3))), checked);
        UUID waiting = entry(challenge, member("검사 차례"));
        pending(waiting);
        UUID never = entry(challenge, member("검사 대상 아님"));
        UUID known = entry(challenge, member("이미 앎"));
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed',face_visible=false WHERE id=?", known);
        UUID exhausted = entry(challenge, member("시도 끝"));
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed',face_attempts=3 WHERE id=?", exhausted);
        UUID secret = entry(challenge, member("비공개"));
        jdbc.update("UPDATE challenge_entries SET moderation_status='passed',visibility='private' WHERE id=?", secret);
        var before = jdbc.queryForList("SELECT id,moderation_status,moderation_attempts,moderation_model,moderated_at,status "
                + "FROM challenge_entries ORDER BY id");

        Media.MODERATION.add("{\"face\":true}");
        assertThat(faceBackfill.runOnce()).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT face_visible,face_attempts FROM challenge_entries WHERE id=?", checked))
                .containsEntry("face_visible", true).containsEntry("face_attempts", 1);
        // 판정·숨김·순서에 쓰이는 칸은 그대로다.
        assertThat(jdbc.queryForList("SELECT id,moderation_status,moderation_attempts,moderation_model,moderated_at,status "
                + "FROM challenge_entries ORDER BY id")).isEqualTo(before);
        assertThat(count("entry_reports")).isZero();
        for (UUID untouched : List.of(waiting, never, secret)) {
            assertThat(jdbc.queryForMap("SELECT face_visible,face_attempts FROM challenge_entries WHERE id=?", untouched))
                    .containsEntry("face_visible", null).containsEntry("face_attempts", 0);
        }
        assertThat(jdbc.queryForObject("SELECT face_visible FROM challenge_entries WHERE id=?", Boolean.class, known)).isFalse();
        assertThat(faceBackfill.runOnce()).isZero();

        // 얼굴 답을 못 받으면 건너뛰고, 세 번 시도한 뒤에는 더 묻지 않는다.
        UUID mute = entry(challenge, member("답 없음"));
        jdbc.update("UPDATE challenge_entries SET moderation_status='review' WHERE id=?", mute);
        for (int i = 0; i < 3; i++) {
            Media.MODERATION.add(i == 0 ? "모르겠어요" : "{\"verdict\":\"pass\"}");
            assertThat(faceBackfill.runOnce()).isEqualTo(1);
        }
        assertThat(faceBackfill.runOnce()).isZero();
        assertThat(jdbc.queryForMap("SELECT face_visible,face_attempts,moderation_status FROM challenge_entries WHERE id=?", mute))
                .containsEntry("face_visible", null).containsEntry("face_attempts", 3)
                .containsEntry("moderation_status", "review");
    }

    private void pending(UUID entry) {
        jdbc.update("UPDATE challenge_entries SET moderation_status='pending' WHERE id=?", entry);
    }

    private String moderationOf(UUID entry) {
        return jdbc.queryForObject("SELECT moderation_status FROM challenge_entries WHERE id=?", String.class, entry);
    }

    private String entryStatus(UUID entry) {
        return jdbc.queryForObject("SELECT status FROM challenge_entries WHERE id=?", String.class, entry);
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

    /** 공개 참여작 하나. */
    private UUID entry(UUID challenge, UUID owner) {
        UUID video = UUID.randomUUID();
        jdbc.update("INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms) VALUES (?,?,?,'video/mp4',100,30000)",
                video, owner, "videos/" + video);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries(id,challenge_id,user_id,video_id,visibility,status,request_id,request_fingerprint,published_at)
                VALUES (?,?,?,?,'public','visible',?,?,?)
                """, id, challenge, owner, video, UUID.randomUUID(), "0".repeat(64), java.sql.Timestamp.from(clock.instant()));
        return id;
    }

    private String comment(String body) throws Exception {
        return json.writeValueAsString(Map.of("request_id", UUID.randomUUID(), "body", body));
    }

    private String report(String type, String target, String reason, String note) throws Exception {
        var body = new HashMap<String, Object>(Map.of("request_id", UUID.randomUUID(), "target_type", type, "target_id", target,
                "reason", reason));
        if (note != null) body.put("note", note);
        return json.writeValueAsString(body);
    }

    private String resolution(String value) throws Exception {
        return json.writeValueAsString(Map.of("resolution", value, "reviewer", "운영"));
    }

    private JsonNode resolve(String id, String value, int status) throws Exception {
        return response(patch("/v2/admin/reports/{id}", id).content(resolution(value)), status, OPS);
    }

    private String moderation(UUID id) { return jdbc.queryForObject("SELECT moderation FROM challenges WHERE id=?", String.class, id); }

    private int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class); }

    private static List<String> ids(JsonNode page, String field) {
        var ids = new ArrayList<String>();
        page.path(field).forEach(item -> ids.add(LenientJson.asText(item.path("id"))));
        return ids;
    }

    private String detail(MockHttpServletRequestBuilder request, int expected) throws Exception {
        return LenientJson.asText(response(request, expected).path("detail"));
    }

    private String detail(MockHttpServletRequestBuilder request, int expected, String authorization) throws Exception {
        return LenientJson.asText(response(request, expected, authorization).path("detail"));
    }

    /** 읽을 수 없는 커서의 422 본문은 바이트 그대로다 — 댓글·저장 목록 둘 다. */
    @Test void challengeReact_invalidCursorBodyStaysByteIdentical() throws Exception {
        UUID entry = entry(challenge, member("배우"));
        assertThat(raw(get("/v2/entries/{id}/comments", entry).param("cursor", "not-a-cursor"), 422))
                .isEqualTo(INVALID_CURSOR);
        assertThat(raw(get("/v2/me/saved-entries").param("cursor", "not-a-cursor"), 422))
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
