package com.acttub.actingapi.library.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.operation.AccountCleanup;
import com.acttub.actingapi.integration.media.PosterFrameExtractor;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.PostgresContainerSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * practice.record·practice.library 의 "검증 방법" 가운데 서버가 맡는 항목을 HTTP 와 실제 Postgres 로 본다.
 * 오브젝트 스토리지는 메모리의 가짜다 — 기기가 PUT 하는 자리는 그 가짜에 직접 넣어 흉내 낸다.
 *
 * <p>여기서 보지 못하는 것: 기기의 촬영·압축·크기 검사와 업로드 큐(앱), presigned PUT 과 서명 주소의 실제 만료
 * (저장소), 옛 기기 보관함 옮기기(앱), 포스터의 실제 ffmpeg 추출({@code PosterFrameExtractorTest} 가 본다 — 여기서는
 * 실행기를 흉내 낸다). 회차·참여작이 참조하는 자리는 {@code practices} 에 행을 직접 넣어 본다 —
 * 회차 API 는 PA2 의 것이고 챌린지 참여작 테이블은 아직 없다.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    // 포스터 워커는 테스트가 직접 부른다(스케줄러는 test application.properties 가 끈다).
    "VIDEO_POSTER_ENABLED=false"})
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, FakeObjectStorage.Fixture.class, VideoLibraryIT.Fixture.class})
class VideoLibraryIT {
    private static final AtomicInteger ADDRESSES = new AtomicInteger();
    private static final long QUOTA_GATE = 546_006L;
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Value("${spring.datasource.url}")
    private String databaseUrl;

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
    FakeObjectStorage storage;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("videoShelf")
    com.acttub.actingapi.integration.storage.StoredVideos storedVideos;

    @Autowired
    AccountCleanup cleanup;

    @Autowired
    VideoPosterWorker posters;

    @Autowired
    FakeFrames frames;

    @Autowired
    VideoService videoService;

    private final Map<String, UUID> documents = new LinkedHashMap<>();
    private UUID member;
    private String bearer;
    private String address;

