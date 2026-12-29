package com.acttub.actingapi.community.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.account.profile.app.AccountCleanupLedger;
import com.acttub.actingapi.community.community.app.CommunityImageService;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingFailureReporter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 게시판 글 사진(SOMA-873). 포트폴리오 사진과 같은 올리기 길이와, 글에 붙이고 떼고 지우는 규칙을 본다. 저장소는 메모리
 * 가짜이고 "올렸다"는 그 가짜에 객체를 넣는 것이다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, FakeObjectStorage.Fixture.class, RecordingFailureReporter.Fixture.class})
class CommunityImageIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired MutableClock clock;
    @Autowired FakeObjectStorage storage;
    @Autowired CommunityImageService images;
    @Autowired AccountCleanupLedger cleanup;

    UUID me;
    UUID other;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        storage.clear();
        clock.set(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        me = member("나");
        other = member("다른 배우");
    }

    @Test
    void uploadFollowsThePortfolioPhotoPathUnderCommunityKeys() throws Exception {
        JsonNode upload = json(post("/v2/community/images"), me,
                "{\"mime_type\":\"image/jpeg\",\"size_bytes\":1000}", 201);
        UUID imageId = UUID.fromString(upload.path("image_id").stringValue(null));
        String objectKey = objectKey(imageId);
        assertThat(objectKey).isEqualTo("community/" + imageId.toString().replace("-", "") + ".jpg");
        assertThat(upload.path("upload_url").stringValue(null)).isEqualTo("https://storage.test/put/" + objectKey);
        assertThat(upload.path("upload_headers").path("Content-Type").stringValue(null)).isEqualTo("image/jpeg");
        assertThat(Instant.parse(upload.path("expires_at").stringValue(null))).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));

        assertThat(detail(post("/v2/community/images"), me, "{\"mime_type\":\"image/gif\",\"size_bytes\":10}", 415))
                .isEqualTo("unsupported_media_type");
        assertThat(detail(post("/v2/community/images"), me,
                "{\"mime_type\":\"image/png\",\"size_bytes\":" + (10L * 1024 * 1024 + 1) + "}", 413))
                .isEqualTo("upload_too_large");

        assertThat(detail(post("/v2/community/images/{id}/complete", imageId), me, null, 409)).isEqualTo("upload_not_found");
        storage.objects.put(objectKey, 999L);
        assertThat(detail(post("/v2/community/images/{id}/complete", imageId), me, null, 409)).isEqualTo("upload_size_mismatch");
        storage.objects.put(objectKey, 1000L);
        JsonNode done = json(post("/v2/community/images/{id}/complete", imageId), me, null, 200);
        assertThat(done.path("id").stringValue(null)).isEqualTo(imageId.toString());
        assertThat(done.path("url").stringValue(null)).isEqualTo("https://storage.test/get/" + objectKey);
        assertThat(detail(post("/v2/community/images/{id}/complete", imageId), other, null, 404))
                .isEqualTo("community_image_not_found");
        UUID late = begin(me);
        clock.advance(Duration.ofMinutes(31));
        assertThat(detail(post("/v2/community/images/{id}/complete", late), me, null, 409)).isEqualTo("upload_intent_expired");
    }

    @Test
    void aPhotoLosesItsLocationWhetherOrNotTheAppConfirmsIt() throws Exception {
        for (boolean confirmed : List.of(true, false)) {
            byte[] photo = storage.putPhoto("sample.jpg", "jpg");
            UUID id = begin(me, photo.length);
            storage.putPhoto(objectKey(id), "jpg");
            if (confirmed) {
                json(post("/v2/community/images/{id}/complete", id), me, null, 200);
            }
            json(post("/v2/community/posts"), me, write(List.of(id)), 201);

            assertThat(stored(objectKey(id))).as("확인을 불렀나: %s", confirmed).doesNotContain("FakeMake");
        }

        String postId = json(post("/v2/community/posts"), me, write(List.of()), 201).path("id").stringValue(null);
        UUID added = begin(me, storage.putPhoto("sample.jpg", "jpg").length);
        storage.putPhoto(objectKey(added), "jpg");
        json(patch("/v2/community/posts/{id}", postId), me,
                "{\"title\":\"사진 글\",\"body\":\"본문\",\"image_ids\":[\"" + added + "\"]}", 200);
        assertThat(stored(objectKey(added))).as("고치기로 붙인 사진").doesNotContain("FakeMake");

        UUID broken = begin(me);
        storage.objects.put(objectKey(broken), 1000L);
        storage.heads.put(objectKey(broken), "not a photo".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(detail(post("/v2/community/images/{id}/complete", broken), me, null, 415)).isEqualTo("unsupported_media_type");
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(broken)), 400)).isEqualTo("invalid_image");
    }

    @Test
    void postsCarryTheirImagesInOrderOnDetailAndList() throws Exception {
        UUID first = uploaded(me);
        UUID second = uploaded(me);
        // 확인 단계를 건너뛴 사진도 올라와 있으면 붙는다.
        UUID unconfirmed = begin(me);
        storage.objects.put(objectKey(unconfirmed), 1000L);

        JsonNode created = json(post("/v2/community/posts"), me, write(List.of(second, first, unconfirmed)), 201);
        assertThat(ids(created.path("images"))).containsExactly(second.toString(), first.toString(), unconfirmed.toString());
        assertThat(created.path("images").get(0).path("url").stringValue(null))
                .isEqualTo("https://storage.test/get/" + objectKey(second));
        String postId = created.path("id").stringValue(null);

        JsonNode seen = json(get("/v2/community/posts/{id}", postId), other, null, 200);
        assertThat(ids(seen.path("images"))).containsExactly(second.toString(), first.toString(), unconfirmed.toString());
        JsonNode listed = json(get("/v2/community/posts"), other, null, 200).path("posts");
        assertThat(ids(listed.get(0).path("images"))).containsExactly(second.toString(), first.toString(), unconfirmed.toString());

        JsonNode plain = json(post("/v2/community/posts"), me,
                "{\"category_slug\":\"free\",\"title\":\"사진 없음\",\"body\":\"본문\"}", 201);
        assertThat(plain.path("images").isArray()).isTrue();
        assertThat(plain.path("images")).isEmpty();
    }

    @Test
    void attachingRejectsTooManyForeignMissingUnuploadedAndAlreadyAttachedImages() throws Exception {
        List<UUID> six = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            six.add(uploaded(me));
        }
        assertThat(detail(post("/v2/community/posts"), me, write(six), 400)).isEqualTo("too_many_images");
        UUID foreign = uploaded(other);
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(foreign)), 400)).isEqualTo("invalid_image");
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(UUID.randomUUID())), 400)).isEqualTo("invalid_image");
        UUID notUploaded = begin(me);
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(notUploaded)), 400)).isEqualTo("invalid_image");
        UUID once = six.getFirst();
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(once, once)), 400)).isEqualTo("invalid_image");

        json(post("/v2/community/posts"), me, write(List.of(once)), 201);
        assertThat(detail(post("/v2/community/posts"), me, write(List.of(once)), 400)).isEqualTo("invalid_image");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_posts", Long.class)).isEqualTo(1L);
    }

    @Test
    void patchReplacesTheImagesAndDeletesWhatWasDropped() throws Exception {
        UUID a = uploaded(me);
        UUID b = uploaded(me);
        UUID c = uploaded(me);
        String postId = json(post("/v2/community/posts"), me, write(List.of(a, b)), 201).path("id").stringValue(null);

        // image_ids 를 빼면 사진은 그대로다.
        JsonNode same = json(patch("/v2/community/posts/{id}", postId), me, "{\"title\":\"고친 제목\",\"body\":\"본문\"}", 200);
        assertThat(ids(same.path("images"))).containsExactly(a.toString(), b.toString());

        String keyA = objectKey(a);
        JsonNode replaced = json(patch("/v2/community/posts/{id}", postId), me,
                "{\"title\":\"고친 제목\",\"body\":\"본문\",\"image_ids\":[\"" + c + "\",\"" + b + "\"]}", 200);
        assertThat(ids(replaced.path("images"))).containsExactly(c.toString(), b.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_post_images WHERE id=?", Long.class, a)).isZero();
        assertThat(storage.objects).as("뗀 사진의 객체는 지운다").doesNotContainKey(keyA).containsKey(objectKey(b));

        JsonNode cleared = json(patch("/v2/community/posts/{id}", postId), me,
                "{\"title\":\"고친 제목\",\"body\":\"본문\",\"image_ids\":[]}", 200);
        assertThat(cleared.path("images")).isEmpty();
        assertThat(storage.objects).isEmpty();
    }

    @Test
    void deletingThePostDeletesItsImagesAndHiddenPostsKeepThemFromOthers() throws Exception {
        UUID a = uploaded(me);
        String postId = json(post("/v2/community/posts"), me, write(List.of(a)), 201).path("id").stringValue(null);

        jdbc.update("UPDATE community_posts SET status='hidden' WHERE id=?::uuid", postId);
        assertThat(detail(get("/v2/community/posts/{id}", postId), other, null, 404)).isEqualTo("post_not_found");
        assertThat(ids(json(get("/v2/community/posts/{id}", postId), me, null, 200).path("images")))
                .containsExactly(a.toString());
        jdbc.update("UPDATE community_posts SET status='visible' WHERE id=?::uuid", postId);

        String key = objectKey(a);
        assertThat(perform(delete("/v2/community/posts/{id}", postId), me, null).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_post_images", Long.class)).isZero();
        assertThat(storage.objects).doesNotContainKey(key);
    }

    @Test
    void unattachedUploadsAreSweptAfterADayButAttachedOnesStay() throws Exception {
        UUID attached = uploaded(me);
        json(post("/v2/community/posts"), me, write(List.of(attached)), 201);
        UUID loose = uploaded(me);
        String looseKey = objectKey(loose);

        clock.advance(Duration.ofHours(23));
        assertThat(images.sweepUnattached()).isZero();
        clock.advance(Duration.ofHours(2));
        assertThat(images.sweepUnattached()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT id FROM community_post_images", UUID.class)).containsExactly(attached);
        assertThat(storage.objects).doesNotContainKey(looseKey).containsKey(objectKey(attached));
    }

    /** 응답을 글자로 펴서 본다 — 어느 칸(주소 포함)에도 글쓴이의 id 가 없다. */
    @Test
    void anonymousPostsNeverCarryTheAuthorIdAnywhere() throws Exception {
        String postId = json(post("/v2/community/posts"), me, anonymous(List.of(uploaded(me))), 201).path("id").stringValue(null);
        json(post("/v2/community/posts/{id}/comments", postId), me, "{\"body\":\"덧붙여요\",\"anonymous\":true}", 201);

        for (String path : List.of("/v2/community/posts/" + postId, "/v2/community/posts", "/v2/community/posts/" + postId + "/comments")) {
            assertThat(perform(get(path), other, null).getContentAsString()).as(path).contains(postId).doesNotContain(me.toString());
        }
        assertThat(json(get("/v2/community/posts/{id}", postId), other, null, 200).path("images")).hasSize(1);
    }

    @Test
    void legacyKeysOnAnonymousPostsAreHiddenFromOthersUntilRenamed() throws Exception {
        UUID image = legacy(me);
        UUID named = legacy(me);
        String legacyKey = objectKey(image);
        String namedKey = objectKey(named);
        String postId = json(post("/v2/community/posts"), me, anonymous(List.of(image)), 201).path("id").stringValue(null);
        String namedPost = json(post("/v2/community/posts"), me, write(List.of(named)), 201).path("id").stringValue(null);

        assertThat(json(get("/v2/community/posts/{id}", postId), other, null, 200).path("images")).isEmpty();
        assertThat(perform(get("/v2/community/posts/{id}", postId), other, null).getContentAsString()).doesNotContain(me.toString());
        assertThat(ids(json(get("/v2/community/posts/{id}", postId), me, null, 200).path("images"))).containsExactly(image.toString());
        assertThat(ids(json(get("/v2/community/posts/{id}", namedPost), other, null, 200).path("images"))).containsExactly(named.toString());

        // 촬영 정보를 지우기 전에 올린 사진이다.
        storage.putPhoto(legacyKey, "jpg");
        assertThat(stored(legacyKey)).contains("FakeMake");
        // 저장소의 답을 받지 못하면 그대로 두고 다음 차례에 다시 한다.
        storage.afterCopy = key -> {
            throw new IllegalStateException("no answer from the storage");
        };
        assertThatThrownBy(() -> images.renameAnonymous()).isInstanceOf(IllegalStateException.class);
        assertThat(objectKey(image)).isEqualTo(legacyKey);
        storage.afterCopy = null;
        clock.advance(Duration.ofMinutes(31));
        // 앞서 복사만 하고 꺼졌어도 결과가 같다.
        String renamedKey = "community/" + image.toString().replace("-", "") + ".jpg";
        storage.objects.put(renamedKey, 1000L);
        assertThat(images.renameAnonymous()).isEqualTo(1);
        assertThat(images.renameAnonymous()).isZero();

        assertThat(objectKey(image)).isEqualTo(renamedKey);
        assertThat(stored(renamedKey)).as("옮기면서 촬영 정보를 지운다").doesNotContain("FakeMake");
        assertThat(objectKey(named)).as("실명 글의 사진은 그대로다").isEqualTo(namedKey);
        assertThat(storage.objects).containsKeys(renamedKey, namedKey).doesNotContainKey(legacyKey);
        assertThat(ids(json(get("/v2/community/posts/{id}", postId), other, null, 200).path("images"))).containsExactly(image.toString());
    }

    @Test
    void deletingAPostRemovesACopyLeftHalfwayThroughTheRename() throws Exception {
        UUID image = legacy(me);
        String postId = json(post("/v2/community/posts"), me, anonymous(List.of(image)), 201).path("id").stringValue(null);
        storage.objects.put("community/" + image.toString().replace("-", "") + ".jpg", 1000L);

        assertThat(perform(delete("/v2/community/posts/{id}", postId), me, null).getStatus()).isEqualTo(204);
        assertThat(storage.objects).isEmpty();
    }

    /** 올리기 주소는 사진을 붙인 뒤에도 시한까지 쓸 수 있다. */
    @Test
    void aPhotoSentAgainAfterItsRowIsGoneIsDeletedWhenTheAddressExpires() throws Exception {
        for (String how : List.of("글 지우기", "고치면서 떼기", "탈퇴")) {
            storage.clear();
            UUID author = member("지울 사람");
            UUID image = uploaded(author);
            String key = objectKey(image);
            String postId = json(post("/v2/community/posts"), author, write(List.of(image)), 201).path("id").stringValue(null);
            switch (how) {
                case "글 지우기" -> perform(delete("/v2/community/posts/{id}", postId), author, null);
                case "고치면서 떼기" -> json(patch("/v2/community/posts/{id}", postId), author,
                        "{\"title\":\"사진 글\",\"body\":\"본문\",\"image_ids\":[]}", 200);
                default -> json(delete("/v2/me"), author, null, 200);
            }
            assertThat(storage.objects).as(how).isEmpty();

            storage.put(key);
            cleanup.runDue();
            assertThat(storage.objects).as(how + ": 주소가 살아 있는 동안은 기다린다").containsKey(key);
            clock.advance(Duration.ofMinutes(31));
            cleanup.runDue();
            assertThat(storage.objects).as(how).isEmpty();
        }
    }

    @Test
    void pendingUploadsAreCappedPerPerson() throws Exception {
        for (int i = 0; i < 20; i++) {
            begin(me);
        }
        assertThat(detail(post("/v2/community/images"), me, "{\"mime_type\":\"image/jpeg\",\"size_bytes\":1000}", 429))
                .isEqualTo("too_many_pending_images");
        begin(other);
    }

    @Test
    void uploadsThatNeverArrivedStopCountingOnceTheirTimeIsUp() throws Exception {
        uploaded(me);
        for (int i = 0; i < 19; i++) {
            begin(me);
        }
        clock.advance(Duration.ofMinutes(31));

        for (int i = 0; i < 19; i++) {
            begin(me);
        }
        assertThat(detail(post("/v2/community/images"), me, "{\"mime_type\":\"image/jpeg\",\"size_bytes\":1000}", 429))
                .as("올라온 한 장은 붙이거나 지워질 때까지 센다").isEqualTo("too_many_pending_images");
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private UUID begin(UUID user) throws Exception {
        return begin(user, 1000);
    }

    private UUID begin(UUID user, int sizeBytes) throws Exception {
        return UUID.fromString(json(post("/v2/community/images"), user,
                "{\"mime_type\":\"image/jpeg\",\"size_bytes\":" + sizeBytes + "}", 201).path("image_id").stringValue(null));
    }

    private UUID uploaded(UUID user) throws Exception {
        UUID id = begin(user);
        storage.objects.put(objectKey(id), 1000L);
        json(post("/v2/community/images/{id}/complete", id), user, null, 200);
        return id;
    }

    /** 키를 바꾸기 전에 올린 사진. */
    private UUID legacy(UUID user) throws Exception {
        UUID id = uploaded(user);
        String key = "community/" + user + "/" + id.toString().replace("-", "") + ".jpg";
        storage.objects.put(key, storage.objects.remove(objectKey(id)));
        jdbc.update("UPDATE community_post_images SET object_key=? WHERE id=?", key, id);
        return id;
    }

    private String stored(String key) {
        return new String(storage.heads.get(key), java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private String anonymous(List<UUID> imageIds) throws Exception {
        return write(imageIds).replaceFirst("\\{", "{\"anonymous\":true,");
    }

    private String objectKey(UUID imageId) {
        return jdbc.queryForObject("SELECT object_key FROM community_post_images WHERE id=?", String.class, imageId);
    }

    private String write(List<UUID> imageIds) throws Exception {
        return mapper.writeValueAsString(Map.of(
                "category_slug", "free", "title", "사진 글", "body", "본문",
                "image_ids", imageIds.stream().map(UUID::toString).toList()));
    }

    private UUID member(String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        AccountFixtures.passGate(jdbc, id);
        jdbc.update("UPDATE user_profiles SET name=? WHERE user_id=?", name, id);
        return id;
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, UUID user, String body) throws Exception {
        request.header("Authorization", "Bearer " + jwt.issueAccessToken(user).value());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, UUID user, String body, int status) throws Exception {
        MockHttpServletResponse response = perform(request, user, body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return mapper.readTree(response.getContentAsString());
    }

    private String detail(MockHttpServletRequestBuilder request, UUID user, String body, int status) throws Exception {
        return json(request, user, body, status).path("detail").stringValue(null);
    }

    private static List<String> ids(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.path("id").stringValue(null)));
        return values;
    }
}
