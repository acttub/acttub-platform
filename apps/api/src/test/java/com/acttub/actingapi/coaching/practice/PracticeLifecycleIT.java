package com.acttub.actingapi.coaching.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.account.profile.DeletedPracticePurge;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.MutableClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * practice.start·practice.resume·practice.analyze(작업 상태)·practice.library(묶음)의 "검증 방법" 가운데 서버가
 * 맡는 항목을 HTTP 와 실제 Postgres 로 본다.
 *
 * <p>분석 워커는 PA3 의 것이라 여기서 돌지 않는다. 작업이 끝난 뒤의 회차 상태는 {@code ai_jobs}·{@code analyses}
 * 행을 직접 넣어 흉내 낸다 — 이 티켓이 책임지는 것은 <b>작업을 만들고 상태를 읽고 취소하는</b> 자리다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import({MutableClock.Fixture.class, FakeObjectStorage.Fixture.class})
class PracticeLifecycleIT {
    private static final AtomicInteger ADDRESSES = new AtomicInteger();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final OffsetDateTime PUBLISHED = OffsetDateTime.of(2026, 10, 1, 0, 0, 0, 0, ZoneOffset.UTC);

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
    DeletedPracticePurge deletedPractices;

    @Autowired
    PracticeVideoPurge videoPurge;

    private final Map<String, UUID> documents = new LinkedHashMap<>();
    private UUID member;
    private String bearer;
    private UUID video;

    @BeforeEach
    void setUp() {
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
        // 한국 시간 한낮으로 고정한다 — 자정 경계 시험이 날짜를 넘나들지 않게.
        clock.set(LocalDate.now(SEOUL).atTime(13, 0).atZone(SEOUL).toInstant());
        member = member();
        bearer = "Bearer " + jwt.issueAccessToken(member).value();
        video = video(member);
    }

    @Test
    @DisplayName("practice.start: 영상만 고르고 시작 — practices 1행(root_id 자기, ordinal 1, stage analyzing, "
            + "막힘 그 외/그 외, 상황·인물·목표 빈 문자열, experience_version three_layers_v1)과 ai_jobs 1행(analyze, pending)")
    void practiceStart_withOnlyAVideo() throws Exception {
        JsonNode created = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);