    @BeforeEach
    void setUp() {
        jdbc.execute("DROP TRIGGER IF EXISTS hold_video_insert ON videos");
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        documents.clear();
        for (String type : List.of("terms", "privacy", "ai_analysis", "retention")) {
            UUID id = UUID.randomUUID();
            documents.put(type, id);
            jdbc.update("""
                    INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                    VALUES (?,?,'v1',?,?,?,?)
                    """, id, type, type + " 제목", type + " 본문", !"retention".equals(type), PUBLISHED);
        }
        storage.clear();
        frames.reset();
        clock.set(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        address = "10.56.0." + ADDRESSES.incrementAndGet();
        member = member();
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
    }

    @Test
    @DisplayName("practice.record: 촬영 뒤 마무리까지 하고 아무것도 고르지 않음 — videos 1행이고 practices·ai_jobs 행이 없으며 보관함에 보인다. "
            + "마무리 응답 유실 뒤 같은 예약으로 재전송 — 200 이고 같은 영상, 행 하나")
    void practiceRecord_completingAnIntentStoresExactlyOneVideo() throws Exception {
        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000_000, 12_000)), 201);

        assertThat(intent.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder("intent_id", "upload_url", "expires_at");
        assertThat(intent.path("upload_url").stringValue(null)).startsWith("https://storage.test/put/videos/" + member + "/");
        assertThat(Instant.parse(intent.path("expires_at").stringValue(null))).isEqualTo(clock.instant().plus(VideoRules.INTENT_TTL));
        assertThat(count("videos")).as("마무리 전에는 보관함에 없다").isZero();

        deviceUploads(intent, 1_000_000);
        JsonNode created = json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 201);

        assertThat(created.propertyNames().iterator()).toIterable().containsExactlyInAnyOrder(
                "id", "duration_ms", "byte_size", "content_type", "favorite", "purged_at", "created_at", "usage", "practice_title",
                "playback_url", "playback_expires_at", "poster_url");
        assertThat(created.path("poster_url").isNull()).as("포스터는 마무리를 기다리지 않고 워커가 뒤에 만든다").isTrue();
        assertThat(LenientJson.intValue(created.path("duration_ms"))).isEqualTo(12_000);
        assertThat(LenientJson.longValue(created.path("byte_size"))).isEqualTo(1_000_000L);
        assertThat(created.path("content_type").stringValue(null)).isEqualTo("video/mp4");
        assertThat(created.path("favorite").booleanValue(false)).isFalse();
        assertThat(created.path("purged_at").isNull()).isTrue();
        assertThat(LenientJson.intValue(created.path("usage").path("practice_count"))).isZero();
        assertThat(LenientJson.intValue(created.path("usage").path("entry_count"))).isZero();
        assertThat(count("videos")).isEqualTo(1);
        assertThat(count("practices")).isZero();
        assertThat(count("ai_jobs")).isZero();
        assertThat(count("video_transcripts")).as("보관만 하면 받아쓰기를 만들지 않는다").isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM upload_intents", String.class)).isEqualTo("finalized");
        assertThat(jdbc.queryForObject("SELECT video_id FROM upload_intents", UUID.class))
                .isEqualTo(UUID.fromString(created.path("id").stringValue(null)));
        JsonNode list = json(get("/v2/videos"), 200);
        assertThat(list.path("videos")).hasSize(1);
        assertThat(list.path("videos").get(0).path("id").stringValue(null)).isEqualTo(created.path("id").stringValue(null));
        assertThat(list.path("videos").get(0).path("playback_url").isNull()).as("목록에는 재생 주소가 없다").isTrue();
        assertThat(list.path("next_cursor").isNull()).isTrue();

        JsonNode replayed = json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 200);
        assertThat(replayed.path("id").stringValue(null)).isEqualTo(created.path("id").stringValue(null));
        assertThat(count("videos")).isEqualTo(1);
    }

    @Test
    @DisplayName("practice.record: 확정된 영상의 파일은 바뀌지 않는다 — 올린 자리에 다른 파일을 다시 올려도, 응답을 못 받은 기기가 31분 뒤 같은 요청 "
            + "id 로 자리를 다시 받아 올려도 마무리는 200 같은 영상이고 파일과 검증값이 그대로다. 올린 자리는 주소의 시한 뒤에 지운다")
    void practiceRecord_aFinalizedVideoNeverChanges() throws Exception {
        String body = intentBody(UUID.randomUUID(), "video/mp4", 1_000_000, 12_000);
        JsonNode intent = json(post("/v2/videos/intents").content(body), 201);
        deviceUploads(intent, 1_000_000);
        String slot = storage.presigned.getLast();
        UUID video = UUID.fromString(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 201).path("id").stringValue(null));
        String key = objectKey(video);
        String etag = comparedEtag(video);
        assertThat(key).isNotEqualTo(slot).doesNotContain(member.toString());
        assertThat(etag).isEqualTo(storage.head(key).etag());

        storage.etags.put(slot, "etag-replaced");
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 200).path("id").stringValue(null))
                .isEqualTo(video.toString());
        assertThat(storage.head(key).etag()).isEqualTo(etag);
        assertThat(comparedEtag(video)).isEqualTo(etag);

        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        cleanup.runDue();
        assertThat(storage.objects).containsOnlyKeys(key);
        JsonNode again = json(post("/v2/videos/intents").content(body), 201);
        String spare = storage.presigned.getLast();
        assertThat(intentId(again)).isEqualTo(intentId(intent));
        assertThat(spare).isNotIn(slot, key);
        storage.objects.put(spare, 1_000_000L);
        JsonNode replayed = json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 200);
        assertThat(replayed.path("id").stringValue(null)).isEqualTo(video.toString());
        assertThat(comparedEtag(video)).isEqualTo(etag);
        assertThat(count("videos")).isEqualTo(1);

        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        cleanup.runDue();
        assertThat(storage.objects).containsOnlyKeys(key);
    }

    @Test
    @DisplayName("practice.record: 예전에 올린 자리를 그대로 쓰는 영상 — 같은 요청 id 로 자리를 다시 받아도 영상과 다른 자리이고, 그 자리를 지울 때 영상이 남는다")
    void practiceRecord_aVideoFinalizedBeforeCopiesKeepsItsFile() throws Exception {
        String body = intentBody(UUID.randomUUID(), "video/mp4", 1_000_000, 12_000);
        JsonNode intent = json(post("/v2/videos/intents").content(body), 201);
        String slot = storage.presigned.getLast();
        UUID video = seedVideo(member, 1_000_000, null);
        jdbc.update("UPDATE videos SET object_key=? WHERE id=?", slot, video);
        jdbc.update("UPDATE upload_intents SET status='finalized',video_id=?,etag='e',finalized_at=now() WHERE id=?", video, intentId(intent));
        storage.objects.clear();
        storage.objects.put(slot, 1_000_000L);

        json(post("/v2/videos/intents").content(body), 201);
        String spare = storage.presigned.getLast();
        assertThat(spare).isNotEqualTo(slot);
        storage.objects.put(spare, 1_000_000L);
        json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 200);
        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        cleanup.runDue();

        assertThat(storage.objects).containsOnlyKeys(slot);
        assertThat(objectKey(video)).isEqualTo(slot);
    }

    @Test
    @DisplayName("practice.record: 복사 뒤 확정하지 못하고 끊긴 마무리 — 다시 마무리하면 영상 하나가 생기고, 남은 복사본과 올린 자리는 장부가 지운다")
    void practiceRecord_aCompletionCutAfterTheCopyCanBeRepeated() throws Exception {
        JsonNode intent = json(post("/v2/videos/intents")
                .content(intentBody(UUID.randomUUID(), "video/quicktime", 1_000, 1_000)), 201);
        deviceUploads(intent, 1_000);
        storage.afterCopy = copied -> { throw new IllegalStateException("connection lost"); };
        assertThat(perform(post("/v2/videos/intents/{id}/complete", intentId(intent)), bearer).getStatus()).isEqualTo(500);
        assertThat(count("videos")).isZero();
        assertThat(storage.objects).as("올린 자리와 주인 없는 복사본").hasSize(2);

        storage.afterCopy = null;
        UUID video = UUID.fromString(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 201).path("id").stringValue(null));
        assertThat(objectKey(video)).endsWith(".mov");
        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        cleanup.runDue();
        assertThat(storage.objects).containsOnlyKeys(objectKey(video));
        assertThat(count("account_cleanup_operations")).isZero();
        assertThat(count("videos")).isEqualTo(1);
    }

    @Test
    @DisplayName("practice.record: 같은 예약의 마무리 둘이 겹침 — 둘 다 복사한 뒤라도 영상은 하나이고 201 과 200 이 같은 영상이며, 늦은 쪽의 복사본은 바로 지운다")
    void practiceRecord_twoCompletionsOfOneIntentMakeOneVideo() throws Exception {
        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 1_000)), 201);
        deviceUploads(intent, 1_000);
        String slot = storage.presigned.getLast();
        var bothCopied = new java.util.concurrent.CyclicBarrier(2);
        storage.afterCopy = copied -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("파일 복사는 트랜잭션 밖이다").isFalse();
            try {
                bothCopied.await(20, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        };
        List<MockHttpServletResponse> answers;
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> perform(post("/v2/videos/intents/{id}/complete", intentId(intent)), bearer));
            var second = pool.submit(() -> perform(post("/v2/videos/intents/{id}/complete", intentId(intent)), bearer));
            answers = List.of(first.get(), second.get());
        }
        assertThat(answers).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 200);
        UUID video = jdbc.queryForObject("SELECT id FROM videos", UUID.class);
        for (var answer : answers) {
            assertThat(mapper.readTree(answer.getContentAsString()).path("id").stringValue(null)).isEqualTo(video.toString());
        }
        assertThat(storage.objects).containsOnlyKeys(slot, objectKey(video));
    }

    @Test
    @DisplayName("practice.record: 얼굴 가리기를 켜고 올린 영상의 마무리 — 본문 face_mosaic true 를 받아 201 로 영상을 만든다. "
            + "본문의 모르는 키는 422 이고 영상이 생기지 않는다")
    void practiceRecord_completeAcceptsFaceMosaic() throws Exception {
        JsonNode rejected = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        deviceUploads(rejected, 1_000);
        assertThat(perform(post("/v2/videos/intents/{id}/complete", intentId(rejected)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"face_mosaic\":true,\"blur\":true}"), bearer).getStatus()).isEqualTo(422);
        assertThat(count("videos")).isZero();

        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        deviceUploads(intent, 1_000);
        JsonNode created = json(post("/v2/videos/intents/{id}/complete", intentId(intent)).content("{\"face_mosaic\":true}"), 201);
        assertThat(LenientJson.longValue(created.path("byte_size"))).isEqualTo(1_000L);
        assertThat(count("videos")).isEqualTo(1);
    }

    @Test
    @DisplayName("practice.record: 촬영 위치가 적힌 영상을 확정 — 보관함의 파일에는 위치가 없고 검증값은 그 파일의 것이다. "
            + "영상으로 읽히지 않는 파일 — 422 video_not_ready 이고 영상이 생기지 않는다")
    void practiceRecord_theStoredVideoCarriesNoLocation() throws Exception {
        UUID request = UUID.randomUUID();
        byte[] video = storage.putVideo("probe.mov");
        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(request, "video/quicktime", video.length, 4_000)), 201);
        storage.putVideo(uploadedKey(intent));

        json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 201);

        String objectKey = jdbc.queryForObject("SELECT object_key FROM videos", String.class);
        String stored = new String(storage.read(objectKey, 0, video.length), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThat(stored).hasSize(video.length).doesNotContain("37.5", "ISO6709");
        assertThat(jdbc.queryForObject("SELECT etag FROM upload_intents", String.class)).isEqualTo(storage.head(objectKey).etag());

        JsonNode broken = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 40, 4_000)), 201);
        storage.put(uploadedKey(broken), java.util.Arrays.copyOf("\0\0\0\u0010ftypisom".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), 40));
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(broken)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
        assertThat(count("videos")).isEqualTo(1);
    }

    @Test
    @DisplayName("practice.record: 이미 올라간 영상을 다시 쓰는 일은 파일이 남은 영상만 보고, 검증값은 그 영상을 확정한 예약에만 적는다")
    void practiceRecord_theExpectedChecksumOfAStoredVideoCanBeReplaced() throws Exception {
        for (int i = 0; i < 2; i++) {
            JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 4_000)), 201);
            deviceUploads(intent, 1_000);
            json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 201);
        }
        List<String> keys = storedVideos.videoKeys();
        assertThat(keys).containsExactlyInAnyOrderElementsOf(jdbc.queryForList("SELECT object_key FROM videos", String.class)).hasSize(2);

        storedVideos.expect(keys.getFirst(), null);
        assertThat(etagOf(keys.getFirst())).isNull();
        assertThat(etagOf(keys.getLast())).isNotNull();
        storedVideos.expect(keys.getFirst(), "new");
        assertThat(etagOf(keys.getFirst())).isEqualTo("new");

        jdbc.update("UPDATE videos SET purged_at=now() WHERE object_key=?", keys.getFirst());
        assertThat(storedVideos.videoKeys()).containsExactly(keys.getLast());
    }

    private String etagOf(String objectKey) {
        return jdbc.queryForObject(
                "SELECT u.etag FROM upload_intents u JOIN videos v ON v.id=u.video_id WHERE v.object_key=?", String.class, objectKey);
    }

    @Test
    @DisplayName("practice.record: 100MiB + 1바이트 메타 — 422 video_too_large. 5분 1초 — 422 video_too_long. 정확히 100MiB·5분 — 예약된다. "
            + "실제 올라온 바이트가 메타와 다름 — 422 video_not_ready 이고 영상이 생기지 않는다")
    void practiceRecord_sizeAndDurationLimitsAndByteMismatch() throws Exception {
        assertThat(json(post("/v2/videos/intents")
                .content(intentBody(UUID.randomUUID(), "video/mp4", VideoRules.FILE_MAX_BYTES + 1, 10_000)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_too_large\"}"));
        assertThat(json(post("/v2/videos/intents")
                .content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, VideoRules.DURATION_MAX_MS + 1_000)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_too_long\"}"));
        assertThat(count("upload_intents")).isZero();

        JsonNode limit = json(post("/v2/videos/intents")
                .content(intentBody(UUID.randomUUID(), "video/mp4", VideoRules.FILE_MAX_BYTES, VideoRules.DURATION_MAX_MS)), 201);
        deviceUploads(limit, VideoRules.FILE_MAX_BYTES);
        assertThat(LenientJson.longValue(json(post("/v2/videos/intents/{id}/complete", intentId(limit)), 201).path("byte_size")))
                .isEqualTo(VideoRules.FILE_MAX_BYTES);

        JsonNode other = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/quicktime", 2_000, 9_000)), 201);
        deviceUploads(other, 2_222);
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(other)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
        assertThat(count("videos")).as("메타와 다른 파일은 영상이 되지 않는다").isEqualTo(1);

        // 아직 올라오지 않은 예약의 마무리도 같은 답이다.
        JsonNode pending = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 3_000, 9_000)), 201);
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(pending)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
    }

    @Test
    @DisplayName("practice.record: 총량 5GiB 를 넘긴 회원의 새 업로드 — 422 video_quota 이고 기존 행은 그대로다. 게스트 500MiB 도 같다. "
            + "이관으로 총량을 넘긴 회원 — 기존은 모두 보이고 새 업로드만 422")
    void practiceRecord_quotaRejectsOnlyNewUploads() throws Exception {
        seedVideo(member, VideoRules.MEMBER_QUOTA_BYTES - 1_000, null);

        assertThat(json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 2_000, 9_000)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_quota\"}"));
        assertThat(count("videos")).isEqualTo(1);
        assertThat(count("upload_intents")).as("예약도 만들지 않는다").isZero();
        // 남은 자리에 딱 맞는 업로드는 된다.
        JsonNode fits = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        deviceUploads(fits, 1_000);
        json(post("/v2/videos/intents/{id}/complete", intentId(fits)), 201);

        Guest guest = consentedGuest();
        seedVideo(guest.id(), VideoRules.GUEST_QUOTA_BYTES, null);
        assertThat(json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)),
                guest.bearer(), 422)).isEqualTo(mapper.readTree("{\"detail\":\"video_quota\"}"));

        transfer(guest);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos WHERE user_id=?", Integer.class, member))
                .as("이관으로 넘어도 기존은 모두 보존한다").isEqualTo(3);
        assertThat(json(get("/v2/videos"), 200).path("videos")).hasSize(3);
        assertThat(json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_quota\"}"));
    }

    @Test
    @DisplayName("practice.record: 총량을 넘어 expired 가 된 예약은 끝이다 — 공간을 비운 뒤 같은 예약을 다시 마무리해도 422 upload_expired 이고 "
            + "삭제 장부에 오른 객체로 영상을 만들지 않는다")
    void practiceRecord_anIntentExpiredByTheQuotaStaysExpired() throws Exception {
        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 2_000, 9_000)), 201);
        String key = jdbc.queryForObject("SELECT object_key FROM upload_intents WHERE id=?", String.class, intentId(intent));
        deviceUploads(intent, 2_000);
        UUID filler = seedVideo(member, VideoRules.MEMBER_QUOTA_BYTES - 1_000, null);
        storage.failing.add(key);
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_quota\"}"));
        assertThat(jdbc.queryForObject("SELECT status FROM upload_intents WHERE id=?", String.class, intentId(intent)))
                .isEqualTo("expired");
        assertThat(count("account_cleanup_operations")).as("지우지 못한 객체가 장부에 남아 있다").isEqualTo(1);

        jdbc.update("DELETE FROM videos WHERE id=?", filler);
        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"upload_expired\"}"));
        assertThat(count("videos")).isZero();
        assertThat(count("account_cleanup_operations")).as("장부에 한 번만 오른다").isEqualTo(1);
    }

    @Test
    @DisplayName("practice.record: 한도 직전에 동시 업로드 둘 — 하나만 확정되고 다른 것은 422 video_quota 다(사용자 행에서 줄을 선다)")
    void practiceRecord_concurrentCompletionsCannotBothPassTheQuota() throws Exception {
        seedVideo(member, VideoRules.MEMBER_QUOTA_BYTES - 1_500, null);
        JsonNode first = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        JsonNode second = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        deviceUploads(first, 1_000);
        deviceUploads(second, 1_000);
        holdVideoInserts();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses;
        try (Connection gate = outsideConnection()) {
            try (Statement statement = gate.createStatement()) {
                statement.execute("SELECT pg_advisory_lock(" + QUOTA_GATE + ")");
            }
            Future<Integer> one = pool.submit(() -> perform(post("/v2/videos/intents/{id}/complete", intentId(first)), bearer).getStatus());
            awaitUntil("첫 확정이 문 앞에 서기", 1, this::lockWaiters);
            Future<Integer> two = pool.submit(() -> perform(post("/v2/videos/intents/{id}/complete", intentId(second)), bearer).getStatus());
            awaitUntil("둘째 확정이 사용자 행에서 줄을 서기", 2, this::lockWaiters);
            try (Statement statement = gate.createStatement()) {
                statement.execute("SELECT pg_advisory_unlock(" + QUOTA_GATE + ")");
            }
            statuses = List.of(one.get(), two.get());
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).as("하나는 만들어지고 하나는 거절된다").containsExactlyInAnyOrder(201, 422);
        assertThat(count("videos")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COALESCE(sum(byte_size),0) FROM videos", Long.class))
                .isLessThanOrEqualTo(VideoRules.MEMBER_QUOTA_BYTES);
    }

    @Test
    @DisplayName("practice.record: 올릴 자리만 받고 31분 뒤 마무리 — 422 upload_expired 이고 videos 행이 없으며 미확정 객체가 삭제 장부에 들어간다. "
            + "장부가 성공하면 객체가 없다")
    void practiceRecord_expiredIntentsLeaveNoVideoAndScheduleTheObject() throws Exception {
        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 5_000, 9_000)), 201);
        deviceUploads(intent, 5_000);

        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));

        assertThat(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"upload_expired\"}"));
        assertThat(count("videos")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM upload_intents", String.class)).isEqualTo("expired");
        assertThat(count("account_cleanup_operations")).as("장부가 시도했고 성공해 남지 않는다").isZero();
        assertThat(storage.objects).as("미확정 객체는 지워졌다").isEmpty();

        // 저장소가 거절하면 키가 장부에 남아 다시 시도된다.
        JsonNode stubborn = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 5_000, 9_000)), 201);
        String key = jdbc.queryForObject(
                "SELECT object_key FROM upload_intents WHERE id=?", String.class, intentId(stubborn));
        deviceUploads(stubborn, 5_000);
        storage.failing.add(key);
        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        json(post("/v2/videos/intents/{id}/complete", intentId(stubborn)), 422);
        assertThat(jdbc.queryForObject("SELECT kind FROM account_cleanup_operations", String.class)).isEqualTo("object_delete");
        assertThat(storage.objects).containsKey(key);

        storage.failing.clear();
        clock.advance(Duration.ofMinutes(6));
        cleanup.runDue();
        assertThat(storage.objects).isEmpty();
        assertThat(count("account_cleanup_operations")).isZero();
    }

    @Test
    @DisplayName("practice.record: 같은 요청 id 로 자리를 다시 받음 — 같은 예약이고 행이 늘지 않는다. 같은 id·다른 본문 — 422 request_fingerprint_mismatch. "
            + "X-Request-Id 가 본문과 다르면 422 배열, MP4·MOV 가 아니면 422 배열")
    void practiceRecord_intentsAreIdempotentPerRequestId() throws Exception {
        UUID requestId = UUID.randomUUID();
        JsonNode first = json(post("/v2/videos/intents").header("X-Request-Id", requestId.toString())
                .content(intentBody(requestId, "video/mp4", 4_000, 9_000)), 201);
        JsonNode again = json(post("/v2/videos/intents").header("X-Request-Id", requestId.toString())
                .content(intentBody(requestId, "video/mp4", 4_000, 9_000)), 201);

        assertThat(again.path("intent_id").stringValue(null)).isEqualTo(first.path("intent_id").stringValue(null));
        assertThat(again.path("upload_url").stringValue(null)).as("같은 객체 키로 이어 올린다")
                .isEqualTo(first.path("upload_url").stringValue(null));
        assertThat(count("upload_intents")).isEqualTo(1);

        assertThat(json(post("/v2/videos/intents").content(intentBody(requestId, "video/mp4", 9_999, 9_000)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));
        assertThat(count("upload_intents")).isEqualTo(1);

        MockHttpServletResponse mismatch = perform(post("/v2/videos/intents")
                .header("X-Request-Id", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(intentBody(UUID.randomUUID(), "video/mp4", 4_000, 9_000)), bearer);
        assertThat(mismatch.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(mismatch.getContentAsString()).path("detail").get(0).path("loc"))
                .extracting(LenientJson::asText).containsExactly("header", "X-Request-Id");

        for (String body : List.of(
                intentBody(UUID.randomUUID(), "video/webm", 4_000, 9_000),
                intentBody(UUID.randomUUID(), "image/png", 4_000, 9_000),
                "{\"request_id\":\"" + UUID.randomUUID() + "\",\"content_type\":\"video/mp4\",\"byte_size\":100}",
                "{}")) {
            MockHttpServletResponse rejected = perform(
                    post("/v2/videos/intents").contentType(MediaType.APPLICATION_JSON).content(body), bearer);
            assertThat(rejected.getStatus()).as(body).isEqualTo(422);
            assertThat(mapper.readTree(rejected.getContentAsString()).path("detail").isArray()).as(body).isTrue();
        }
    }

    @Test
    @DisplayName("account.guest·practice.record: 동의하지 않은 새 게스트의 올리기 — 403 consent_required 와 이용약관·개인정보·AI 분석 동의 셋. "
            + "동의 뒤에는 보관함의 모든 경로가 열린다")
    void practiceRecord_aGuestNeedsTheThreePracticeConsents() throws Exception {
        Guest guest = guest();

        MockHttpServletResponse blocked = perform(post("/v2/videos/intents").contentType(MediaType.APPLICATION_JSON)
                .content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), guest.bearer());

        assertThat(blocked.getStatus()).isEqualTo(403);
        JsonNode body = mapper.readTree(blocked.getContentAsString());
        assertThat(body.path("detail").stringValue(null)).isEqualTo("consent_required");
        assertThat(body.path("pending_consents")).extracting(document -> document.path("type").stringValue(null))
                .as("보관만 하는 데에도 AI 분석 동의를 받는다").containsExactly("terms", "privacy", "ai_analysis");
        assertThat(count("upload_intents")).isZero();

        for (String type : List.of("terms", "privacy", "ai_analysis")) {
            consent(guest, type, "terms".equals(type));
        }

        JsonNode intent = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)),
                guest.bearer(), 201);
        deviceUploads(intent, 1_000);
        String videoId = json(post("/v2/videos/intents/{id}/complete", intentId(intent)), guest.bearer(), 201)
                .path("id").stringValue(null);
        assertThat(perform(get("/v2/videos"), guest.bearer()).getStatus()).isEqualTo(200);
        assertThat(perform(get("/v2/videos/{id}", videoId), guest.bearer()).getStatus()).isEqualTo(200);
        assertThat(perform(delete("/v2/videos/{id}", videoId), guest.bearer()).getStatus()).isEqualTo(204);
    }

    @Test
    @DisplayName("practice.library: 보관함 조회 — 최신 저장순이고 예시 영상이 없다. 최근 7일 필터는 7일 안의 것만, 즐겨찾기 필터는 표시한 것만. "
            + "즐겨찾기 토글이 videos.favorite 을 바꾼다. 모르는 필터는 422 배열")
    void practiceLibrary_listFiltersAndFavorite() throws Exception {
        UUID old = seedVideo(member, 1_000, clock.instant().minus(Duration.ofDays(9)));
        UUID middle = seedVideo(member, 1_000, clock.instant().minus(Duration.ofDays(3)));
        UUID fresh = seedVideo(member, 1_000, clock.instant().minus(Duration.ofHours(1)));
        seedVideo(member(), 1_000, null);

        assertThat(json(get("/v2/videos"), 200).path("videos")).extracting(video -> video.path("id").stringValue(null))
                .as("최신 저장순, 남의 것은 없다").containsExactly(fresh.toString(), middle.toString(), old.toString());
        assertThat(json(get("/v2/videos?filter=recent7"), 200).path("videos"))
                .extracting(video -> video.path("id").stringValue(null)).containsExactly(fresh.toString(), middle.toString());
        assertThat(json(get("/v2/videos?filter=favorite"), 200).path("videos")).isEmpty();

        JsonNode marked = json(patch("/v2/videos/{id}", old).content("{\"favorite\":true}"), 200);

        assertThat(marked.path("favorite").booleanValue(false)).isTrue();
        assertThat(jdbc.queryForObject("SELECT favorite FROM videos WHERE id=?", Boolean.class, old)).isTrue();
        assertThat(json(get("/v2/videos?filter=favorite"), 200).path("videos"))
                .extracting(video -> video.path("id").stringValue(null)).containsExactly(old.toString());
        assertThat(json(patch("/v2/videos/{id}", old).content("{\"favorite\":false}"), 200).path("favorite").booleanValue(false))
                .isFalse();
        assertThat(json(get("/v2/videos?filter=favorite"), 200).path("videos")).isEmpty();

        MockHttpServletResponse unknown = perform(get("/v2/videos?filter=weekly"), bearer);
        assertThat(unknown.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(unknown.getContentAsString()).path("detail").isArray()).isTrue();
        assertThat(perform(patch("/v2/videos/{id}", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"favorite\":true}"), bearer).getStatus()).as("없는 영상").isEqualTo(404);
    }

    @Test
    @DisplayName("practice.library: 보관함은 30개씩 넘기고 다음 자리 커서로 나머지를 준다. 못 읽는 커서는 처음부터다")
    void practiceLibrary_pagesThirtyAtATimeAndIgnoresAnUnreadableCursor() throws Exception {
        List<UUID> saved = new java.util.ArrayList<>();
        for (int i = 0; i < VideoRules.PAGE_SIZE + 2; i++) {
            saved.add(0, seedVideo(member, 1_000, clock.instant().minus(Duration.ofMinutes(100 - i))));
        }
        JsonNode first = json(get("/v2/videos"), 200);
        assertThat(first.path("videos")).hasSize(VideoRules.PAGE_SIZE);
        assertThat(first.path("videos").get(0).path("id").stringValue(null)).isEqualTo(saved.get(0).toString());
        String cursor = first.path("next_cursor").stringValue(null);
        assertThat(cursor).isNotBlank();
        JsonNode second = json(get("/v2/videos").param("cursor", cursor), 200);
        assertThat(second.path("videos")).extracting(video -> video.path("id").stringValue(null))
                .containsExactly(saved.get(VideoRules.PAGE_SIZE).toString(), saved.get(VideoRules.PAGE_SIZE + 1).toString());
        assertThat(second.path("next_cursor").isNull()).isTrue();
        assertThat(json(get("/v2/videos").param("cursor", "not-a-cursor!"), 200).path("videos").get(0).path("id").stringValue(null))
                .isEqualTo(saved.get(0).toString());
    }

    @Test
    @DisplayName("practice.record: 없는 예약의 마무리는 404 upload_intent_not_found. 매일 정리가 시한 지난 예약을 치우고 객체를 지운다")
    void practiceRecord_unknownIntentsAreNotFoundAndTheDailySweepExpiresStaleIntents() throws Exception {
        assertThat(json(post("/v2/videos/intents/{id}/complete", UUID.randomUUID()), 404))
                .isEqualTo(mapper.readTree("{\"detail\":\"upload_intent_not_found\"}"));
        JsonNode stale = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 5_000, 9_000)), 201);
        deviceUploads(stale, 5_000);
        JsonNode fresh = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 5_000, 9_000)), 201);
        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 5_000, 9_000)), 201);

        assertThat(videoService.sweepExpiredIntents()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT status FROM upload_intents WHERE id IN (?,?)", String.class,
                intentId(stale), intentId(fresh))).containsOnly("expired");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM upload_intents WHERE status='pending'", Long.class)).isEqualTo(1L);
        assertThat(storage.objects).isEmpty();
        assertThat(videoService.sweepExpiredIntents()).isZero();
    }

    @Test
    @DisplayName("practice.library: 두 회차가 참조하는 영상 삭제 — 422 video_in_use 이고 영상·회차가 그대로이며 상세에 회차 2개가 보인다. "
            + "참조 없는 영상 삭제 — 조회에 없고 받아쓰기가 함께 지워지며 객체는 장부가 지운다. 남의 영상·두 번째 삭제 — 404")
    void practiceLibrary_deleteOnlyWhenNothingReferencesTheVideo() throws Exception {
        UUID used = seedVideo(member, 1_000, null);
        UUID free = seedVideo(member, 1_000, null);
        seedPractice(member, used, 1);
        seedPractice(member, used, 2);
        seedTranscript(free);
        seedTranscript(used);
        String usedKey = objectKey(used);
        String freeKey = objectKey(free);

        MockHttpServletResponse refused = perform(delete("/v2/videos/{id}", used), bearer);

        assertThat(refused.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(refused.getContentAsString())).isEqualTo(mapper.readTree("{\"detail\":\"video_in_use\"}"));
        assertThat(count("videos")).isEqualTo(2);
        assertThat(count("practices")).isEqualTo(2);
        assertThat(storage.objects).containsKeys(usedKey, freeKey);
        JsonNode detail = json(get("/v2/videos/{id}", used), 200);
        assertThat(LenientJson.intValue(detail.path("usage").path("practice_count"))).as("화면이 보여 줄 사용처").isEqualTo(2);
        assertThat(LenientJson.intValue(detail.path("usage").path("entry_count"))).isZero();
        assertThat(detail.path("practice_title").isNull()).as("이름 없는 연습").isTrue();
        jdbc.update("UPDATE practices SET title='그 의자, 아직 네 자리야.' WHERE id=root_id AND video_id=?", used);
        assertThat(json(get("/v2/videos/{id}", used), 200).path("practice_title").stringValue(null))
                .isEqualTo("그 의자, 아직 네 자리야.");

        assertThat(perform(delete("/v2/videos/{id}", free), bearer).getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForList("SELECT id FROM videos", UUID.class)).containsExactly(used);
        assertThat(jdbc.queryForList("SELECT video_id FROM video_transcripts", UUID.class))
                .as("받아쓰기도 함께 지운다").containsExactly(used);
        assertThat(storage.objects).as("객체는 장부가 지웠다").containsOnlyKeys(usedKey);
        assertThat(count("account_cleanup_operations")).isZero();
        assertThat(perform(delete("/v2/videos/{id}", free), bearer).getStatus()).as("두 번째 삭제").isEqualTo(404);
        assertThat(perform(delete("/v2/videos/{id}", used), "Bearer " + jwt.issueAccessToken(member()).value())
                .getStatus()).as("남의 영상").isEqualTo(404);
    }

    @Test
    @DisplayName("practice.library: 두 회차가 참조하는 영상을 \"파일만 파기\" — 회차는 그대로이고 객체·받아쓰기가 없으며 재생 주소가 없고 총량에서 빠진다. "
            + "파기된 영상은 참조가 없으면 지울 수 있다")
    void practiceLibrary_purgeFileKeepsTheRecordsAndFreesTheQuota() throws Exception {
        UUID video = seedVideo(member, VideoRules.MEMBER_QUOTA_BYTES - 500, null);
        seedPractice(member, video, 1);
        seedPractice(member, video, 2);
        seedTranscript(video);
        String key = objectKey(video);
        assertThat(json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 422))
                .as("파기 전에는 총량이 가득하다").isEqualTo(mapper.readTree("{\"detail\":\"video_quota\"}"));

        JsonNode purged = json(post("/v2/videos/{id}/purge-file", video), 200);

        assertThat(purged.path("purged_at").isNull()).isFalse();
        assertThat(purged.path("playback_url").isNull()).as("재생할 수 없다").isTrue();
        assertThat(LenientJson.intValue(purged.path("usage").path("practice_count"))).as("회차 기록은 남는다").isEqualTo(2);
        assertThat(count("practices")).isEqualTo(2);
        assertThat(count("video_transcripts")).isZero();
        assertThat(storage.objects).doesNotContainKey(key);
        assertThat(count("account_cleanup_operations")).isZero();
        assertThat(json(get("/v2/videos/{id}", video), 200).path("playback_url").isNull()).isTrue();

        JsonNode room = json(post("/v2/videos/intents").content(intentBody(UUID.randomUUID(), "video/mp4", 1_000, 9_000)), 201);
        deviceUploads(room, 1_000);
        assertThat(LenientJson.longValue(json(post("/v2/videos/intents/{id}/complete", intentId(room)), 201).path("byte_size")))
                .as("파기한 만큼 공간이 돌아온다").isEqualTo(1_000L);

        // 다시 파기해도 같은 답이고, 참조가 있으면 여전히 지울 수 없다.
        assertThat(json(post("/v2/videos/{id}/purge-file", video), 200).path("purged_at").isNull()).isFalse();
        assertThat(perform(delete("/v2/videos/{id}", video), bearer).getStatus()).isEqualTo(422);
        jdbc.update("DELETE FROM practices WHERE video_id=?", video);
        assertThat(perform(delete("/v2/videos/{id}", video), bearer).getStatus()).isEqualTo(204);
        assertThat(count("account_cleanup_operations")).as("이미 파기된 영상에는 지울 객체가 없다. 남은 하나는 새 영상의 올린 자리다").isEqualTo(1);
    }

    @Test
    @DisplayName("practice.library: 공개 챌린지 참여작이 쓰는 영상을 \"파일만 파기\" — 409 video_in_public_entry 이고 객체·받아쓰기·재생 주소가 "
            + "그대로다. 참여작을 비공개로 돌리면 파기된다")
    void practiceLibrary_purgeFileRefusesAVideoThatAPublicEntryUses() throws Exception {
        UUID video = seedVideo(member, 1_000, null);
        seedTranscript(video);
        UUID entry = seedEntry(member, video, "public");
        String key = objectKey(video);

        MockHttpServletResponse refused = perform(post("/v2/videos/{id}/purge-file", video), bearer);

        assertThat(refused.getStatus()).isEqualTo(409);
        assertThat(mapper.readTree(refused.getContentAsString()))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_in_public_entry\"}"));
        assertThat(storage.objects).containsKey(key);
        assertThat(count("video_transcripts")).isEqualTo(1);
        assertThat(json(get("/v2/videos/{id}", video), 200).path("playback_url").isNull()).as("여전히 재생된다").isFalse();

        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", entry);
        assertThat(json(post("/v2/videos/{id}/purge-file", video), 200).path("purged_at").isNull()).isFalse();
        assertThat(storage.objects).doesNotContainKey(key);
    }

    @Test
    @DisplayName("practice.library: 영상 상세 — 10분 서명 재생 주소와 만료 시각이 있고 다시 조회하면 새 만료 시각이다. 없는 영상·남의 영상은 404 video_not_found")
    void practiceLibrary_playbackUrlIsSignedAndRefreshedOnEachRead() throws Exception {
        UUID video = seedVideo(member, 2_000, null);

        JsonNode detail = json(get("/v2/videos/{id}", video), 200);

        assertThat(detail.path("playback_url").stringValue(null)).isEqualTo("https://storage.test/get/" + objectKey(video));
        assertThat(Instant.parse(detail.path("playback_expires_at").stringValue(null)))
                .isEqualTo(clock.instant().plusSeconds(VideoRules.PLAYBACK_TTL_SECONDS));

        clock.advance(Duration.ofMinutes(11));
        JsonNode again = json(get("/v2/videos/{id}", video), 200);
        assertThat(Instant.parse(again.path("playback_expires_at").stringValue(null)))
                .as("만료 뒤 재조회하면 새 시각").isEqualTo(clock.instant().plusSeconds(VideoRules.PLAYBACK_TTL_SECONDS));

        assertThat(json(get("/v2/videos/{id}", UUID.randomUUID()), 404))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_found\"}"));
        MockHttpServletResponse foreign = perform(get("/v2/videos/{id}", video),
                "Bearer " + jwt.issueAccessToken(member()).value());
        assertThat(foreign.getStatus()).as("남의 영상은 없는 것과 같다").isEqualTo(404);
    }

    @Test
    @DisplayName("account.guest·practice.library: 웹 게스트가 영상 둘을 보관하고 앱으로 옮김 — 회원의 보관함에 둘이 보이고 user_id 가 회원이며 객체는 그대로다. "
            + "옛 게스트 토큰의 보관함 요청은 403 guest_transferred")
    void practiceLibrary_videosMoveToTheMemberWithTheCode() throws Exception {
        Guest guest = consentedGuest();
        UUID first = upload(guest.bearer(), 3_000, 11_000);
        clock.advance(Duration.ofSeconds(1));
        UUID second = upload(guest.bearer(), 4_000, 12_000);
        List<String> files = List.of(objectKey(first), objectKey(second));
        assertThat(json(get("/v2/videos"), 200).path("videos")).as("이관 전 회원의 보관함은 비어 있다").isEmpty();

        transfer(guest);

        JsonNode list = json(get("/v2/videos"), 200);
        assertThat(list.path("videos")).extracting(video -> video.path("id").stringValue(null))
                .containsExactly(second.toString(), first.toString());
        assertThat(jdbc.queryForList("SELECT user_id FROM videos", UUID.class)).containsOnly(member);
        assertThat(jdbc.queryForList("SELECT user_id FROM upload_intents", UUID.class))
                .as("예약 장부도 함께 옮긴다").containsOnly(member);
        clock.advance(VideoRules.INTENT_TTL.plusMinutes(1));
        cleanup.runDue();
        assertThat(storage.objects).as("객체는 그대로고 주인만 바뀐다").containsOnlyKeys(files);
        assertThat(json(get("/v2/videos/{id}", first), 200).path("playback_url").isNull()).isFalse();

        MockHttpServletResponse stale = perform(get("/v2/videos"), guest.bearer());
        assertThat(stale.getStatus()).isEqualTo(403);
        assertThat(mapper.readTree(stale.getContentAsString())).isEqualTo(mapper.readTree("{\"detail\":\"guest_transferred\"}"));
    }

    @Test
    @DisplayName("practice.library 포스터: 마무리한 영상과 이미 있던 영상(백필) 모두 워커가 최신순으로 첫 장면 JPEG 를 만들어 영상 옆에 둔다 — "
            + "목록·상세에 10분 서명 poster_url 이 붙고, 할 일이 없으면 false")
    void practiceLibrary_posterWorkerFillsNewAndExistingVideos() throws Exception {
        UUID old = seedVideo(member, 2_000, clock.instant().minus(Duration.ofDays(30)));
        UUID fresh = upload(bearer, 1_000, 12_000);
        assertThat(json(get("/v2/videos"), 200).path("videos")).allMatch(video -> video.path("poster_url").isNull());

        assertThat(posters.runOnce()).isTrue();
        assertThat(posterKey(fresh)).as("최신 영상이 먼저다").isNotNull();
        assertThat(posterKey(old)).isNull();
        assertThat(posters.runOnce()).isTrue();
        assertThat(posters.runOnce()).as("할 일이 없다").isFalse();

        String freshKey = objectKey(fresh);
        assertThat(posterKey(fresh)).isEqualTo(freshKey.substring(0, freshKey.lastIndexOf('.')) + ".poster.jpg");
        assertThat(posterKey(old)).isEqualTo("videos/" + member + "/" + old + ".poster.jpg");
        assertThat(storage.objects).containsKeys(posterKey(fresh), posterKey(old));
        assertThat(storage.contentTypes.get(posterKey(fresh))).isEqualTo("image/jpeg");
        assertThat(frames.seeks).as("12초 영상은 0.5초, 9초 영상도 0.5초 자리").containsExactly("0.5", "0.5");

        JsonNode list = json(get("/v2/videos"), 200);
        assertThat(list.path("videos")).extracting(video -> video.path("poster_url").stringValue(null))
                .containsExactly("https://storage.test/get/" + posterKey(fresh), "https://storage.test/get/" + posterKey(old));
        assertThat(list.path("videos").get(0).path("playback_url").isNull()).as("목록에는 여전히 재생 주소가 없다").isTrue();
        assertThat(json(get("/v2/videos/{id}", old), 200).path("poster_url").stringValue(null))
                .isEqualTo("https://storage.test/get/" + posterKey(old));
    }

    @Test
    @DisplayName("practice.library 포스터: 추출이 실패해도 목록은 그대로이고 워커는 영상당 세 번까지만 시도한다. 탈퇴한 계정의 영상은 만들지 않는다")
    void practiceLibrary_posterFailuresAreBoundedAndSkipInactiveAccounts() throws Exception {
        UUID broken = seedVideo(member, 1_000, null);
        UUID gone = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status,deactivated_at) VALUES (?,'deactivated',now())", gone);
        seedVideo(gone, 1_000, null);
        frames.failing = true;

        for (int attempt = 1; attempt <= VideoRules.POSTER_MAX_ATTEMPTS; attempt++) {
            assertThat(posters.runOnce()).as("시도 %d", attempt).isTrue();
        }
        assertThat(posters.runOnce()).as("세 번 실패한 영상은 더 고르지 않는다").isFalse();

        assertThat(jdbc.queryForObject("SELECT poster_attempts FROM videos WHERE id=?", Integer.class, broken))
                .isEqualTo(VideoRules.POSTER_MAX_ATTEMPTS);
        assertThat(posterKey(broken)).isNull();
        assertThat(storage.objects.keySet()).noneMatch(key -> key.endsWith(".poster.jpg"));
        assertThat(json(get("/v2/videos"), 200).path("videos").get(0).path("poster_url").isNull()).isTrue();
        assertThat(frames.seeks).as("탈퇴한 계정의 영상은 고르지 않는다").hasSize(VideoRules.POSTER_MAX_ATTEMPTS);
    }

    @Test
    @DisplayName("practice.library 포스터: 파일만 파기 — poster_url 이 없고 포스터 객체도 지운다. 삭제 — 포스터 객체도 지운다. "
            + "탈퇴 — 영상과 함께 포스터 객체를 지운다")
    void practiceLibrary_postersLeaveWithTheirVideo() throws Exception {
        UUID purged = seedVideo(member, 1_000, null);
        UUID deleted = seedVideo(member, 1_000, null);
        while (posters.runOnce()) {
            // 둘 다 만든다.
        }
        String purgedPoster = posterKey(purged);
        String deletedPoster = posterKey(deleted);
        assertThat(storage.objects).containsKeys(purgedPoster, deletedPoster);

        JsonNode response = json(post("/v2/videos/{id}/purge-file", purged), 200);
        assertThat(response.path("poster_url").isNull()).isTrue();
        assertThat(json(get("/v2/videos/{id}", purged), 200).path("poster_url").isNull()).isTrue();
        assertThat(storage.objects).doesNotContainKeys(objectKey(purged), purgedPoster);

        assertThat(perform(delete("/v2/videos/{id}", deleted), bearer).getStatus()).isEqualTo(204);
        assertThat(storage.objects).doesNotContainKey(deletedPoster);
        assertThat(count("account_cleanup_operations")).isZero();

        UUID kept = seedVideo(member, 1_000, null);
        assertThat(posters.runOnce()).isTrue();
        String keptPoster = posterKey(kept);
        assertThat(storage.objects).containsKey(keptPoster);
        // 보관 동의가 없는 회원이다 — 탈퇴하면 영상 객체를 남기지 않는다.
        jdbc.update("DELETE FROM user_consents WHERE user_id=? AND document_id=?", member, documents.get("retention"));
        assertThat(perform(delete("/v2/me"), bearer).getStatus()).isEqualTo(200);
        assertThat(storage.objects).as("탈퇴하면 영상과 포스터가 함께 사라진다").isEmpty();
        assertThat(count("account_cleanup_operations")).isZero();
    }

    @Test
    @DisplayName("practice.library 포스터: 추출하는 사이에 파일만 파기되거나 삭제됨 — 늦게 만든 포스터를 붙이지 않고 그 객체를 장부가 지운다")
    void practiceLibrary_aPosterFinishedAfterThePurgeIsDeleted() throws Exception {
        UUID purged = seedVideo(member, 1_000, null);
        frames.during = () -> assertThat(perform(post("/v2/videos/{id}/purge-file", purged), bearer).getStatus()).isEqualTo(200);

        assertThat(posters.runOnce()).isTrue();

        assertThat(posterKey(purged)).isNull();
        assertThat(storage.objects.keySet()).noneMatch(key -> key.endsWith(".poster.jpg"));
        assertThat(count("account_cleanup_operations")).isZero();

        UUID deleted = seedVideo(member, 1_000, null);
        frames.during = () -> assertThat(perform(delete("/v2/videos/{id}", deleted), bearer).getStatus()).isEqualTo(204);

        assertThat(posters.runOnce()).isTrue();

        assertThat(storage.objects.keySet()).noneMatch(key -> key.endsWith(".poster.jpg"));
        assertThat(count("account_cleanup_operations")).isZero();
        assertThat(posters.runOnce()).isFalse();
    }

    // ---- helpers ----

    private String intentBody(UUID requestId, String contentType, long byteSize, int durationMs) {
        return "{\"request_id\":\"" + requestId + "\",\"content_type\":\"" + contentType
                + "\",\"byte_size\":" + byteSize + ",\"duration_ms\":" + durationMs + "}";
    }

    private UUID intentId(JsonNode intent) {
        return UUID.fromString(intent.path("intent_id").stringValue(null));
    }

    /** 분석({@code PracticeAnalysisStore})·코치({@code CoachVideoSource})가 내려받은 파일과 견주는 검증값. */
    private String comparedEtag(UUID videoId) {
        return jdbc.queryForObject(
                "SELECT etag FROM upload_intents WHERE video_id=? ORDER BY finalized_at DESC LIMIT 1", String.class, videoId);
    }

    /** 기기가 서명 주소로 PUT 하는 자리 — 가짜 저장소에 직접 넣는다. */
    private void deviceUploads(JsonNode intent, long byteSize) {
        storage.objects.put(uploadedKey(intent), byteSize);
    }

    private String uploadedKey(JsonNode intent) {
        return jdbc.queryForObject("SELECT object_key FROM upload_intents WHERE id=?", String.class, intentId(intent));
    }

    /** 올릴 자리 받기 · 올리기 · 마무리를 한 번에. */
    private UUID upload(String authorization, long byteSize, int durationMs) throws Exception {
        JsonNode intent = json(post("/v2/videos/intents")
                .content(intentBody(UUID.randomUUID(), "video/mp4", byteSize, durationMs)), authorization, 201);
        deviceUploads(intent, byteSize);
        return UUID.fromString(json(post("/v2/videos/intents/{id}/complete", intentId(intent)), authorization, 201)
                .path("id").stringValue(null));
    }

    /** 이미 보관된 영상 — 올리기를 거치지 않고 행과 객체만 둔다. */
    private UUID seedVideo(UUID owner, long byteSize, Instant createdAt) {
        UUID id = UUID.randomUUID();
        String key = "videos/" + owner + "/" + id + ".mp4";
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms,created_at,updated_at)
                VALUES (?,?,?,'video/mp4',?,9000,COALESCE(?,now()),COALESCE(?,now()))
                """, id, owner, key, byteSize,
                createdAt == null ? null : at(createdAt), createdAt == null ? null : at(createdAt));
        storage.objects.put(key, byteSize);
        return id;
    }

    /** 그 영상을 쓰는 회차 하나. 회차 API 는 PA2 의 것이라 행을 직접 넣는다. */
    private void seedPractice(UUID owner, UUID videoId, int ordinal) {
        UUID id = UUID.randomUUID();
        UUID root = ordinal == 1 ? id : jdbc.queryForObject(
                "SELECT root_id FROM practices WHERE video_id=? ORDER BY ordinal LIMIT 1", UUID.class, videoId);
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,
                                      blockage_kind,sub_branch)
                VALUES (?,?,?,?,?,'closed','legacy','그 외','그 외')
                """, id, owner, videoId, root, ordinal);
    }

    /** 그 영상을 쓰는 챌린지 참여작 하나. 챌린지 API 는 challenge 의 것이라 행을 직접 넣는다. */
    private UUID seedEntry(UUID owner, UUID videoId, String visibility) {
        UUID challenge = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at)
                VALUES (?,?,'창작',7,'team',?,?,now() - interval '1 day',now() + interval '6 days')
                """, challenge, "대사 " + challenge, UUID.randomUUID(), "0".repeat(64));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries(id,challenge_id,user_id,video_id,visibility,published_at,request_id,request_fingerprint)
                VALUES (?,?,?,?,?,CASE WHEN ?='public' THEN now() END,?,?)
                """, id, challenge, owner, videoId, visibility, visibility, UUID.randomUUID(), "0".repeat(64));
        return id;
    }

    /** 그 영상으로 피드백을 요청한 글 하나. 글 API 는 커뮤니티의 것이라 행을 직접 넣는다. */
    private void seedFeedbackPost(UUID owner, UUID videoId) {
        UUID post = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO community_posts(id,category_id,author_id,title,body)
                VALUES (?,(SELECT id FROM community_categories ORDER BY sort_order LIMIT 1),?,'글 제목','글 본문')
                """, post, owner);
        jdbc.update("INSERT INTO community_post_videos(id,video_id,duration_ms) VALUES (?,?,12000)", post, videoId);
    }

    private void seedTranscript(UUID videoId) {
        jdbc.update("INSERT INTO video_transcripts(id,video_id,status) VALUES (?,?,'ready')", UUID.randomUUID(), videoId);
    }

    private String posterKey(UUID videoId) {
        return jdbc.queryForObject("SELECT poster_key FROM videos WHERE id=?", String.class, videoId);
    }

    private String objectKey(UUID videoId) {
        return jdbc.queryForObject("SELECT object_key FROM videos WHERE id=?", String.class, videoId);
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        jdbc.update("INSERT INTO user_identities(id,user_id,provider,provider_uid) VALUES (?,?,'google',?)",
                UUID.randomUUID(), id, "g-" + id);
        AccountFixtures.passGate(jdbc, id);
        return id;
    }

    private record Guest(UUID id, String bearer) {
    }

    private Guest guest() throws Exception {
        var response = mvc.perform(post("/v2/auth/guest").with(request -> {
            request.setRemoteAddr("10.57." + ADDRESSES.incrementAndGet() + ".1");
            return request;
        })).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);
        JsonNode body = mapper.readTree(response.getContentAsString());
        return new Guest(UUID.fromString(body.path("user").path("id").stringValue(null)),
                "Bearer " + body.path("access_token").stringValue(null));
    }

    /** 연습의 문서 셋에 동의한 게스트. */
    private Guest consentedGuest() throws Exception {
        Guest guest = guest();
        for (String type : List.of("terms", "privacy", "ai_analysis")) {
            consent(guest, type, "terms".equals(type));
        }
        return guest;
    }

    private void consent(Guest guest, String type, boolean ageConfirmed) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("document_id", documents.get(type).toString());
        body.put("action", "granted");
        if (ageConfirmed) {
            body.put("age_confirmed", true);
        }
        var response = perform(post("/v2/consents").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)), guest.bearer());
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
    }

    private void transfer(Guest guest) throws Exception {
        var issued = perform(post("/v2/guest/transfer-code"), guest.bearer());
        assertThat(issued.getStatus()).as(issued.getContentAsString()).isEqualTo(201);
        String code = mapper.readTree(issued.getContentAsString()).path("code").stringValue(null);
        String from = address;
        var response = mvc.perform(post("/v2/guest-transfers")
                        .with(request -> {
                            request.setRemoteAddr(from);
                            return request;
                        })
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\"}"))
                .andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    }

    private Connection outsideConnection() throws Exception {
        return DriverManager.getConnection(databaseUrl,
                PostgresContainerSupport.POSTGRES.getUsername(), PostgresContainerSupport.POSTGRES.getPassword());
    }

    /** 확정이 videos 행을 넣는 문장이 문(advisory lock) 앞에서 멈추게 한다. 사용자 행은 이미 잡힌 뒤다. */
    private void holdVideoInserts() {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION hold_video_insert() RETURNS trigger AS $$
                BEGIN
                    PERFORM pg_advisory_xact_lock_shared(%d);
                    RETURN NEW;
                END
                $$ LANGUAGE plpgsql
                """.formatted(QUOTA_GATE));
        jdbc.execute("""
                CREATE TRIGGER hold_video_insert
                BEFORE INSERT ON videos
                FOR EACH ROW EXECUTE FUNCTION hold_video_insert()
                """);
    }

    private int lockWaiters() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname=current_database() AND wait_event_type='Lock'
                """, Integer.class);
    }

    private void awaitUntil(String what, int expected, IntSupplier observed) throws Exception {
        Instant deadline = Instant.now().plusSeconds(20);
        while (Instant.now().isBefore(deadline)) {
            if (observed.getAsInt() >= expected) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("timed out: " + what + " (saw " + observed.getAsInt() + " of " + expected + ")");
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request, String authorization) throws Exception {
        return mvc.perform(request.header("Authorization", authorization)).andReturn().getResponse();
    }

    private JsonNode json(MockHttpServletRequestBuilder request, int status) throws Exception {
        return json(request, bearer, status);
    }

    private JsonNode json(MockHttpServletRequestBuilder request, String authorization, int status) throws Exception {
        var response = perform(request.contentType(MediaType.APPLICATION_JSON), authorization);
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        String body = response.getContentAsString();
        return body.isEmpty() ? mapper.nullNode() : mapper.readTree(body);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private static OffsetDateTime at(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {
        @Bean
        FakeFrames fakeFrames() {
            return new FakeFrames();
        }

        @Bean
        @Primary
        PosterFrameExtractor fakePosterFrameExtractor(FakeFrames frames) {
            return new PosterFrameExtractor(frames::run);
        }
    }

    /**
     * ffmpeg 대신 JPEG 흉내를 쓰는 실행기. {@link #seeks} 에 고른 자리를 남기고, {@link #during} 은 추출하는 사이에
     * 일어나는 일(파기·삭제)을 흉내 낸다. {@link #failing} 이면 ffmpeg 가 실패한 것처럼 던진다.
     */
    static final class FakeFrames {
        final List<String> seeks = new CopyOnWriteArrayList<>();
        volatile boolean failing;
        volatile ThrowingRunnable during;

        void reset() {
            seeks.clear();
            failing = false;
            during = null;
        }

        void run(List<String> command, Duration timeout) throws Exception {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("포스터 추출은 트랜잭션 밖이다").isFalse();
            seeks.add(command.get(command.indexOf("-ss") + 1));
            if (during != null) {
                during.run();
            }
            if (failing) {
                throw new java.io.IOException("ffmpeg exited with status 1");
            }
            Files.writeString(Path.of(command.getLast()), "jpeg");
        }
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }
}
