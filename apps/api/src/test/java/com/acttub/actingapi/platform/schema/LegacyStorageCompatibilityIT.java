package com.acttub.actingapi.platform.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.ActingApiApplication;
import com.acttub.actingapi.content.admin.AdminMetrics;
import com.acttub.actingapi.content.admin.AdminMetricsRepository;
import com.acttub.actingapi.content.admin.TeamFilter;

import com.acttub.actingapi.account.auth.JwtService;

import com.acttub.actingapi.coaching.coach.CoachMemory;
import com.acttub.actingapi.coaching.memory.ActorMemoryStore;

import com.acttub.actingapi.account.auth.IdleGuests;

import com.acttub.actingapi.notification.push.PushTokenRepository;

import com.acttub.actingapi.account.transfer.MemoryOwnership;

import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.DefaultClientHeader;
import com.acttub.actingapi.support.PostgresContainerSupport;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 옛 연습 흐름의 자료가 지금 코드에서 <b>같은 응답</b>으로 보이는지를 기동·HTTP·실제 PostgreSQL 경계에서 검증한다.
 *
 * <p>옛 연습은 운영에서 새 표로 옮겼고(2026-11-27), 그때 새 표에 들어가지 않은 자료(앞선 대화와 그 노트, 새 표에 같은 칸이
 * 없던 옛 기억 칸)가 남았다. 이 시험은 그 모양을 마지막 옛 스키마(V108)에 심고 남은 마이그레이션(옮기는 V109, 옛 표를 지우는
 * V110)을 올린 뒤, 배우가 보는 응답과 운영 지표가 기준 파일({@code frozen/legacy-practice-leftovers.json})과 같은지 본다. 기준
 * 파일은 옛 표를 읽던 코드가 떴다(SOMA-1197 첫 커밋).
 *
 * <p>{@code removeRetiredStorage} 가 참이면 코드가 더는 읽지 않는 옛 구조를 이 시험의 DB 에서만 지우고 같은 기준과 견준다
 * (apps/api/CONTRACT.md §5-1). 운영에서 지우는 것은 다음 릴리스의 DROP 마이그레이션이다.
 *
 * <p>동작을 일부러 바꾼 PR 이면 {@code UPDATE_LEGACY_STORAGE_GOLDEN=1} 로 다시 뜨고 diff 를 확인한 뒤 함께 커밋한다. 갱신
 * 모드는 일부러 실패로 끝난다.
 */
class LegacyStorageCompatibilityIT {
    /** 맵은 키 순서로 적는다 — {@code Map.copyOf} 의 순회 순서는 실행마다 다르다. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            // 포트가 돌려준 내부 값은 camelCase, 그 안의 HTTP 응답 두 타입만 snake_case 로 고정해 왔다.
            .addMixIn(AdminMetrics.AdminTurn.class, SnakeCase.class)
            .addMixIn(AdminMetrics.AdminAdvisorSession.class, SnakeCase.class)
            .build();
    private static final Path GOLDEN = Path.of("src/test/resources/frozen/legacy-practice-leftovers.json");

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private interface SnakeCase {
    }

    /** 옛 마이그레이션의 마지막 판. 옛 자료는 이 스키마에 심는다. */
    private static final String LAST_LEGACY_SCHEMA = "108";

    private static final UUID MEMBER = id("10000000", 1);
    private static final UUID OTHER = id("10000000", 2);
    private static final UUID GUEST = id("10000000", 3);
    private static final String MEMBER_EMAIL = "legacy-member@example.com";

    /** 이어하기 묶음: 옛 1·2차와 옮긴 뒤 새로 만든 3차. */
    private static final UUID FIRST = id("20000000", 1);
    private static final UUID SECOND = id("20000000", 2);
    private static final UUID THIRD = id("20000000", 3);
    private static final UUID OTHERS_PRACTICE = id("20000000", 0xa);
    private static final UUID GUESTS_PRACTICE = id("20000000", 0xb);

    /** 1차의 대화 셋. 가장 최근 것만 새 표로 갔다. */
    private static final UUID FIRST_OLDEST = id("30000000", 0x11);
    private static final UUID FIRST_MIDDLE = id("30000000", 0x12);
    private static final UUID FIRST_LATEST = id("30000000", 0x13);
    private static final UUID SECOND_EARLIER = id("30000000", 0x21);
    private static final UUID SECOND_LATEST = id("30000000", 0x22);
    private static final UUID OTHERS_EARLIER = id("30000000", 0xa1);
    private static final UUID OTHERS_LATEST = id("30000000", 0xa2);