        assertThat(created.path("root_id").stringValue(null)).isEqualTo(created.path("id").stringValue(null));
        assertThat(LenientJson.intValue(created.path("ordinal"))).isEqualTo(1);
        assertThat(created.path("stage").stringValue(null)).isEqualTo("analyzing");
        assertThat(created.path("experience_version").stringValue(null)).isEqualTo("three_layers_v1");
        assertThat(created.path("situation").stringValue(null)).isEmpty();
        assertThat(created.path("character").stringValue(null)).isEmpty();
        assertThat(created.path("goal").stringValue(null)).isEmpty();
        assertThat(created.path("blockage_category").stringValue(null)).isEqualTo("그 외");
        assertThat(created.path("blockage_detail").stringValue(null)).isEqualTo("그 외");
        assertThat(created.path("blockage_note").isNull()).isTrue();
        assertThat(created.path("video_id").stringValue(null)).isEqualTo(video.toString());
        assertThat(created.path("analysis_status").isNull()).isTrue();
        assertThat(created.path("job").path("status").stringValue(null)).isEqualTo("pending");
        assertThat(LenientJson.intValue(created.path("job").path("attempt_count"))).isZero();
        assertThat(count("practices")).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT kind,status,target_id,user_id FROM ai_jobs"))
                .containsEntry("kind", "analyze").containsEntry("status", "pending")
                .containsEntry("target_id", UUID.fromString(created.path("id").stringValue(null)))
                .containsEntry("user_id", member);
        assertThat(count("analyses")).isZero();
    }

    @Test
    @DisplayName("practice.start: 상황과 막힘(표현 › 감정)을 적고 시작 — 저장값이 그대로이고 experience_version 은 three_layers_v1 이다"
            + "(코치가 적은 것을 받는다). 스토어에 나간 앱이 싣는 계약 헤더는 무엇이든 결과가 같다. 시작 뒤 상황을 바꾸는 API 는 없다")
    void practiceStart_writtenInputStillGetsTheNewCoach() throws Exception {
        JsonNode typed = json(post("/v2/practices")
                .content(startBody(UUID.randomUUID(), video,
                        scene("문 앞에서 돌아선다", "니나", "설득한다"), blockage("표현", "감정", "감정이 안 올라와요"))), 201);

        assertThat(typed.path("experience_version").stringValue(null)).isEqualTo("three_layers_v1");
        assertThat(typed.path("situation").stringValue(null)).isEqualTo("문 앞에서 돌아선다");
        assertThat(typed.path("character").stringValue(null)).isEqualTo("니나");
        assertThat(typed.path("goal").stringValue(null)).isEqualTo("설득한다");
        assertThat(typed.path("blockage_category").stringValue(null)).isEqualTo("표현");
        assertThat(typed.path("blockage_detail").stringValue(null)).isEqualTo("감정");
        assertThat(typed.path("blockage_note").stringValue(null)).isEqualTo("감정이 안 올라와요");

        UUID second = video(member);
        JsonNode withHeader = json(post("/v2/practices").header("X-Acttub-Contract", "three_layers_v1")
                .content(startBody(UUID.randomUUID(), second, null, null)), 201);
        assertThat(withHeader.path("experience_version").stringValue(null)).isEqualTo("three_layers_v1");

        // 저장된 값은 상세 조회에서도 같다 — 회차 속성은 시작 뒤 불변이다.
        JsonNode detail = json(get("/v2/practices/{id}", typed.path("id").stringValue(null)), 200);
        assertThat(detail.path("situation").stringValue(null)).isEqualTo("문 앞에서 돌아선다");
        assertThat(detail.path("blockage_detail").stringValue(null)).isEqualTo("감정");
    }

    @Test
    @DisplayName("practice.start: 같은 요청 id·같은 본문 두 번 — 행 하나이고 같은 회차다. 같은 id·다른 본문 — 422 request_fingerprint_mismatch. "
            + "X-Request-Id 가 본문과 다르면 422 배열")
    void practiceStart_isIdempotentPerRequestId() throws Exception {
        UUID requestId = UUID.randomUUID();
        JsonNode first = json(post("/v2/practices").header("X-Request-Id", requestId.toString())
                .content(startBody(requestId, video, null, null)), 201);
        JsonNode again = json(post("/v2/practices").header("X-Request-Id", requestId.toString())
                .content(startBody(requestId, video, null, null)), 201);

        assertThat(again.path("id").stringValue(null)).isEqualTo(first.path("id").stringValue(null));
        assertThat(count("practices")).isEqualTo(1);
        assertThat(count("ai_jobs")).isEqualTo(1);

        assertThat(json(post("/v2/practices").content(
                startBody(requestId, video, scene("다른 장면", null, null), null)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));
        assertThat(count("practices")).isEqualTo(1);

        MockHttpServletResponse mismatch = perform(post("/v2/practices")
                .header("X-Request-Id", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(startBody(UUID.randomUUID(), video, null, null)), bearer);
        assertThat(mismatch.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(mismatch.getContentAsString()).path("detail").get(0).path("loc"))
                .extracting(LenientJson::asText).containsExactly("header", "X-Request-Id");
    }

    @Test
    @DisplayName("practice.start: 없는 영상·남의 영상·파일만 파기한 영상으로 시작 — 422 video_not_ready 이고 회차·작업이 생기지 않는다. "
            + "상황 300자·막힘 서술 500자는 되고 301자·501자는 422 배열이며 막힘 조합이 어긋나도 422 배열이다")
    void practiceStart_videoMustBeUsableAndInputsBounded() throws Exception {
        UUID purged = video(member);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", purged);
        UUID foreign = video(member());

        for (UUID unusable : List.of(UUID.randomUUID(), purged, foreign)) {
            assertThat(json(post("/v2/practices").content(startBody(UUID.randomUUID(), unusable, null, null)), 422))
                    .as(unusable.toString()).isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
        }
        assertThat(count("practices")).isZero();
        assertThat(count("ai_jobs")).isZero();

        assertThat(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video,
                scene("가".repeat(PracticeRules.SCENE_MAX_CHARS), null, null),
                blockage("그 외", "그 외", "나".repeat(PracticeRules.BLOCKAGE_NOTE_MAX_CHARS)))), 201)
                .path("situation").stringValue(null)).hasSize(PracticeRules.SCENE_MAX_CHARS);

        List<String> malformed = List.of(
                startBody(UUID.randomUUID(), video, scene("가".repeat(PracticeRules.SCENE_MAX_CHARS + 1), null, null), null),
                startBody(UUID.randomUUID(), video, null,
                        blockage("그 외", "그 외", "나".repeat(PracticeRules.BLOCKAGE_NOTE_MAX_CHARS + 1))),
                startBody(UUID.randomUUID(), video, null, blockage("분석", "감정", null)),
                startBody(UUID.randomUUID(), video, null, blockage("연기", null, null)),
                "{\"request_id\":\"" + UUID.randomUUID() + "\"}",
                "{}");
        for (String body : malformed) {
            MockHttpServletResponse rejected = perform(
                    post("/v2/practices").contentType(MediaType.APPLICATION_JSON).content(body), bearer);
            assertThat(rejected.getStatus()).as(body).isEqualTo(422);
            assertThat(mapper.readTree(rejected.getContentAsString()).path("detail").isArray()).as(body).isTrue();
        }
        assertThat(count("practices")).as("거절된 요청은 아무것도 남기지 않는다").isEqualTo(1);
    }

    @Test
    @DisplayName("account.guest·practice.start: 게스트의 하루 네 번째 시작 — 429 guest_daily_analysis_limit 이고 회차·작업이 생기지 않는다. "
            + "한국 시간 자정이 지나면 다시 된다")
    void practiceStart_guestsGetThreeAnalysesPerKoreanDay() throws Exception {
        Guest guest = consentedGuest();
        for (int attempt = 1; attempt <= PracticeRules.GUEST_DAILY_ANALYSES; attempt++) {
            UUID guestVideo = video(guest.id());
            json(post("/v2/practices").content(startBody(UUID.randomUUID(), guestVideo, null, null)), guest.bearer(), 201);
        }
        UUID fourth = video(guest.id());

        assertThat(json(post("/v2/practices").content(startBody(UUID.randomUUID(), fourth, null, null)), guest.bearer(), 429))
                .isEqualTo(mapper.readTree("{\"detail\":\"guest_daily_analysis_limit\"}"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practices WHERE user_id=?", Integer.class, guest.id()))
                .isEqualTo(PracticeRules.GUEST_DAILY_ANALYSES);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE user_id=?", Integer.class, guest.id()))
                .isEqualTo(PracticeRules.GUEST_DAILY_ANALYSES);

        assertThat(json(post("/v2/practices").content(talkBody()), guest.bearer(), 429))
                .as("영상 없이 시작하는 대화도 같은 한도다")
                .isEqualTo(mapper.readTree("{\"detail\":\"guest_daily_analysis_limit\"}"));

        clock.set(LocalDate.now(SEOUL).plusDays(1).atTime(0, 30).atZone(SEOUL).toInstant());

        assertThat(LenientJson.intValue(json(post("/v2/practices").content(startBody(UUID.randomUUID(), fourth, null, null)), guest.bearer(), 201)
                .path("ordinal"))).as("자정을 넘기면 다시 된다").isEqualTo(1);
        assertThat(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("stage").stringValue(null)).as("회원에게는 한도가 없다").isEqualTo("analyzing");
    }

    @Test
    @DisplayName("account.guest·practice.start: 게스트가 영상 없이 시작한 대화도 하루 한도를 쓴다 — 한도만큼 시작하면 대화도 분석도 "
            + "429 guest_daily_analysis_limit 이다. 회원은 그대로 된다")
    void practiceStart_guestTalksCountTowardTheDailyLimit() throws Exception {
        Guest guest = consentedGuest();
        for (int attempt = 1; attempt <= PracticeRules.GUEST_DAILY_ANALYSES; attempt++) {
            json(post("/v2/practices").content(talkBody()), guest.bearer(), 201);
        }

        for (String body : List.of(talkBody(), startBody(UUID.randomUUID(), video(guest.id()), null, null))) {
            assertThat(json(post("/v2/practices").content(body), guest.bearer(), 429))
                    .isEqualTo(mapper.readTree("{\"detail\":\"guest_daily_analysis_limit\"}"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practices WHERE user_id=?", Integer.class, guest.id()))
                .isEqualTo(PracticeRules.GUEST_DAILY_ANALYSES);
        for (int attempt = 0; attempt <= PracticeRules.GUEST_DAILY_ANALYSES; attempt++) {
            json(post("/v2/practices").content(talkBody()), 201);
        }
    }

    private static String talkBody() {
        return "{\"request_id\":\"" + UUID.randomUUID() + "\",\"session_purpose\":\"concern\"}";
    }

    @Test
    @DisplayName("practice.resume: 1차가 closed 인 묶음에서 이어하기 — ordinal 2 행이고 root_id·video_id 가 1차와 같으며 ai_jobs 가 하나 는다. "
            + "새 영상으로 이어하기 — ordinal 3 이고 video_id 가 새 영상이다. 숨긴 묶음에서도 되고 묶음은 숨김 그대로다")
    void practiceResume_continuesTheGroupWithTheNextOrdinal() throws Exception {
        JsonNode first = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID firstId = UUID.fromString(first.path("id").stringValue(null));
        close(firstId);

        JsonNode second = json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(UUID.randomUUID(), null, scene("다시 찍는다", null, null), null)), 201);

        assertThat(LenientJson.intValue(second.path("ordinal"))).isEqualTo(2);
        assertThat(second.path("root_id").stringValue(null)).isEqualTo(firstId.toString());
        assertThat(second.path("video_id").stringValue(null)).as("같은 영상을 그대로 쓴다").isEqualTo(video.toString());
        assertThat(second.path("situation").stringValue(null)).isEqualTo("다시 찍는다");
        assertThat(count("ai_jobs")).isEqualTo(2);
        assertThat(count("video_transcripts")).as("받아쓰기는 늘지 않는다").isZero();

        json(patch("/v2/practices/{id}/group", firstId).content("{\"hidden\":true}"), 200);
        close(UUID.fromString(second.path("id").stringValue(null)));
        UUID fresh = video(member);
        JsonNode third = json(post("/v2/practices/{id}/continue", second.path("id").stringValue(null))
                .content(continueBody(UUID.randomUUID(), fresh, null, null)), 201);

        assertThat(LenientJson.intValue(third.path("ordinal"))).isEqualTo(3);
        assertThat(third.path("root_id").stringValue(null)).isEqualTo(firstId.toString());
        assertThat(third.path("video_id").stringValue(null)).isEqualTo(fresh.toString());
        assertThat(jdbc.queryForObject("SELECT hidden_at FROM practices WHERE id=?", OffsetDateTime.class, firstId))
                .as("묶음은 숨김 그대로").isNotNull();
    }

    @Test
    @DisplayName("practice.resume: 1차가 진행 중인 채 이어하기 — 409 practice_in_progress 이고 본문은 코드 하나다. 묶음 조회의 "
            + "in_progress_practice_id 로 그 회차에 복귀한다. 파일만 파기한 영상의 회차에서 같은 영상으로 이어하기 — 422 video_not_ready, 새 영상은 된다")
    void practiceResume_refusesWhileSomethingIsStillOpen() throws Exception {
        JsonNode first = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID firstId = UUID.fromString(first.path("id").stringValue(null));

        assertThat(json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 409))
                .isEqualTo(mapper.readTree("{\"detail\":\"practice_in_progress\"}"));
        assertThat(count("practices")).isEqualTo(1);

        JsonNode groups = json(get("/v2/practices"), 200).path("groups");
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).path("in_progress_practice_id").stringValue(null)).isEqualTo(firstId.toString());
        assertThat(LenientJson.intValue(groups.get(0).path("ordinal_count"))).isEqualTo(1);

        close(firstId);
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", video);

        assertThat(json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
        UUID fresh = video(member);
        assertThat(LenientJson.intValue(json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(UUID.randomUUID(), fresh, null, null)), 201)
                .path("ordinal"))).as("새 영상으로는 된다").isEqualTo(2);
    }

    @Test
    @DisplayName("practice.resume: 서로 다른 요청 id 로 동시에 이어하기 둘 — ordinal 2 는 하나만 생기고 다른 요청은 409 다. 같은 요청 id 둘 — 같은 회차")
    void practiceResume_concurrentContinuesYieldOneOrdinal() throws Exception {
        JsonNode first = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID firstId = UUID.fromString(first.path("id").stringValue(null));
        close(firstId);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Integer> statuses;
        try {
            Future<Integer> one = pool.submit(() -> perform(post("/v2/practices/{id}/continue", firstId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(continueBody(UUID.randomUUID(), null, null, null)), bearer).getStatus());
            Future<Integer> two = pool.submit(() -> perform(post("/v2/practices/{id}/continue", firstId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(continueBody(UUID.randomUUID(), null, null, null)), bearer).getStatus());
            statuses = List.of(one.get(), two.get());
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses).as("묶음 잠금이 둘을 줄 세운다").containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForList("SELECT ordinal FROM practices WHERE root_id=? ORDER BY ordinal", Integer.class, firstId))
                .containsExactly(1, 2);

        UUID requestId = UUID.randomUUID();
        UUID openId = jdbc.queryForObject(
                "SELECT id FROM practices WHERE root_id=? AND ordinal=2", UUID.class, firstId);
        close(openId);
        JsonNode third = json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(requestId, null, null, null)), 201);
        JsonNode replayed = json(post("/v2/practices/{id}/continue", firstId)
                .content(continueBody(requestId, null, null, null)), 201);
        assertThat(replayed.path("id").stringValue(null)).isEqualTo(third.path("id").stringValue(null));
        assertThat(count("practices")).isEqualTo(3);
    }

    @Test
    @DisplayName("practice.analyze: 상태 폴링 — pending 에서 running 을 거쳐 성공하면 stage 가 conversing 이고 analysis_status 가 ready 다. "
            + "\"그만두기\" — 작업이 failed/cancelled 이고 lease 가 없으며 회차는 closed 다. 이미 끝난 분석의 취소는 409")
    void practiceAnalyze_statusFollowsTheJobAndCancelClosesIt() throws Exception {
        JsonNode created = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID practiceId = UUID.fromString(created.path("id").stringValue(null));

        assertThat(json(get("/v2/practices/{id}/status", practiceId), 200).path("job").path("status").stringValue(null))
                .isEqualTo("pending");
        jdbc.update("UPDATE ai_jobs SET status='running',lease_token=?,lease_expires_at=now()+interval '10 minutes' "
                + "WHERE target_id=?", UUID.randomUUID(), practiceId);
        assertThat(json(get("/v2/practices/{id}/status", practiceId), 200).path("job").path("status").stringValue(null))
                .isEqualTo("running");

        // 워커가 끝낸 자리(PA3)를 흉내 낸다 — 작업 성공과 관찰 기록 저장, 그리고 회차의 stage 전이.
        jdbc.update("UPDATE ai_jobs SET status='succeeded',lease_token=NULL,lease_expires_at=NULL WHERE target_id=?", practiceId);
        jdbc.update("""
                INSERT INTO analyses(id,practice_id,format,status,model,record,completed_at)
                VALUES (?,?,'video_record_v1','ready','test-model',CAST('{}' AS jsonb),now())
                """, UUID.randomUUID(), practiceId);
        jdbc.update("UPDATE practices SET stage='conversing' WHERE id=?", practiceId);

        JsonNode done = json(get("/v2/practices/{id}/status", practiceId), 200);
        assertThat(done.path("stage").stringValue(null)).isEqualTo("conversing");
        assertThat(done.path("analysis_status").stringValue(null)).isEqualTo("ready");
        assertThat(done.path("job").path("status").stringValue(null)).isEqualTo("succeeded");
        assertThat(json(post("/v2/practices/{id}/cancel", practiceId), 409))
                .as("이미 끝난 분석").isEqualTo(mapper.readTree("{\"detail\":\"analysis_already_finished\"}"));

        UUID second = video(member);
        UUID running = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), second, null, null)), 201)
                .path("id").stringValue(null));
        jdbc.update("UPDATE ai_jobs SET status='running',lease_token=?,lease_expires_at=now()+interval '10 minutes' "
                + "WHERE target_id=?", UUID.randomUUID(), running);

        JsonNode cancelled = json(post("/v2/practices/{id}/cancel", running), 200);

        assertThat(cancelled.path("stage").stringValue(null)).isEqualTo("closed");
        assertThat(cancelled.path("close_reason").stringValue(null)).isEqualTo("cancelled");
        assertThat(cancelled.path("job").path("status").stringValue(null)).isEqualTo("failed");
        assertThat(cancelled.path("job").path("failure_reason").stringValue(null)).isEqualTo("cancelled");
        assertThat(jdbc.queryForMap("SELECT lease_token,lease_expires_at FROM ai_jobs WHERE target_id=?", running))
                .as("늦은 완료와 재큐를 막는다").containsEntry("lease_token", null).containsEntry("lease_expires_at", null);
    }

    @Test
    @DisplayName("practice.analyze: 분석이 최종 실패해 닫힌 회차를 다시 시도 — 새 ai_jobs 가 생기고 stage 가 analyzing 으로 돌아간다. "
            + "아직 실패하지 않은 회차 — 409 analysis_not_failed. 묶음에 다른 진행 중 회차가 있으면 409 practice_in_progress")
    void practiceAnalyze_retryNeedsAFailedPracticeAndAnIdleGroup() throws Exception {
        JsonNode created = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID practiceId = UUID.fromString(created.path("id").stringValue(null));

        assertThat(json(post("/v2/practices/{id}/analyze", practiceId)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 409))
                .isEqualTo(mapper.readTree("{\"detail\":\"analysis_not_failed\"}"));

        jdbc.update("UPDATE ai_jobs SET status='failed',failure_reason='timeout' WHERE target_id=?", practiceId);
        jdbc.update("UPDATE practices SET stage='closed',close_reason='analysis_failed' WHERE id=?", practiceId);
        UUID retryRequest = UUID.randomUUID();

        JsonNode retried = json(post("/v2/practices/{id}/analyze", practiceId)
                .content("{\"request_id\":\"" + retryRequest + "\"}"), 201);

        assertThat(retried.path("stage").stringValue(null)).isEqualTo("analyzing");
        assertThat(retried.path("close_reason").isNull()).isTrue();
        assertThat(retried.path("job").path("status").stringValue(null)).isEqualTo("pending");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE target_id=?", Integer.class, practiceId))
                .isEqualTo(2);
        assertThat(json(post("/v2/practices/{id}/analyze", practiceId)
                .content("{\"request_id\":\"" + retryRequest + "\"}"), 201).path("id").stringValue(null))
                .as("같은 요청 id 재전송").isEqualTo(retried.path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE target_id=?", Integer.class, practiceId))
                .isEqualTo(2);

        // 같은 묶음의 다음 회차가 열려 있으면 앞 회차를 다시 돌리지 않는다.
        close(practiceId);
        UUID next = UUID.fromString(json(post("/v2/practices/{id}/continue", practiceId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201).path("id").stringValue(null));
        jdbc.update("UPDATE ai_jobs SET status='failed',failure_reason='timeout' WHERE target_id=?", practiceId);
        jdbc.update("UPDATE practices SET close_reason='analysis_failed' WHERE id=?", practiceId);
        assertThat(json(post("/v2/practices/{id}/analyze", practiceId)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 409))
                .isEqualTo(mapper.readTree("{\"detail\":\"practice_in_progress\"}"));
        assertThat(next).isNotNull();
    }

    @Test
    @DisplayName("practice.analyze: 다시 시도는 분석이 닫은 회차(analysis_failed)와 그만둔 회차(cancelled)만 받는다 — 대화가 닫혀 끝난 "
            + "회차(conversation_closed)는 409 analysis_not_failed 이고 아무것도 바뀌지 않는다")
    void practiceAnalyze_retryRefusesAPracticeWhoseConversationClosed() throws Exception {
        UUID finished = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));
        jdbc.update("UPDATE ai_jobs SET status='succeeded' WHERE target_id=?", finished);
        jdbc.update("UPDATE practices SET stage='closed',close_reason='conversation_closed' WHERE id=?", finished);

        assertThat(json(post("/v2/practices/{id}/analyze", finished)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 409))
                .isEqualTo(mapper.readTree("{\"detail\":\"analysis_not_failed\"}"));
        assertThat(jdbc.queryForMap("SELECT stage,close_reason FROM practices WHERE id=?", finished))
                .containsEntry("stage", "closed").containsEntry("close_reason", "conversation_closed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_jobs WHERE target_id=?", Integer.class, finished)).isEqualTo(1);

        // 웹은 「그만두기」 뒤 다시 분석을 부른다 — 그만둔 회차는 그대로 받는다.
        jdbc.update("UPDATE practices SET close_reason='cancelled' WHERE id=?", finished);
        assertThat(json(post("/v2/practices/{id}/analyze", finished)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 201).path("stage").stringValue(null))
                .isEqualTo("analyzing");
    }

    @Test
    @DisplayName("practice.library: 묶음 목록 — 회차 요약·즐겨찾기·제목이 오고 숨기면 목록에서 사라지며 노트·대화 행은 그대로다. "
            + "필터 favorite·recent30 이 맞고 모르는 필터는 422 배열. 없는 묶음·남의 묶음은 404 practice_not_found")
    void practiceLibrary_groupsCarryTheirPracticesAndAttributes() throws Exception {
        JsonNode first = json(post("/v2/practices").content(
                startBody(UUID.randomUUID(), video, scene("문 앞", null, null), null)), 201);
        UUID rootId = UUID.fromString(first.path("id").stringValue(null));
        close(rootId);
        // 묶음은 최근 순이라 두 묶음의 시각이 같으면 순서가 id 에 달린다 — 한 칸 벌려 순서를 못 박는다.
        clock.advance(java.time.Duration.ofMinutes(1));
        UUID otherVideo = video(member);
        UUID otherRoot = UUID.fromString(json(post("/v2/practices").content(
                startBody(UUID.randomUUID(), otherVideo, null, null)), 201).path("id").stringValue(null));

        JsonNode groups = json(get("/v2/practices"), 200).path("groups");
        assertThat(groups).hasSize(2);
        assertThat(groups.get(0).path("root_id").stringValue(null)).as("최근 묶음이 먼저다").isEqualTo(otherRoot.toString());
        JsonNode group = groups.get(1);
        assertThat(group.path("root_id").stringValue(null)).isEqualTo(rootId.toString());
        assertThat(group.path("practices")).hasSize(1);
        assertThat(group.path("practices").get(0).path("situation").stringValue(null)).isEqualTo("문 앞");
        assertThat(LenientJson.intValue(group.path("practices").get(0).path("conversation_count"))).isZero();
        assertThat(group.path("practices").get(0).path("note_title").isNull()).isTrue();
        assertThat(group.path("title").isNull()).as("제목은 화면이 대체 규칙으로 채운다").isTrue();
        assertThat(group.path("favorite").booleanValue(false)).isFalse();
        assertThat(group.path("in_progress_practice_id").isNull()).isTrue();
        assertThat(group.path("last_conversation_at").isNull()).isTrue();
        assertThat(group.path("tags")).isEmpty();

        JsonNode marked = json(patch("/v2/practices/{id}/group", rootId)
                .content("{\"favorite\":true,\"title\":\"갈매기 1장\"}"), 200);
        assertThat(marked.path("favorite").booleanValue(false)).isTrue();
        assertThat(marked.path("title").stringValue(null)).isEqualTo("갈매기 1장");
        assertThat(json(get("/v2/practices?filter=favorite"), 200).path("groups"))
                .extracting(g -> g.path("root_id").stringValue(null)).containsExactly(rootId.toString());

        json(patch("/v2/practices/{id}/group", rootId).content("{\"hidden\":true}"), 200);
        assertThat(json(get("/v2/practices"), 200).path("groups"))
                .extracting(g -> g.path("root_id").stringValue(null)).as("숨긴 묶음은 목록에서 빠진다")
                .containsExactly(otherRoot.toString());
        assertThat(json(get("/v2/practices?filter=favorite"), 200).path("groups")).isEmpty();
        assertThat(json(get("/v2/practices?filter=recent30"), 200).path("groups"))
                .extracting(g -> g.path("root_id").stringValue(null)).containsExactly(otherRoot.toString());
        String hidden = "/v2/practices?filter=hidden";
        assertThat(json(get(hidden), 200).path("groups")).containsExactly(json(get("/v2/practices/{id}/group", rootId), 200));
        assertThat(json(get(hidden), "Bearer " + jwt.issueAccessToken(member()).value(), 200).path("groups")).isEmpty();
        json(patch("/v2/practices/{id}/group", otherRoot).content("{\"hidden\":true}"), 200);
        assertThat(json(get(hidden), 200).path("groups")).extracting(g -> g.path("root_id").stringValue(null))
                .containsExactly(otherRoot.toString(), rootId.toString());
        json(patch("/v2/practices/{id}/group", otherRoot).content("{\"hidden\":false}"), 200);
        assertThat(count("practices")).as("행은 그대로다").isEqualTo(2);
        assertThat(json(patch("/v2/practices/{id}/group", rootId).content("{\"hidden\":false}"), 200)
                .path("hidden_at").isNull()).isTrue();

        assertThat(json(get(hidden), 200).path("groups")).isEmpty();
        assertThat(json(get("/v2/practices?filter=all"), 200).path("groups")).hasSize(2);
        jdbc.update("UPDATE practices SET created_at=now() - interval '40 days' WHERE id=?", rootId);
        assertThat(json(get("/v2/practices?filter=recent30"), 200).path("groups"))
                .extracting(g -> g.path("root_id").stringValue(null)).containsExactly(otherRoot.toString());

        MockHttpServletResponse unknown = perform(get("/v2/practices?filter=weekly"), bearer);
        assertThat(unknown.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(unknown.getContentAsString()).path("detail").isArray()).isTrue();
        assertThat(json(get("/v2/practices/{id}", UUID.randomUUID()), 404))
                .isEqualTo(mapper.readTree("{\"detail\":\"practice_not_found\"}"));
        assertThat(perform(patch("/v2/practices/{id}/group", rootId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"favorite\":true}"), "Bearer " + jwt.issueAccessToken(member()).value())
                .getStatus()).as("남의 묶음").isEqualTo(404);
    }

    @Test
    @DisplayName("practice.start: 제목을 적고 시작 — 앞뒤 공백을 떼고 묶음 제목(첫 행)이 된다. 공백뿐인 제목은 없는 것이다. "
            + "200자는 되고 201자는 422 배열이다. 같은 요청 id·같은 제목은 같은 회차, 다른 제목은 422 request_fingerprint_mismatch. "
            + "이어하기는 제목을 받지 않고(422 배열) 묶음 제목을 바꾸지 않는다")
    void practiceStart_titleBecomesTheGroupTitle() throws Exception {
        UUID requestId = UUID.randomUUID();
        JsonNode titled = json(post("/v2/practices")
                .content(startBody(requestId, video, null, null, "  갈매기 1장  ")), 201);
        UUID rootId = UUID.fromString(titled.path("id").stringValue(null));

        assertThat(jdbc.queryForObject("SELECT title FROM practices WHERE id=?", String.class, rootId))
                .isEqualTo("갈매기 1장");
        assertThat(json(get("/v2/practices"), 200).path("groups").get(0).path("title").stringValue(null))
                .isEqualTo("갈매기 1장");

        assertThat(json(post("/v2/practices")
                .content(startBody(requestId, video, null, null, "  갈매기 1장  ")), 201).path("id").stringValue(null))
                .as("같은 요청 id·같은 제목 재전송").isEqualTo(rootId.toString());
        assertThat(json(post("/v2/practices").content(startBody(requestId, video, null, null, "다른 제목")), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));
        assertThat(json(post("/v2/practices").content(startBody(requestId, video, null, null, null)), 422))
                .as("제목을 빼도 다른 본문이다")
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));

        UUID blankVideo = video(member);
        UUID blank = UUID.fromString(json(post("/v2/practices")
                .content(startBody(UUID.randomUUID(), blankVideo, null, null, "   ")), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT title FROM practices WHERE id=?", String.class, blank))
                .as("공백뿐인 제목은 없는 것이다").isNull();

        UUID longVideo = video(member);
        UUID longest = UUID.fromString(json(post("/v2/practices").content(
                startBody(UUID.randomUUID(), longVideo, null, null, "가".repeat(200))), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT title FROM practices WHERE id=?", String.class, longest)).hasSize(200);
        int before = count("practices");
        MockHttpServletResponse tooLong = perform(post("/v2/practices").contentType(MediaType.APPLICATION_JSON)
                .content(startBody(UUID.randomUUID(), video(member), null, null, "가".repeat(201))), bearer);
        assertThat(tooLong.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(tooLong.getContentAsString()).path("detail").get(0).path("loc"))
                .extracting(LenientJson::asText).containsExactly("body", "title");
        assertThat(count("practices")).isEqualTo(before);

        close(rootId);
        MockHttpServletResponse titledContinue = perform(post("/v2/practices/{id}/continue", rootId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\",\"title\":\"바꾼 제목\"}"), bearer);
        assertThat(titledContinue.getStatus()).as("이어하기는 제목을 받지 않는다").isEqualTo(422);
        JsonNode second = json(post("/v2/practices/{id}/continue", rootId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201);
        assertThat(LenientJson.intValue(second.path("ordinal"))).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT title FROM practices WHERE id=?", String.class, rootId))
                .as("이어하기는 묶음 제목을 바꾸지 않는다").isEqualTo("갈매기 1장");
        assertThat(jdbc.queryForObject("SELECT title FROM practices WHERE id=?", String.class,
                UUID.fromString(second.path("id").stringValue(null)))).isNull();
        assertThat(json(get("/v2/practices"), 200).path("groups"))
                .filteredOn(g -> g.path("root_id").stringValue(null).equals(rootId.toString()))
                .extracting(g -> g.path("title").stringValue(null)).containsExactly("갈매기 1장");
    }

    @Test
    @DisplayName("대표 영상은 마지막 회차 기준이다. 앞 영상의 파기와 구분하고 목록·상세·수정에 같은 파기 시각을 준다")
    void practiceLibrary_groupShowsLastVideosPurgeTime() throws Exception {
        UUID root = start(startBody(UUID.randomUUID(), video, null, null));
        close(root);
        UUID last = video(member);
        json(post("/v2/practices/{id}/continue", root).content(continueBody(UUID.randomUUID(), last, null, null)), 201);
        json(post("/v2/videos/{id}/purge-file", video), 200);
        JsonNode before = json(get("/v2/practices"), 200).at("/groups/0");
        assertThat(before.path("video_purged_at").isNull()).isTrue();
        assertThat(before.path("next_take").isNull()).isTrue();
        clock.advance(java.time.Duration.ofSeconds(1));
        JsonNode purged = json(post("/v2/videos/{id}/purge-file", last), 200).path("purged_at");
        assertThat(purged.isString()).isTrue();
        assertThat(json(get("/v2/practices"), 200).at("/groups/0/video_purged_at")).isEqualTo(purged);
        assertThat(json(get("/v2/practices/{id}/group", root), 200).path("video_purged_at")).isEqualTo(purged);
        assertThat(json(patch("/v2/practices/{id}/group", root).content("{\"hidden\":true}"), 200)
                .path("video_purged_at")).isEqualTo(purged);
        assertThat(json(get("/v2/practices?filter=hidden"), 200).at("/groups/0/video_purged_at")).isEqualTo(purged);
    }

    @Test
    @DisplayName("practice.library: 회차마다 그 영상의 포스터 poster_url — 포스터가 아직 없으면 null, 있으면 10분 서명 주소이고 "
            + "목록·묶음·상세·시작 응답이 같다. 파일만 파기한 영상은 키가 남아도 null")
    void practiceLibrary_practicesCarryTheirVideoPoster() throws Exception {
        JsonNode created = json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);
        UUID practiceId = UUID.fromString(created.path("id").stringValue(null));
        assertThat(created.has("poster_url")).isTrue();
        assertThat(created.path("poster_url").isNull()).as("포스터는 워커가 뒤에 만든다").isTrue();
        assertThat(json(get("/v2/practices"), 200).path("groups").get(0).path("practices").get(0)
                .path("poster_url").isNull()).isTrue();

        String posterKey = "videos/" + member + "/" + video + ".poster.jpg";
        jdbc.update("UPDATE videos SET poster_key=? WHERE id=?", posterKey, video);
        String signed = "https://storage.test/get/" + posterKey;

        assertThat(json(get("/v2/practices"), 200).path("groups").get(0).path("practices").get(0)
                .path("poster_url").stringValue(null)).isEqualTo(signed);
        assertThat(json(get("/v2/practices/{id}", practiceId), 200).path("poster_url").stringValue(null)).isEqualTo(signed);
        assertThat(json(patch("/v2/practices/{id}/group", practiceId).content("{\"favorite\":true}"), 200)
                .path("practices").get(0).path("poster_url").stringValue(null)).isEqualTo(signed);
        close(practiceId);
        assertThat(json(post("/v2/practices/{id}/continue", practiceId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201).path("poster_url").stringValue(null))
                .as("같은 영상으로 이어하면 같은 포스터").isEqualTo(signed);

        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", video);
        assertThat(json(get("/v2/practices/{id}", practiceId), 200).path("poster_url").isNull())
                .as("파기한 영상은 포스터 객체도 없다").isTrue();
        assertThat(json(get("/v2/practices"), 200).path("groups").get(0).path("practices"))
                .allMatch(practice -> practice.path("poster_url").isNull());
    }

    @Test
    @DisplayName("practice.start: 세션 목적을 고르고 시작 — 저장되고 응답에 실린다. 같은 요청 id·같은 목적은 같은 회차, "
            + "다른 목적·목적을 뺀 본문은 422 request_fingerprint_mismatch. 모르는 값은 422 배열. 목적 없이 시작하면 null 이고, "
            + "이어하기는 묶음 첫 회차의 목적을 물려받는다 (SOMA-719)")
    void practiceStart_sessionPurposeIsStoredAndInherited() throws Exception {
        UUID requestId = UUID.randomUUID();
        String body = startBody(requestId, video, null, null).replace("}", ",\"session_purpose\":\"stuck\"}");
        JsonNode started = json(post("/v2/practices").content(body), 201);
        UUID rootId = UUID.fromString(started.path("id").stringValue(null));
        assertThat(started.path("session_purpose").stringValue(null)).isEqualTo("stuck");
        assertThat(jdbc.queryForObject("SELECT session_purpose FROM practices WHERE id=?", String.class, rootId))
                .isEqualTo("stuck");
        assertThat(json(post("/v2/practices").content(body), 201).path("id").stringValue(null))
                .as("같은 요청 id·같은 목적 재전송").isEqualTo(rootId.toString());
        assertThat(json(post("/v2/practices").content(body.replace("stuck", "character")), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));
        assertThat(json(post("/v2/practices").content(startBody(requestId, video, null, null)), 422))
                .as("목적을 빼도 다른 본문이다")
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));

        int before = count("practices");
        MockHttpServletResponse unknown = perform(post("/v2/practices").contentType(MediaType.APPLICATION_JSON)
                .content(startBody(UUID.randomUUID(), video(member), null, null)
                        .replace("}", ",\"session_purpose\":\"worry\"}")), bearer);
        assertThat(unknown.getStatus()).isEqualTo(422);
        assertThat(mapper.readTree(unknown.getContentAsString()).path("detail").get(0).path("loc"))
                .extracting(LenientJson::asText).containsExactly("body", "session_purpose");
        assertThat(count("practices")).isEqualTo(before);

        UUID plain = UUID.fromString(json(post("/v2/practices")
                .content(startBody(UUID.randomUUID(), video(member), null, null)), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT session_purpose FROM practices WHERE id=?", String.class, plain))
                .as("목적 없이 시작하면 지금 코치 그대로").isNull();

        close(rootId);
        JsonNode second = json(post("/v2/practices/{id}/continue", rootId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201);
        assertThat(second.path("session_purpose").stringValue(null)).as("이어하기는 묶음 첫 회차의 목적을 물려받는다").isEqualTo("stuck");
    }

    @Test
    @DisplayName("practice.start: 얼굴 가리기 — face_mosaic true 로 시작하면 회차에 남고 같은 요청 id 재전송은 같은 회차, 빼면 다른 본문이다. "
            + "false·생략은 끔이고, 이어하기에서 빼면 이어받을 회차의 값, 보내면 그 값이다")
    void practiceStart_faceMosaicIsStoredAndInherited() throws Exception {
        UUID requestId = UUID.randomUUID();
        String body = startBody(requestId, video, null, null).replace("}", ",\"face_mosaic\":true}");
        UUID rootId = UUID.fromString(json(post("/v2/practices").content(body), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT face_mosaic FROM practices WHERE id=?", Boolean.class, rootId)).isTrue();
        assertThat(json(post("/v2/practices").content(body), 201).path("id").stringValue(null))
                .as("같은 요청 id·같은 본문 재전송").isEqualTo(rootId.toString());
        assertThat(json(post("/v2/practices").content(startBody(requestId, video, null, null)), 422))
                .as("얼굴 가리기를 빼면 다른 본문이다")
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));

        UUID off = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video(member), null, null)
                .replace("}", ",\"face_mosaic\":false}")), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT face_mosaic FROM practices WHERE id=?", Boolean.class, off)).isFalse();

        close(rootId);
        UUID second = UUID.fromString(json(post("/v2/practices/{id}/continue", rootId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201).path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT face_mosaic FROM practices WHERE id=?", Boolean.class, second))
                .as("이어하기에서 빼면 이어받을 회차의 값").isTrue();
        close(second);
        UUID third = UUID.fromString(json(post("/v2/practices/{id}/continue", second)
                .content(continueBody(UUID.randomUUID(), null, null, null).replace("}", ",\"face_mosaic\":false}")), 201)
                .path("id").stringValue(null));
        assertThat(jdbc.queryForObject("SELECT face_mosaic FROM practices WHERE id=?", Boolean.class, third)).isFalse();
    }

    @Test
    @DisplayName("practice.start: 영상 없이 말로 — video_id 없이 stuck·character·concern 으로 시작하면 분석 작업 없이 conversing 회차가 "
            + "생기고(three_layers_v1), 같은 요청 id 재전송은 같은 회차다. 영상 없이 목적을 빼거나 evaluate 면 422 배열 (SOMA-745)")
    void practiceStart_withoutVideoOpensTheConversationStage() throws Exception {
        UUID requestId = UUID.randomUUID();
        String body = "{\"request_id\":\"" + requestId + "\",\"session_purpose\":\"concern\"}";
        int jobs = count("ai_jobs");

        JsonNode started = json(post("/v2/practices").content(body), 201);

        UUID id = UUID.fromString(started.path("id").stringValue(null));
        assertThat(started.path("video_id").isNull()).isTrue();
        assertThat(started.path("stage").stringValue(null)).isEqualTo("conversing");
        assertThat(started.path("session_purpose").stringValue(null)).isEqualTo("concern");
        assertThat(started.path("experience_version").stringValue(null)).isEqualTo("three_layers_v1");
        assertThat(started.path("job").isNull()).isTrue();
        assertThat(count("ai_jobs")).as("분석 작업을 만들지 않는다").isEqualTo(jobs);
        assertThat(jdbc.queryForObject("SELECT video_id FROM practices WHERE id=?", UUID.class, id)).isNull();
        assertThat(json(post("/v2/practices").content(body), 201).path("id").stringValue(null))
                .as("같은 요청 id 재전송").isEqualTo(id.toString());
        assertThat(json(post("/v2/practices").content(body.replace("concern", "stuck")), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));

        int before = count("practices");
        for (String noVideo : List.of("{\"request_id\":\"" + UUID.randomUUID() + "\"}",
                "{\"request_id\":\"" + UUID.randomUUID() + "\",\"session_purpose\":\"evaluate\"}")) {
            JsonNode rejected = json(post("/v2/practices").content(noVideo), 422);
            assertThat(rejected.path("detail").isArray()).as(noVideo).isTrue();
        }
        assertThat(count("practices")).isEqualTo(before);

        close(id);
        assertThat(json(post("/v2/practices/{id}/continue", id)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 422))
                .as("영상 없는 묶음은 새 영상으로만 잇는다")
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
    }

    // ---- 묶음 하나 ----

    @Test
    @DisplayName("practice.library: 묶음 하나 — 목록의 한 묶음과 같은 모양이고 숨긴 묶음도 열린다. 옛 앱에서 숨긴 회차는 목록과 같이 빠진다. "
            + "없는 것·남의 것·첫 회차가 아닌 id 는 404 practice_not_found")
    void practiceLibrary_oneGroupOpensEvenWhenHidden() throws Exception {
        UUID rootId = start(startBody(UUID.randomUUID(), video, scene("문 앞", null, null), null, "갈매기 1장"));
        close(rootId);
        UUID second = UUID.fromString(json(post("/v2/practices/{id}/continue", rootId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201).path("id").stringValue(null));

        assertThat(json(get("/v2/practices/{id}/group", rootId), 200))
                .isEqualTo(json(get("/v2/practices"), 200).path("groups").get(0));

        json(patch("/v2/practices/{id}/group", rootId).content("{\"hidden\":true}"), 200);
        assertThat(json(get("/v2/practices"), 200).path("groups")).isEmpty();
        JsonNode hidden = json(get("/v2/practices/{id}/group", rootId), 200);
        assertThat(hidden.path("title").stringValue(null)).isEqualTo("갈매기 1장");
        assertThat(hidden.path("hidden_at").isNull()).isFalse();
        assertThat(hidden.path("in_progress_practice_id").stringValue(null)).isEqualTo(second.toString());
        assertThat(hidden.path("practices")).extracting(p -> p.path("id").stringValue(null))
                .containsExactly(rootId.toString(), second.toString());

        jdbc.update("UPDATE practices SET legacy_hidden_at=now() WHERE id=?", second);
        assertThat(json(get("/v2/practices/{id}/group", rootId), 200).path("practices")).hasSize(1);
        assertThat(json(get("/v2/practices?filter=hidden"), 200).path("groups").get(0).path("practices"))
                .extracting(p -> p.path("id").stringValue(null)).containsExactly(rootId.toString());
        json(patch("/v2/practices/{id}/group", rootId).content("{\"hidden\":false}"), 200);
        assertThat(json(get("/v2/practices?filter=hidden"), 200).path("groups")).isEmpty();

        JsonNode notFound = mapper.readTree("{\"detail\":\"practice_not_found\"}");
        assertThat(json(get("/v2/practices/{id}/group", UUID.randomUUID()), 404)).isEqualTo(notFound);
        assertThat(json(get("/v2/practices/{id}/group", second), 404)).as("첫 회차가 아닌 id").isEqualTo(notFound);
        assertThat(json(get("/v2/practices/{id}/group", rootId),
                "Bearer " + jwt.issueAccessToken(member()).value(), 404)).as("남의 묶음").isEqualTo(notFound);
    }

    // ---- 코칭이 끝나면 영상 지우기 ----

    @Test
    @DisplayName("practice.start 영상 지우기: 대화가 닫히면 파일을 파기하고 회차는 남는다. 열린 동안에는 그대로다. 고르지 않은 회차의 영상은 "
            + "남고, 고른 것은 요청 지문에 든다. 이어하기는 이어받지 않는다")
    void purgeVideo_afterTheConversationCloses() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID chosen = start(purging(startBody(requestId, video, null, null)));
        UUID keptVideo = video(member);
        UUID kept = start(startBody(UUID.randomUUID(), keptVideo, null, null));
        assertThat(json(post("/v2/practices").content(startBody(requestId, video, null, null)), 422))
                .as("영상 지우기를 빼면 다른 본문이다")
                .isEqualTo(mapper.readTree("{\"detail\":\"request_fingerprint_mismatch\"}"));

        videoPurge.run();
        assertThat(purged(video)).as("분석·대화 중").isFalse();

        close(chosen);
        close(kept);
        videoPurge.run();
        assertThat(purged(video)).isTrue();
        assertThat(purged(keptVideo)).isFalse();
        assertThat(json(get("/v2/practices/{id}", chosen), 200).path("stage").stringValue(null)).isEqualTo("closed");
        assertThat(purgeAfter(chosen)).as("지운 회차는 다시 고르지 않는다").isNull();

        UUID next = UUID.fromString(json(post("/v2/practices/{id}/continue", chosen)
                .content(purging(continueBody(UUID.randomUUID(), video(member), null, null))), 201).path("id").stringValue(null));
        assertThat(purgeAfter(next)).isNotNull();
        close(next);
        UUID last = UUID.fromString(json(post("/v2/practices/{id}/continue", next)
                .content(continueBody(UUID.randomUUID(), video(member), null, null)), 201).path("id").stringValue(null));
        assertThat(purgeAfter(last)).as("이어하기에서 빼면 지우지 않는다").isNull();
    }

    @Test
    @DisplayName("practice.start 영상 지우기: 대화가 닫히지 않으면 시작한 지 하루 뒤에 파기한다. 분석이 실패한 회차를 다시 시도하면 하루를 "
            + "다시 세고, 파기된 뒤의 재시도는 422 video_not_ready 다")
    void purgeVideo_oneDayLaterWhenTheConversationNeverCloses() throws Exception {
        UUID practiceId = start(purging(startBody(UUID.randomUUID(), video, null, null)));
        fail(practiceId);
        clock.advance(PracticeRules.VIDEO_PURGE_GRACE.minusMinutes(1));
        videoPurge.run();
        assertThat(purged(video)).as("하루가 안 됐으면 다시 시도할 수 있다").isFalse();

        json(post("/v2/practices/{id}/analyze", practiceId).content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 201);
        clock.advance(PracticeRules.VIDEO_PURGE_GRACE.minusMinutes(1));
        videoPurge.run();
        assertThat(purged(video)).as("다시 시도한 때부터 하루").isFalse();

        clock.advance(java.time.Duration.ofMinutes(1));
        videoPurge.run();
        assertThat(purged(video)).isTrue();

        fail(practiceId);
        assertThat(json(post("/v2/practices/{id}/analyze", practiceId)
                .content("{\"request_id\":\"" + UUID.randomUUID() + "\"}"), 422))
                .isEqualTo(mapper.readTree("{\"detail\":\"video_not_ready\"}"));
    }

    @Test
    @DisplayName("practice.start 영상 지우기: 같은 영상으로 진행 중인 회차가 있으면 그 회차가 닫힐 때까지, 공개 참여작이 쓰면 비공개로 바뀔 "
            + "때까지 기다린다")
    void purgeVideo_waitsForOtherUsesOfTheVideo() throws Exception {
        UUID chosen = start(purging(startBody(UUID.randomUUID(), video, null, null)));
        UUID other = start(startBody(UUID.randomUUID(), video, null, null));
        close(chosen);
        videoPurge.run();
        assertThat(purged(video)).as("다른 회차가 이 영상을 분석하고 있다").isFalse();
        clock.advance(PracticeRules.VIDEO_PURGE_GRACE.plusMinutes(1));
        videoPurge.run();
        assertThat(purged(video)).as("하루가 지나도 그 회차가 닫힐 때까지 기다린다").isFalse();

        UUID entry = publicEntry(video);
        close(other);
        videoPurge.run();
        assertThat(purged(video)).as("공개 참여작").isFalse();

        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", entry);
        videoPurge.run();
        assertThat(purged(video)).isTrue();
    }

    @Test
    @DisplayName("practice.start 영상 지우기: 그 전에 연습을 지우고 보관에 동의했어도 지우기로 한 영상은 파기한다")
    void purgeVideo_isKeptAfterThePracticeIsDeleted() throws Exception {
        UUID rootId = start(purging(startBody(UUID.randomUUID(), video, null, null)));
        assertThat(perform(delete("/v2/practices/{id}/group", rootId), bearer).getStatus()).isEqualTo(204);
        assertThat(purged(video)).as("보관 동의로 남은 영상").isFalse();

        clock.advance(PracticeRules.VIDEO_PURGE_GRACE);
        videoPurge.run();

        assertThat(purged(video)).isTrue();
    }

    @Test
    @DisplayName("practice.start 영상 지우기: 같은 영상으로 둘 다 지우기를 켜고 두고 나가도 하루 뒤에는 서로 기다리지 않고 파기한다")
    void purgeVideo_doesNotWaitForAnotherPracticeThatIsAlsoDue() throws Exception {
        start(purging(startBody(UUID.randomUUID(), video, null, null)));
        start(purging(startBody(UUID.randomUUID(), video, null, null)));

        clock.advance(PracticeRules.VIDEO_PURGE_GRACE);
        videoPurge.run();

        assertThat(purged(video)).isTrue();
    }

    private static String purging(String body) {
        return body.substring(0, body.length() - 1) + ",\"purge_video_after_coaching\":true}";
    }

    private UUID start(String body) throws Exception {
        return UUID.fromString(json(post("/v2/practices").content(body), 201).path("id").stringValue(null));
    }

    private void fail(UUID practiceId) {
        jdbc.update("UPDATE ai_jobs SET status='failed',failure_reason='timeout' WHERE target_id=?", practiceId);
        jdbc.update("UPDATE practices SET stage='closed',close_reason='analysis_failed' WHERE id=?", practiceId);
    }

    private boolean purged(UUID videoId) {
        return jdbc.queryForObject("SELECT purged_at IS NOT NULL FROM videos WHERE id=?", Boolean.class, videoId);
    }

    private OffsetDateTime purgeAfter(UUID practiceId) {
        return jdbc.queryForObject("SELECT video_purge_after FROM practices WHERE id=?", OffsetDateTime.class, practiceId);
    }

    private UUID publicEntry(UUID videoId) {
        UUID challenge = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at)
                VALUES (?,?,'창작',7,'team',?,?,now() - interval '1 day',now() + interval '6 days')
                """, challenge, "대사 " + challenge, UUID.randomUUID(), "0".repeat(64));
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries(id,challenge_id,user_id,video_id,visibility,published_at,request_id,request_fingerprint)
                VALUES (?,?,?,?,'public',now(),?,?)
                """, id, challenge, member, videoId, UUID.randomUUID(), "0".repeat(64));
        return id;
    }

    // ---- helpers ----

    private static final UUID DELETED_OWNER = UUID.fromString("00000000-0000-4000-8000-00000000de1e");

    @Test
    @DisplayName("practice.library 연습 삭제: 보관 동의 거절 — 204 이고 목록·상세에서 사라지며 다시 지우면 404. 회차 둘은 보관 계정으로 "
            + "옮겨 남고, 이 묶음의 기억은 지워지고 다른 묶음의 기억은 남는다. 영상은 파일을 파기해 장부에 올리고 보관함에서 빠진다. "
            + "지운 회차의 시각이 무료 횟수 표시로 남는다")
    void practiceDelete_withoutRetentionPurgesTheVideoAndDetachesTheGroup() throws Exception {
        declineRetention(member);
        UUID rootId = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));
        close(rootId);
        UUID secondId = UUID.fromString(json(post("/v2/practices/{id}/continue", rootId)
                .content(continueBody(UUID.randomUUID(), null, null, null)), 201).path("id").stringValue(null));
        UUID otherRoot = UUID.fromString(json(post("/v2/practices")
                .content(startBody(UUID.randomUUID(), video(member), null, null)), 201).path("id").stringValue(null));
        jdbc.update("INSERT INTO actor_memories(id,user_id,field,value,written_by,source_practice_id) VALUES (?,?,'habits','빨라진다','agent',?)",
                UUID.randomUUID(), member, secondId);
        jdbc.update("INSERT INTO actor_memories(id,user_id,field,value,written_by,source_practice_id) VALUES (?,?,'wants','오디션','agent',?)",
                UUID.randomUUID(), member, otherRoot);

        assertThat(perform(delete("/v2/practices/{id}/group", rootId), bearer).getStatus()).isEqualTo(204);

        JsonNode groups = json(get("/v2/practices"), 200).path("groups");
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).path("root_id").stringValue(null)).isEqualTo(otherRoot.toString());
        json(get("/v2/practices/{id}", rootId), 404);
        assertThat(json(delete("/v2/practices/{id}/group", rootId), 404))
                .isEqualTo(mapper.readTree("{\"detail\":\"practice_not_found\"}"));
        assertThat(jdbc.queryForList("SELECT DISTINCT user_id FROM practices WHERE root_id=?", UUID.class, rootId))
                .as("회차는 지우지 않고 사람과 끊어 남긴다").containsExactly(DELETED_OWNER);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practices WHERE root_id=?", Integer.class, rootId)).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT DISTINCT user_id FROM ai_jobs WHERE target_id IN (?,?)", UUID.class, rootId, secondId))
                .containsExactly(DELETED_OWNER);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_jobs WHERE target_id=?", String.class, secondId))
                .as("진행 중이던 분석은 멈춘다").isEqualTo("failed");
        assertThat(jdbc.queryForList("SELECT field FROM actor_memories WHERE user_id=?", String.class, member))
                .containsExactly("wants");
        assertThat(jdbc.queryForMap("SELECT user_id,purged_at FROM videos WHERE id=?", video))
                .containsEntry("user_id", DELETED_OWNER)
                .extractingByKey("purged_at").isNotNull();
        assertThat(count("account_cleanup_operations")).as("장부에 올린 파일 삭제는 커밋 뒤 바로 시도돼 남지 않는다").isZero();
        assertThat(count("deleted_practice_videos")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practice_deletion_marks WHERE user_id=?", Integer.class, member))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id=?", String.class, DELETED_OWNER))
                .as("보관 계정은 로그인할 수 없다").isEqualTo("deactivated");
    }

    @Test
    @DisplayName("practice.library 연습 삭제: 보관 동의 — 영상 파일은 남고 보관함에서만 빠지며 지운 영상 장부에 원래 주인이 남는다. "
            + "뒤에 보관 동의를 거절로 바꾸면 매일 정리가 파일을 파기하고 장부를 비운다")
    void practiceDelete_withRetentionKeepsTheFileUntilTheConsentIsWithdrawn() throws Exception {
        UUID rootId = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));

        assertThat(perform(delete("/v2/practices/{id}/group", rootId), bearer).getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForMap("SELECT user_id,purged_at FROM videos WHERE id=?", video))
                .containsEntry("user_id", DELETED_OWNER).containsEntry("purged_at", null);
        assertThat(jdbc.queryForObject("SELECT user_id FROM deleted_practice_videos WHERE video_id=?", UUID.class, video))
                .isEqualTo(member);
        assertThat(count("account_cleanup_operations")).isZero();

        Instant now = clock.instant();
        assertThat(deletedPractices.purgeExpired(now.minusSeconds(3600L * 24 * 365 * 3), now))
                .as("동의가 살아 있고 3년이 안 됐으면 그대로").isEmpty();
        declineRetention(member);
        assertThat(deletedPractices.purgeExpired(now.minusSeconds(3600L * 24 * 365 * 3), now)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT purged_at FROM videos WHERE id=?", OffsetDateTime.class, video)).isNotNull();
        assertThat(count("deleted_practice_videos")).isZero();
    }

    @Test
    @DisplayName("practice.library 연습 삭제: 다른 묶음이 같은 영상을 쓰면 영상은 보관함에 그대로다. 게스트는 403 member_only")
    void practiceDelete_keepsAVideoStillUsedElsewhereAndRefusesGuests() throws Exception {
        declineRetention(member);
        UUID rootId = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));
        json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201);

        assertThat(perform(delete("/v2/practices/{id}/group", rootId), bearer).getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForMap("SELECT user_id,purged_at FROM videos WHERE id=?", video))
                .containsEntry("user_id", member).containsEntry("purged_at", null);
        assertThat(count("account_cleanup_operations")).isZero();

        Guest guest = consentedGuest();
        UUID guestVideo = video(guest.id());
        UUID guestRoot = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), guestVideo, null, null)),
                guest.bearer(), 201).path("id").stringValue(null));
        assertThat(json(delete("/v2/practices/{id}/group", guestRoot), guest.bearer(), 403))
                .isEqualTo(mapper.readTree("{\"detail\":\"member_only\"}"));
    }

    @Test
    @DisplayName("practice.library 연습 삭제: 같은 영상을 쓴 묶음을 모두 지우면 영상도 파기되고 보관함에서 빠진다")
    void practiceDelete_purgesTheVideoOnceEveryGroupThatUsedItIsGone() throws Exception {
        declineRetention(member);
        String file = jdbc.queryForObject("SELECT object_key FROM videos WHERE id=?", String.class, video);
        storage.put(file, 1000);
        UUID first = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));
        UUID second = UUID.fromString(json(post("/v2/practices").content(startBody(UUID.randomUUID(), video, null, null)), 201)
                .path("id").stringValue(null));

        assertThat(perform(delete("/v2/practices/{id}/group", first), bearer).getStatus()).isEqualTo(204);
        assertThat(storage.objects).as("다른 묶음이 아직 쓴다").containsKey(file);
        assertThat(perform(delete("/v2/practices/{id}/group", second), bearer).getStatus()).isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT purged_at FROM videos WHERE id=?", OffsetDateTime.class, video)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT user_id FROM videos WHERE id=?", UUID.class, video)).isNotEqualTo(member);
        assertThat(storage.objects).as("파일도 지운다").doesNotContainKey(file);
        assertThat(count("account_cleanup_operations")).as("커밋 뒤 바로 지워 장부에 남지 않는다").isZero();
    }

    private void declineRetention(UUID userId) {
        jdbc.update("""
                INSERT INTO user_consents(id,user_id,document_id,action,occurred_at)
                VALUES (?,?,?,'declined',now() + interval '1 minute')
                """, UUID.randomUUID(), userId, documents.get("retention"));
    }

    private String startBody(UUID requestId, UUID videoId, String scene, String blockage, String title) {
        String body = startBody(requestId, videoId, scene, blockage);
        return title == null ? body : body.substring(0, body.length() - 1) + ",\"title\":" + quoted(title) + "}";
    }

    private String startBody(UUID requestId, UUID videoId, String scene, String blockage) {
        StringBuilder body = new StringBuilder("{\"request_id\":\"" + requestId + "\",\"video_id\":\"" + videoId + "\"");
        if (scene != null) {
            body.append(",\"scene\":").append(scene);
        }
        if (blockage != null) {
            body.append(",\"blockage\":").append(blockage);
        }
        return body.append("}").toString();
    }

    private String continueBody(UUID requestId, UUID videoId, String scene, String blockage) {
        StringBuilder body = new StringBuilder("{\"request_id\":\"" + requestId + "\"");
        if (videoId != null) {
            body.append(",\"video_id\":\"").append(videoId).append("\"");
        }
        if (scene != null) {
            body.append(",\"scene\":").append(scene);
        }
        if (blockage != null) {
            body.append(",\"blockage\":").append(blockage);
        }
        return body.append("}").toString();
    }

    private String scene(String situation, String character, String goal) {
        return "{\"situation\":" + quoted(situation) + ",\"character\":" + quoted(character)
                + ",\"goal\":" + quoted(goal) + "}";
    }

    private String blockage(String category, String detail, String note) {
        return "{\"category\":" + quoted(category) + ",\"detail\":" + quoted(detail) + ",\"note\":" + quoted(note) + "}";
    }

    private static String quoted(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    /** 회차를 닫는다 — 분석이 끝나 대화까지 마친 자리(PA3·PA4)를 흉내 낸다. */
    private void close(UUID practiceId) {
        jdbc.update("UPDATE practices SET stage='closed',close_reason='conversation_closed' WHERE id=?", practiceId);
        jdbc.update("UPDATE ai_jobs SET status='succeeded' WHERE target_id=? AND status='pending'", practiceId);
    }

    /** 보관함에 확정된 영상 하나. 보관함 API 는 PA1 의 것이라 행만 넣는다. */
    private UUID video(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, id, owner, "videos/" + owner + "/" + id + ".mp4");
        return id;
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

    /** 연습의 문서 셋에 동의한 게스트. */
    private Guest consentedGuest() throws Exception {
        var response = mvc.perform(post("/v2/auth/guest").with(request -> {
            request.setRemoteAddr("10.58." + ADDRESSES.incrementAndGet() + ".1");
            return request;
        })).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);
        JsonNode body = mapper.readTree(response.getContentAsString());
        Guest guest = new Guest(UUID.fromString(body.path("user").path("id").stringValue(null)),
                "Bearer " + body.path("access_token").stringValue(null));
        for (String type : List.of("terms", "privacy", "ai_analysis")) {
            Map<String, Object> consent = new LinkedHashMap<>();
            consent.put("document_id", documents.get(type).toString());
            consent.put("action", "granted");
            if ("terms".equals(type)) {
                consent.put("age_confirmed", true);
            }
            var consented = perform(post("/v2/consents").contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(consent)), guest.bearer());
            assertThat(consented.getStatus()).as(consented.getContentAsString()).isEqualTo(201);
        }
        return guest;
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

}