    private static final UUID FIRST_UPLOAD = id("40000000", 1);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void currentFlowsShowLegacyLeftoversUnchangedAndWorkWithoutRetiredStorage(boolean removeRetiredStorage)
            throws Exception {
        String url = PostgresContainerSupport.createDatabase("legacy_storage_" + removeRetiredStorage);
        String username = PostgresContainerSupport.POSTGRES.getUsername();
        String password = PostgresContainerSupport.POSTGRES.getPassword();
        Flyway.configure().dataSource(url, username, password).target(LAST_LEGACY_SCHEMA).load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url, username, password));
        seed(jdbc);
        Flyway.configure().dataSource(url, username, password).load().migrate();
        Map<String, Object> before = historicalValues(jdbc);
        if (removeRetiredStorage) {
            // 배포 마이그레이션이 아니다. 이 테스트만의 DB에서 코드 의존이 끊겼음을 반증한다. 여기서 지우는 구조는
            // 코드가 읽고 쓰지 않으며, 다음 릴리스의 DROP 마이그레이션이 운영에서도 지운다(apps/api/CONTRACT.md §5-1).
            // 지금은 지울 은퇴 구조가 없다(옛 연습 흐름의 다섯 표와 옛 기억 표는 V110 이 지웠다). 다음 은퇴 대상은 여기에 더한다.
            // 게시판 표 일곱은 은퇴 저장소가 아니다 — SOMA-873 이 코드를 되살려 지우면 부팅이 막힌다.
        }

        try (var context = new SpringApplicationBuilder(ActingApiApplication.class).run(
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + username,
                "--spring.datasource.password=" + password,
                // ops-core 는 시각을 DB 연결의 시간대로 적는다. 운영 DB 와 같은 KST 로 고정한다 — 테스트 JVM 의 시간대(CI 는 UTC)를 따르면
                // 같은 순간이 다른 글자로 적혀 기준과 어긋난다.
                "--spring.datasource.hikari.connection-init-sql=SET TIME ZONE 'Asia/Seoul'",
                "--JWT_SECRET=test-secret", "--server.port=0",
                "--ANALYSIS_WORKER_ENABLED=false",
                "--GEMINI_COACH_API_KEY=test-not-a-real-key",
                "--GEMINI_CHALLENGE_API_KEY=test-not-a-real-key")) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            // 동의 문서는 앱이 뜰 때 들어간다.
            for (UUID user : List.of(MEMBER, OTHER)) {
                AccountFixtures.grantAllConsents(jdbc, user);
            }
            String bearer = "Bearer " + context.getBean(JwtService.class).issueAccessToken(MEMBER).value();
            assertThat(send(port, "/health", bearer).path("body").path("status").asString()).isEqualTo("ok");

            ObjectNode actual = MAPPER.createObjectNode();
            actual.set("http", httpProbes(port, bearer));
            actual.set("ports", portProbes(context));
            matchGolden(actual);

            if (!removeRetiredStorage) {
                assertThat(historicalValues(jdbc)).isEqualTo(before);
            }
            assertThat(jdbc.queryForObject("SELECT text FROM transcripts WHERE session_id=?", String.class, FIRST))
                    .isEqualTo("과거 전체 대사");
        }
    }

    /** 배우가 HTTP 로 보는 것: 회차의 이전 대화, 옛 대화 열기, 노트, 연습한 날, 기억. */
    private ObjectNode httpProbes(int port, String bearer) throws Exception {
        ObjectNode http = MAPPER.createObjectNode();
        for (UUID practice : List.of(FIRST, SECOND, THIRD, OTHERS_PRACTICE)) {
            JsonNode response = send(port, "/v2/practices/" + practice, bearer);
            ObjectNode kept = MAPPER.createObjectNode();
            kept.set("status", response.path("status"));
            if (response.path("status").asInt() == 200) {
                JsonNode previous = response.path("body").path("previous_conversations");
                assertThat(previous.isArray()).as("회차 상세에 previous_conversations 가 있다").isTrue();
                kept.set("previous_conversations", previous);
            }
            http.set("practice " + practice, kept);
        }
        for (UUID conversation : List.of(FIRST_OLDEST, FIRST_MIDDLE, FIRST_LATEST, SECOND_EARLIER, SECOND_LATEST,
                OTHERS_EARLIER)) {
            http.set("conversation " + conversation, send(port, "/v2/coach/conversations/" + conversation, bearer));
        }
        for (UUID practice : List.of(FIRST, SECOND, THIRD, OTHERS_PRACTICE)) {
            http.set("note " + practice, send(port, "/v2/practices/" + practice + "/note", bearer));
        }
        http.set("practice days", send(port, "/v2/practices/days", bearer));
        http.set("memory", send(port, "/v2/me/memory", bearer));
        return http;
    }

    /** HTTP 밖에서 옛 자료를 읽던 자리: 코치가 읽는 지난 회차와 기억, 이관의 기억 판정, 쉰 게스트, 알림 대상, 운영 지표. */
    private ObjectNode portProbes(ConfigurableApplicationContext context) throws Exception {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        ObjectNode ports = MAPPER.createObjectNode();
        ports.set("coach prior context of the third round", MAPPER.valueToTree(context.getBean(CoachMemory.class)
                .priorForPractice(MEMBER, THIRD, id("90000000", 1))));
        ActorMemoryStore memories = context.getBean(ActorMemoryStore.class);
        ports.set("memory for the third round", MAPPER.valueToTree(memories.forPractice(MEMBER, THIRD)));
        ports.set("memory without a round", MAPPER.valueToTree(memories.forPractice(MEMBER, null)));
        MemoryOwnership ownership = context.getBean(MemoryOwnership.class);
        ports.put("member has memory", ownership.hasMemory(MEMBER));
        ports.put("other has memory", ownership.hasMemory(OTHER));
        IdleGuests idleGuests = context.getBean(IdleGuests.class);
        // 매일 도는 일이 쓰는 기준(30일)이다. 옛 연습은 모두 그보다 오래돼 게스트는 언제 돌려도 쉰 게스트다.
        ports.set("idle guests", MAPPER.valueToTree(
                tx.execute(status -> idleGuests.find(Instant.now().minus(java.time.Duration.ofDays(30))))));
        ports.set("analysis done targets", MAPPER.valueToTree(
                tx.execute(status -> context.getBean(PushTokenRepository.class).analysisDoneTargets(FIRST))));

        AdminMetricsRepository admin = context.getBean(AdminMetricsRepository.class);
        TeamFilter noTeam = new TeamFilter(List.of(), List.of());
        ports.set("admin sessions", MAPPER.valueToTree(tx.execute(status -> admin.sessions(50, noTeam, List.of()))));
        ports.set("admin sessions by id", MAPPER.valueToTree(tx.execute(status ->
                admin.sessions(50, noTeam, List.of(FIRST_OLDEST, SECOND_LATEST)))));
        Set<String> advisors = Set.of(sha256(MEMBER_EMAIL));
        ports.set("admin advisor sessions", MAPPER.valueToTree(tx.execute(status -> admin.advisorSessions(50, advisors))));
        String uploadOnly = tx.execute(status ->
                admin.uploadOnlyVideoObjectKey(FIRST_UPLOAD, noTeam).orElse("(없음)"));
        ports.put("admin upload-only video of a legacy practice", uploadOnly);
        String opsCore = tx.execute(status -> admin.opsCore(noTeam));
        JsonNode core = MAPPER.readTree(opsCore);
        ObjectNode kept = MAPPER.createObjectNode();
        // 오늘 날짜로 구간을 잡는 칸(일별 활동·주간 목표 등)은 뺀다. 심은 자료는 모두 몇 달 전이라 아래 칸은 날이 바뀌어도 같다.
        for (String key : List.of("metrics", "funnels", "gap_stated", "close_reasons", "turns", "returning",
                "session_actors", "sessions", "upload_only_rows")) {
            assertThat(core.has(key)).as("ops-core 에 %s 가 있다", key).isTrue();
            kept.set(key, core.get(key));
        }
        ports.set("ops core", kept);
        return ports;
    }

    private void matchGolden(ObjectNode actual) throws Exception {
        String written = MAPPER.writeValueAsString(actual) + "\n";
        if ("1".equals(System.getenv("UPDATE_LEGACY_STORAGE_GOLDEN"))) {
            Files.createDirectories(GOLDEN.getParent());
            Files.writeString(GOLDEN, written, StandardCharsets.UTF_8);
            fail("기준을 다시 떴다 (%s). diff 를 확인하고 커밋한 뒤 이 변수 없이 다시 돌려라.", GOLDEN.toAbsolutePath());
        }
        assertThat(GOLDEN).as("기준이 없다. UPDATE_LEGACY_STORAGE_GOLDEN=1 로 먼저 뜬다").exists();
        Path result = Path.of("build/legacy-practice-leftovers.actual.json");
        Files.writeString(result, written, StandardCharsets.UTF_8);
        assertThat(written).as("옛 연습 자료의 응답이 %s 와 달라졌다. 이번 결과는 %s 에 있다", GOLDEN, result)
                .isEqualTo(Files.readString(GOLDEN, StandardCharsets.UTF_8));
    }

    /**
     * 운영에서 옛 연습을 옮긴 뒤의 모양(2026-11-27). 회차는 같은 id·같은 주인으로 새 표에 있고, 대화는 회차마다 가장 최근
     * 하나만, 노트는 그 대화의 가장 최근 것만 새 표로 갔다. 옛 기억은 새 표에 같은 칸이 없을 때만 옮겼고 성별·나이는 옮기지
     * 않았다. 시각은 모두 0.1.0 전(2026-08~09)이다.
     */
    private void seed(JdbcTemplate jdbc) {
        user(jdbc, MEMBER, MEMBER_EMAIL, "2026-07-25T01:00:00Z");
        user(jdbc, OTHER, "legacy-other@example.com", "2026-07-26T01:00:00Z");
        user(jdbc, GUEST, null, "2026-08-01T01:00:00Z");
        jdbc.update("INSERT INTO user_identities(user_id,provider,provider_uid,created_at,last_used_at) VALUES (?,'guest','legacy-guest',?,?)",
                GUEST, at("2026-08-01T01:00:00Z"), at("2026-08-01T01:00:00Z"));
        for (UUID user : List.of(MEMBER, OTHER)) {
            AccountFixtures.completeProfile(jdbc, user);
        }
        jdbc.update("""
                INSERT INTO push_tokens(user_id,token,platform,created_at,updated_at)
                VALUES (?,'ExponentPushToken[legacy-member]','ios',?,?)
                """, MEMBER, at("2026-08-01T00:00:00Z"), at("2026-08-01T00:00:00Z"));

        // 1차: 대화 셋. 앞선 둘은 옛 표에만 있고, 가운데 대화는 열린 채로 남았으며 노트가 둘이다. 가장 최근 대화에는 노트가 없다.
        legacyPractice(jdbc, FIRST, MEMBER, null, FIRST_UPLOAD, id("50000000", 1), "2026-08-10T01:00:00Z", "analyzed");
        jdbc.update("INSERT INTO transcripts(session_id,ord,text) VALUES (?,0,'과거 전체 대사')", FIRST);
        UUID summary = id("80000000", 1);
        jdbc.update("""
                INSERT INTO summaries(id,session_id,model,was_compressed,raw,observations_json,uncertainties_json,created_at)
                VALUES (?,?,'old-model',true,'{}'::jsonb,
                    '[{"start_ms":0,"end_ms":500,"label":"과거 관찰","confidence":0.9}]'::jsonb,'[]'::jsonb,?)
                """, summary, FIRST, at("2026-08-10T01:05:00Z"));
        coachSession(jdbc, FIRST_OLDEST, FIRST, summary, "closed", "gap_stated", 2, "2026-08-10T01:10:00Z",
                "첫 질문", "첫 대답");
        report(jdbc, id("70000000", 0x11), FIRST_OLDEST, FIRST, 1, "analysis", """
                {"title":"옛 첫 노트","next_take":{"tested":false,"direction":"천천히 말한다"},
                 "actor_training":[{"title":"호흡 훈련","tested":false}]}
                """, "2026-08-10T01:20:00Z");
        coachSession(jdbc, FIRST_MIDDLE, FIRST, null, "open", null, 4, "2026-08-10T02:00:00Z", "둘째 질문");
        report(jdbc, id("70000000", 0x12), FIRST_MIDDLE, FIRST, 4, "practice_note", """
                {"schema_version":"acttub.practice_note.v1","mode":"observation","copy":{"title":"먼저 쓴 새 형식"}}
                """, "2026-08-10T02:10:00Z");
        report(jdbc, id("70000000", 0x13), FIRST_MIDDLE, FIRST, 5, "practice_note", """
                {"schema_version":"acttub.practice_note.v1","mode":"action","copy":{"title":"새 형식 노트"},
                 "focus":{"label":"손끝의 긴장"},
                 "practice":{"selection":"selected","proposal_id":"p1","instruction":{"text":"손을 쥐고 다시"}},
                 "attempts":[{"proposal_id":"p1","execution":"not_tried"}]}
                """, "2026-08-10T02:20:00Z");
        coachSession(jdbc, FIRST_LATEST, FIRST, null, "closed", "user_ended", 3, "2026-08-10T03:00:00Z",
                "셋째 질문", "셋째 대답");
        movedPractice(jdbc, FIRST, FIRST, 1, "closed");
        movedConversation(jdbc, FIRST_LATEST, "user_ended");

        // 2차: 앞선 대화에 노트가 있고, 가장 최근 대화의 노트는 새 표로 갔다.
        legacyPractice(jdbc, SECOND, MEMBER, FIRST, id("40000000", 2), id("50000000", 2), "2026-08-20T01:00:00Z",
                "analyzed");
        coachSession(jdbc, SECOND_EARLIER, SECOND, null, "closed", "turn_budget", 1, "2026-08-20T01:10:00Z",
                "앞선 질문");
        report(jdbc, id("70000000", 0x21), SECOND_EARLIER, SECOND, 1, "expression", """
                {"title":"앞선 표현 노트"}
                """, "2026-08-20T01:20:00Z");
        coachSession(jdbc, SECOND_LATEST, SECOND, null, "closed", "actor_finished", 2, "2026-08-20T02:00:00Z",
                "나중 질문", "나중 대답");
        UUID movedReport = id("70000000", 0x22);
        report(jdbc, movedReport, SECOND_LATEST, SECOND, 2, "analysis", """
                {"title":"옮긴 노트","next_take":{"tested":true,"direction":"이미 해 봄"}}
                """, "2026-08-20T02:10:00Z");
        movedPractice(jdbc, SECOND, FIRST, 2, "closed");
        movedConversation(jdbc, SECOND_LATEST, "user_ended");
        jdbc.update("""
                INSERT INTO coach_notes(id,conversation_id,format,kind,title,source_revision,legacy_report,created_at)
                SELECT r.id,?,'legacy',r.report_type,r.report_json->>'title',2,r.report_json,r.created_at
                FROM practice_reports r WHERE r.id=?
                """, SECOND_LATEST, movedReport);

        // 3차: 옮긴 뒤 새 흐름으로 이어 만든 회차.
        video(jdbc, id("50000000", 3), MEMBER, "videos/third.mp4", "2026-09-01T00:59:00Z");
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,situation,
                                      character_context,goal,blockage_kind,sub_branch,created_at,updated_at)
                VALUES (?,?,?,?,3,'conversing','three_layers_v1','새 상황','새 인물','새 목표','표현','감정',?,?)
                """, THIRD, MEMBER, id("50000000", 3), FIRST, at("2026-09-01T01:00:00Z"), at("2026-09-01T01:00:00Z"));

        // 남의 연습: 앞선 대화가 옛 표에 있다. 이 배우에게는 보이지 않아야 한다.
        legacyPractice(jdbc, OTHERS_PRACTICE, OTHER, null, id("40000000", 0xa), id("50000000", 0xa),
                "2026-08-15T01:00:00Z", "analyzed");
        coachSession(jdbc, OTHERS_EARLIER, OTHERS_PRACTICE, null, "closed", "limit", 0, "2026-08-15T01:10:00Z",
                "남의 질문");
        report(jdbc, id("70000000", 0xa1), OTHERS_EARLIER, OTHERS_PRACTICE, 0, "analysis", """
                {"title":"남의 노트"}
                """, "2026-08-15T01:20:00Z");
        coachSession(jdbc, OTHERS_LATEST, OTHERS_PRACTICE, null, "closed", "exhausted", 0, "2026-08-15T02:00:00Z",
                "남의 나중 질문");
        movedPractice(jdbc, OTHERS_PRACTICE, OTHERS_PRACTICE, 1, "closed");
        movedConversation(jdbc, OTHERS_LATEST, "exhausted");

        // 게스트: 옛 연습 하나만 하고 떠났다.
        legacyPractice(jdbc, GUESTS_PRACTICE, GUEST, null, id("40000000", 0xb), id("50000000", 0xb),
                "2026-08-02T01:05:00Z", "failed");
        movedPractice(jdbc, GUESTS_PRACTICE, GUESTS_PRACTICE, 1, "closed");

        // 옛 기억: 새 표에 같은 칸이 없는 목표(모델)·내가 느끼는 말(배우), 새 표에 이미 있는 막힘, 옮기지 않는 성별.
        legacyMemory(jdbc, MEMBER, "goal", "장면 목표(옛)", "agent", "2026-08-11T00:00:00Z");
        legacyMemory(jdbc, MEMBER, "speech_self", "말이 빨라진다고 느낀다", "actor", "2026-08-12T00:00:00Z");
        legacyMemory(jdbc, MEMBER, "blockage", "옛 막힘", "actor", "2026-08-13T00:00:00Z");
        legacyMemory(jdbc, MEMBER, "gender", "여", "actor", "2026-08-14T00:00:00Z");
        jdbc.update("""
                INSERT INTO actor_memories(id,user_id,field,value,written_by,created_at,updated_at)
                VALUES (?,?,'blockage','새 막힘','agent',?,?)
                """, id("a0000000", 1), MEMBER, at("2026-09-02T00:00:00Z"), at("2026-09-02T00:00:00Z"));

        jdbc.update("""
                INSERT INTO community_posts(category_id,author_id,title,body)
                SELECT id,?,'보존할 글','보존할 본문' FROM community_categories ORDER BY sort_order LIMIT 1
                """, MEMBER);
    }

    private static void user(JdbcTemplate jdbc, UUID id, String email, String createdAt) {
        jdbc.update("INSERT INTO users(id,email,status,created_at,updated_at) VALUES (?,?,'active',?,?)",
                id, email, at(createdAt), at(createdAt));
    }

    private static void video(JdbcTemplate jdbc, UUID id, UUID user, String key, String createdAt) {
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms,created_at,updated_at)
                VALUES (?,?,?,'video/mp4',12,3000,?,?)
                """, id, user, key, at(createdAt), at(createdAt));
    }

    /** 옛 연습과 그 올리기. 올리기는 연습 5분 전에 확정됐고, 옮길 때 같은 열쇠의 보관함 영상이 생겼다. */
    private static void legacyPractice(JdbcTemplate jdbc, UUID id, UUID user, UUID continuedFrom, UUID upload,
            UUID video, String createdAt, String status) {
        Instant created = Instant.parse(createdAt);
        String key = "legacy/" + id + ".mp4";
        video(jdbc, video, user, key, created.minusSeconds(300).toString());
        jdbc.update("""
                INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,
                                           expires_at,created_at,finalized_at,video_id)
                VALUES (?,?,'finalized','s3',?,'video/mp4',12,?,?,?,?)
                """, upload, user, key, at(created.plusSeconds(3600).toString()),
                at(created.minusSeconds(300).toString()), at(created.minusSeconds(300).toString()), video);
        jdbc.update("""
                INSERT INTO practice_sessions(id,user_id,upload_intent_id,status,situation,character_context,
                    blockage_kind,sub_branch,goal,continued_from,experience_version,created_at,updated_at)
                VALUES (?,?,?,?,'과거 상황','과거 인물','분석','대사 분석','과거 목표',?,'three_layers_v1',?,?)
                """, id, user, upload, status, continuedFrom, at(createdAt), at(createdAt));
    }

    /** 옛 연습을 옮긴 회차 — 같은 id·같은 주인·같은 영상. */
    private static void movedPractice(JdbcTemplate jdbc, UUID id, UUID root, int ordinal, String stage) {
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,close_reason,experience_version,
                                      situation,character_context,goal,blockage_kind,sub_branch,blockage_detail,
                                      legacy_hidden_at,created_at,updated_at)
                SELECT ps.id,ps.user_id,ui.video_id,?,?,?,'conversation_closed',ps.experience_version,
                       ps.situation,ps.character_context,ps.goal,ps.blockage_kind,ps.sub_branch,ps.blockage_detail,
                       ps.hidden_at,ps.created_at,ps.updated_at
                FROM practice_sessions ps JOIN upload_intents ui ON ui.id=ps.upload_intent_id
                WHERE ps.id=?
                """, root, ordinal, stage, id);
    }

    private static void coachSession(JdbcTemplate jdbc, UUID id, UUID practice, UUID summary, String status,
            String closeReason, long stateRevision, String createdAt, String... turns) {
        Instant created = Instant.parse(createdAt);
        jdbc.update("""
                INSERT INTO coach_sessions(id,summary_id,status,close_reason,created_at,updated_at,
                                           practice_session_id,state_revision)
                VALUES (?,?,?,?,?,?,?,?)
                """, id, summary, status, closeReason, at(createdAt), at(created.plusSeconds(600).toString()),
                practice, stateRevision);
        for (int index = 0; index < turns.length; index++) {
            jdbc.update("INSERT INTO coach_turns(session_id,turn_index,role,text,created_at) VALUES (?,?,?,?,?)",
                    id, index, index % 2 == 0 ? "ai" : "actor", turns[index],
                    at(created.plusSeconds(60L * (index + 1)).toString()));
        }
    }

    /** 옮긴 대화: 같은 id, 종료 사유는 새 어휘, 턴은 메시지로. */
    private static void movedConversation(JdbcTemplate jdbc, UUID id, String closeReason) {
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,state,
                                                state_revision,created_at,updated_at,closed_at)
                SELECT cs.id,cs.practice_session_id,cs.id,cs.status,?,'{}'::jsonb,cs.state_revision,
                       cs.created_at,cs.updated_at,cs.updated_at
                FROM coach_sessions cs WHERE cs.id=?
                """, closeReason, id);
        jdbc.update("""
                INSERT INTO coach_messages(id,conversation_id,turn_index,role,text,created_at)
                SELECT gen_random_uuid(),t.session_id,t.turn_index,t.role,t.text,t.created_at
                FROM coach_turns t WHERE t.session_id=?
                """, id);
    }

    private static void report(JdbcTemplate jdbc, UUID id, UUID coachSession, UUID practice, long stateRevision,
            String type, String json, String createdAt) {
        UUID handoff = UUID.nameUUIDFromBytes(("handoff-" + id).getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                INSERT INTO coaching_handoffs(id,coach_session_id,practice_session_id,state_revision,created_at)
                VALUES (?,?,?,?,?)
                """, handoff, coachSession, practice, stateRevision, at(createdAt));
        jdbc.update("""
                INSERT INTO practice_reports(id,practice_session_id,report_type,report_json,source_handoff_id,created_at)
                VALUES (?,?,?,CAST(? AS jsonb),?,?)
                """, id, practice, type, json, handoff, at(createdAt));
    }

    private static void legacyMemory(JdbcTemplate jdbc, UUID user, String field, String value, String writtenBy,
            String updatedAt) {
        jdbc.update("""
                INSERT INTO actor_memory_entries(id,user_id,field,value,written_by,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?)
                """, UUID.nameUUIDFromBytes((user + field).getBytes(StandardCharsets.UTF_8)), user, field, value,
                writtenBy, at(updatedAt), at(updatedAt));
    }

    private Map<String, Object> historicalValues(JdbcTemplate jdbc) {
        return Map.of(
                "summary", jdbc.queryForMap("SELECT model,was_compressed FROM summaries WHERE session_id=?", FIRST),
                "community", jdbc.queryForObject(
                        "SELECT to_jsonb(post)::text FROM community_posts post WHERE author_id=?",
                        String.class, MEMBER));
    }

    /** 상태 코드와 본문. 본문이 JSON 이 아니면 글 그대로 둔다. */
    private JsonNode send(int port, String path, String bearer) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(DefaultClientHeader.NAME, DefaultClientHeader.APP)
                .header("Authorization", bearer).GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            ObjectNode result = MAPPER.createObjectNode();
            result.put("status", response.statusCode());
            JsonNode body;
            try {
                body = response.body().isBlank() ? MAPPER.nullNode() : MAPPER.readTree(response.body());
            } catch (RuntimeException notJson) {
                body = MAPPER.getNodeFactory().stringNode(response.body());
            }
            result.set("body", body);
            return result;
        }
    }

    private static java.time.OffsetDateTime at(String instant) {
        return Instant.parse(instant).atOffset(java.time.ZoneOffset.UTC);
    }

    private static UUID id(String prefix, int suffix) {
        return UUID.fromString(prefix + "-0000-0000-0000-" + String.format("%012x", suffix));
    }

    private static String sha256(String email) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(email.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
    }
}
