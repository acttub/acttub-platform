package com.acttub.actingapi.coaching.coach.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.coaching.coach.adapter.db.CoachStorageFixtures;
import com.acttub.actingapi.support.RecordingFailureReporter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.coaching.coach.app.ScriptedCoach;

/**
 * account.profile: 코치가 프로필과 지난 맥락을 읽는다 — HTTP 로 프로필을 저장하고, 실제 Postgres 를 거쳐,
 * <b>코치가 받은 회차</b>까지 본다.
 *
 * <p>대신하는 것은 코치 하나({@link ScriptedCoach})다. 프로필 저장소도 코치가 프로필을 읽는 포트도 실물이다 — 여기서 보려는
 * 것이 "설정에서 고친 값이 다음 코치 대화의 입력에 실린다"는 이음 전체이기 때문이다. 운영 코치가 그 칸을 모델에 싣고 이름을
 * 기록에서 가리는 것은 {@code DirectVideoPracticeIT} 가 본다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import({RecordingFailureReporter.Fixture.class, CoachReadsProfileIT.CoachFixture.class})
class CoachReadsProfileIT {
    private static final String OBSERVATIONS = "[{\"start_ms\":0,\"end_ms\":100,\"what\":\"멈춘다\","
            + "\"quote\":\"가지 마\",\"dimension\":\"호흡\",\"confidence\":0.9}]";
    private static final String REPORT_BODY = """
            {"report_type":"analysis","title":"생성된 리포트",
             "actor_discovery":"발견","line_meaning":"의미","timing_reason":"타이밍",
             "target_effect":"효과","next_take":{"direction":"방향","tested":false},
             "acting_caution":"주의","evidence":[],"uncertainties":[]}
            """;

    /** 다른 어디에도 나오지 않는 이름. 프로필이 어디까지 흘러갔는지 이 글자로 찾는다. */
    private static final String NAME = "프로필에만있는이름";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JwtService jwt;

    @Autowired
    ScriptedCoach coach;

    /** 삼키고 보고만 하는 실패를 붙잡아 둔다 — 502 의 까닭이 단언 메시지에 실린다. */
    @Autowired
    RecordingFailureReporter failures;

    @MockitoSpyBean
    com.acttub.actingapi.coaching.coach.app.CoachProfile profiles;

    @MockitoSpyBean
    com.acttub.actingapi.coaching.coach.app.CoachMemory memory;

    CoachStorageFixtures fixtures;
    UUID user;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.execute("TRUNCATE TABLE users, consent_documents RESTART IDENTITY CASCADE");
        fixtures = new CoachStorageFixtures(jdbc);
        coach.reset();
        failures.clear();
        user = fixtures.insertUser();
        saveProfile(profile("exam_prep"));
    }

    @Test
    @DisplayName("account.profile: 설정에서 경력을 고친 뒤 새 코치 대화를 시작하면 코치에 넘기는 입력에 고친 값이 들어 있다")
    void accountProfile_experienceChangedInSettingsReachesTheNextCoachConversation() throws Exception {
        coach.says("질문");
        startPractice(analyzedPractice());
        assertThat(coach.lastActorBlock()).contains("- 연기 경력: 입시생");

        saveProfile(profile("over_5y"));
        coach.says("질문");
        startPractice(analyzedPractice());

        assertThat(coach.lastActorBlock())
                .startsWith("## 배우 프로필\n")
                .contains("- 이름: " + NAME, "- 성별: 여성", "- 만 나이: ", "- 추구하는 방향: 매체(TV·영화)",
                        "- 연기 경력: 5년 이상", "- 최종 목표: 전문 배우")
                .doesNotContain("입시생")
                // 생년월일은 넘기지 않는다. 만 나이만 간다.
                .doesNotContain("2001-03-14");
    }

    @Test
    @DisplayName("account.profile: 성별은 프로필에서만 온다 — '선택 안 함'이어도 다른 곳에서 보충하지 않고, 배우가 말한 목표는 기억에서 온다")
    void accountProfile_genderComesOnlyFromTheProfileAndTheStatedGoalFromMemory() throws Exception {
        Map<String, Object> unspecified = profile("exam_prep");
        unspecified.put("gender", "unspecified");
        unspecified.put("directions", List.of("stage", "media"));
        saveProfile(unspecified);
        rememberGoal();
        coach.says("질문");

        startPractice(analyzedPractice());

        assertThat(coach.lastActorBlock())
                .contains("- 성별: 선택 안 함", "- 추구하는 방향: 매체(TV·영화), 무대(연극·뮤지컬)")
                .contains("## 배우에 대해 지금까지 알고 있는 것", "- 배우가 말한 목표: 입시 합격")
                .doesNotContain("- 성별: 남", "- 나이:");
    }

    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false", "false,true"})
    @DisplayName("practice.coach: 프로필·기억 조회 실패를 원인·분류와 함께 보고하고 시작·후속 응답을 계속한다")
    void practiceCoach_contextFailureIsReportedAndDoesNotBlockTheTurn(boolean failProfile, boolean followup) throws Exception {
        UUID practice = analyzedPractice();
        UUID conversation = null;
        if (followup) {
            coach.says("질문");
            conversation = UUID.fromString(LenientJson.asText(startPractice(practice).at("/conversation/id")));
            coach.reset();
        }
        RuntimeException failure = failProfile ? new IllegalStateException("profile value invalid")
                : new org.springframework.dao.DataAccessResourceFailureException("memory database unavailable");
        if (failProfile) {
            org.mockito.Mockito.doThrow(failure).when(profiles).completeFor(user);
        } else {
            org.mockito.Mockito.doThrow(failure).when(memory).priorForPractice(
                    org.mockito.ArgumentMatchers.eq(user), org.mockito.ArgumentMatchers.any(UUID.class),
                    org.mockito.ArgumentMatchers.isNull());
        }
        coach.says("질문");
        JsonNode answer = followup
                ? successful(post("/v2/coach/reply").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer()).content(mapper.writeValueAsString(Map.of(
                                "conversation_id", conversation, "request_id", UUID.randomUUID(), "text", "숨이 막혔어요"))))
                : startPractice(practice);
        assertThat(LenientJson.asText(answer.path("message"))).isEqualTo("질문");
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            Throwable origin = report.failure();
            while (origin.getCause() != null) origin = origin.getCause();
            assertThat(origin).isSameAs(failure);
            assertThat(report.kind()).isEqualTo(failProfile
                    ? com.acttub.actingapi.platform.observability.FailureKind.UNEXPECTED
                    : com.acttub.actingapi.platform.observability.FailureKind.EXTERNAL);
            assertThat(report.context()).isEqualTo(failProfile ? "ConversationService.actorProfile" : "ConversationService.priorContext");
        });
        if (failProfile) assertThat(coach.lastActorBlock()).doesNotContain("## 배우 프로필");
        else assertThat(coach.lastActorBlock()).contains("## 배우 프로필");
    }

    @Test
    @DisplayName("practice.analyze: 새 회차의 관찰을 공개 요약으로 읽고 남의 회차와 없는 회차는 같은 404다")
    void practiceAnalysis_readsTheOwnedPublicSummary() throws Exception {
        UUID practice = analyzedPractice();
        JsonNode analysis = successful(get("/v2/practices/{id}/analysis", practice).header("Authorization", bearer()));
        assertThat(LenientJson.asText(analysis.path("format"))).isEqualTo("legacy");
        assertThat(LenientJson.asText(analysis.path("status"))).isEqualTo("ready");
        assertThat(LenientJson.asText(analysis.at("/summary/observations/0/label"))).isEqualTo("멈춘다");
        assertThat(analysis.has("record")).isFalse();
        jdbc.update("DELETE FROM analyses WHERE practice_id=?", practice);
        var pending = mvc.perform(get("/v2/practices/{id}/analysis", practice).header("Authorization", bearer()))
                .andReturn().getResponse();
        assertThat(pending.getStatus()).isEqualTo(404);
        assertThat(LenientJson.asText(mapper.readTree(pending.getContentAsString()).path("detail"))).isEqualTo("analysis_not_found");

        UUID other = fixtures.insertUser();
        com.acttub.actingapi.support.AccountFixtures.passGate(jdbc, other);
        for (UUID id : List.of(practice, UUID.randomUUID())) {
            var response = mvc.perform(get("/v2/practices/{id}/analysis", id)
                    .header("Authorization", "Bearer " + jwt.issueAccessToken(other).value())).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(404);
            assertThat(LenientJson.asText(mapper.readTree(response.getContentAsString()).path("detail"))).isEqualTo("practice_not_found");
        }
    }

    @Test
    void practiceAnalysis_structuredRecordIsReadAsAPublicSummary() throws Exception {
        JsonNode analysis = successful(get("/v2/practices/{id}/analysis", structuredPractice())
                .header("Authorization", bearer()));
        assertThat(LenientJson.asText(analysis.path("format"))).isEqualTo("video_record_v1");
        assertThat(LenientJson.asText(analysis.at("/summary/schema_version"))).isEqualTo("acttub.video_record_summary.v1");
        assertThat(analysis.at("/summary/record_id")).isEqualTo(analysis.path("id"));
        assertThat(analysis.at("/summary/processed_ranges").isArray()).isTrue();
        assertThat(analysis.path("summary").has("segments")).isFalse();
        assertThat(analysis.path("summary").has("source_catalog")).isFalse();
    }

    @Test
    @DisplayName("practice.resume: 같은 묶음의 이전 대화·노트만 참고하고 제안을 실행 약속으로 바꾸지 않는다")
    void practiceResume_onlyEarlierRoundsOfTheSameGroupReachTheModel() throws Exception {
        UUID previous = analyzedPractice();
        closeWithNote(previous, "지난 회차에서 숨을 길게 쉬었어요", "호흡의 끝", "한 번 천천히 말해 보기");
        UUID unrelated = analyzedPractice();
        closeWithNote(unrelated, "다른 장면의 비밀", "무관한 노트", "무관한 제안");
        UUID current = analyzedPractice();
        jdbc.update("UPDATE practices SET root_id=?,ordinal=2 WHERE id=?", previous, current);
        // 숨긴 묶음에서도 이어하기는 된다. 숨김은 기록 목록의 표시만 바꾼다.
        jdbc.update("UPDATE practices SET hidden_at=now() WHERE id=?", previous);
        coach.says("질문");

        startPractice(current);

        assertThat(coach.lastActorBlock())
                .contains("지난 회차에서 숨을 길게 쉬었어요", "호흡의 끝", "제안: 한 번 천천히 말해 보기")
                .doesNotContain("다른 장면의 비밀", "무관한 노트", "무관한 제안", "해보기로 했지만 아직 안 해본 것");
    }

    @Test
    @DisplayName("practice.resume: 연습 루프 회차는 목표·이유·아니라고 한 것·제안을 한 줄로 다음 회차에 넘긴다 (SOMA-602)")
    void practiceResume_loopRoundCarriesGoalReasonCorrectionAndSuggestion() throws Exception {
        UUID previous = analyzedPractice();
        UUID conversation = insertConversation(previous, List.of(
                "지난번엔 엄마를 끝까지 보기로 했어요.", "렌즈 본 거예요",
                "그러면 제가 잘못 봤어요.", "트라우마 때문에 마주하기 어려워서 일부러 돌렸어",
                "그대로 적어 둘게요."));
        jdbc.update("UPDATE coach_conversations SET status='closed',state=CAST(? AS jsonb) WHERE id=?", """
                {"practice_loop":{"design":"이번 목표: 엄마를 끝까지 보기\\n버릇: 고개를 크게 돌림 | 곳1: x\\n다음 테이크: 손을 꽉 쥐기",
                 "statuses":["","배우의 말: 정정\\n피할 것: 시선\\n할 일: 내려놓기","배우의 말: 선택 설명\\n할 일: 마무리2"]}}""",
                conversation);
        jdbc.update("UPDATE practices SET stage='closed',close_reason='conversation_closed' WHERE id=?", previous);
        jdbc.update("""
                INSERT INTO coach_notes(id,conversation_id,format,kind,title,next_take,source_revision)
                VALUES (?,?,'v2','action','고개를 크게 돌림','손을 꽉 쥐기',0)
                """, UUID.randomUUID(), conversation);
        UUID current = analyzedPractice();
        jdbc.update("UPDATE practices SET root_id=?,ordinal=2 WHERE id=?", previous, current);
        coach.says("질문");

        startPractice(current);

        assertThat(coach.lastActorBlock()).contains("목표 엄마를 끝까지 보기", "버릇 고개를 크게 돌림",
                "이유: \"트라우마 때문에 마주하기 어려워서 일부러 돌렸어\"", "아니라고 한 것: 시선", "제안: 손을 꽉 쥐기");
    }

    @Test
    @DisplayName("practice.resume: 대화가 여럿이던 옛 연습에서 앞선 대화에 남은 노트도 다음 회차의 참고 맥락에 남는다")
    void practiceResume_keepsAnOlderNoteWhenTheLatestMigratedConversationHasNone() throws Exception {
        UUID previous = com.acttub.actingapi.support.MovedLegacyPractice.practice(jdbc, user, "videos/previous.mp4");
        com.acttub.actingapi.support.MovedLegacyPractice.earlierConversation(jdbc, previous, """
                {"id":"%s","summary_id":null,"status":"closed","close_reason":null,"state_revision":0,
                 "created_at":"2026-08-15T00:00:00+00:00","messages":[],
                 "note":{"id":"%s","report_type":"analysis","source_revision":0,"created_at":"2026-08-15T00:10:00+00:00",
                         "report":%s}}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), REPORT_BODY));
        com.acttub.actingapi.support.MovedLegacyPractice.latestConversation(jdbc, previous, "2026-08-15 00:20:00+00");
        JsonNode visibleNote = successful(get("/v2/practices/{id}/note", previous).header("Authorization", bearer()));
        assertThat(LenientJson.asText(visibleNote.at("/report/title"))).isEqualTo("생성된 리포트");
        UUID current = analyzedPractice();
        jdbc.update("UPDATE practices SET root_id=?,ordinal=2 WHERE id=?", previous, current);
        coach.says("질문");

        startPractice(current);

        assertThat(coach.lastActorBlock()).contains("생성된 리포트", "다음: 방향");
    }

    private void closeWithNote(UUID practice, String actorText, String title, String nextTake) {
        UUID conversation = insertConversation(practice, List.of("어떤 느낌이었나요", actorText));
        jdbc.update("UPDATE coach_conversations SET status='closed' WHERE id=?", conversation);
        jdbc.update("UPDATE practices SET stage='closed',close_reason='conversation_closed' WHERE id=?", practice);
        jdbc.update("""
                INSERT INTO coach_notes(id,conversation_id,format,kind,title,next_take,source_revision)
                VALUES (?,?,'v2','action',?,?,0)
                """, UUID.randomUUID(), conversation, title, nextTake);
    }

    private UUID analyzedPractice() {
        UUID video = UUID.randomUUID();
        UUID practice = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, video, user, "videos/" + video + ".mp4");
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,
                                      blockage_kind,sub_branch,situation)
                VALUES (?,?,?,?,1,'conversing','three_layers_v1','분석','캐릭터 분석','문 앞에서 돌아선다')
                """, practice, user, video, practice);
        jdbc.update("""
                INSERT INTO analyses(id,practice_id,format,status,model,record,completed_at)
                VALUES (?,?,'legacy','ready','test-model',CAST(? AS jsonb),now())
                """, UUID.randomUUID(), practice,
                "{\"scene_summary\":\"문 앞에서 돌아선다.\",\"observations\":" + OBSERVATIONS + ",\"uncertainties\":[]}");
        return practice;
    }

    private JsonNode startPractice(UUID practice) throws Exception {
        return successful(post("/v2/coach/start")
                .contentType(MediaType.APPLICATION_JSON).header("Authorization", bearer())
                .content(mapper.writeValueAsString(Map.of("practice_id", practice, "request_id", UUID.randomUUID()))));
    }

    private static Map<String, Object> profile(String experience) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", NAME);
        body.put("gender", "female");
        body.put("birth_date", "2001-03-14");
        body.put("directions", List.of("media"));
        body.put("experience", experience);
        body.put("goal", "professional");
        return body;
    }

    /** 설정 화면이 하듯 HTTP 로 저장한다. */
    private void saveProfile(Map<String, Object> body) throws Exception {
        assertThat(mvc.perform(put("/v2/me/profile")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    private void rememberGoal() {
        jdbc.update("""
                INSERT INTO actor_memories(id,user_id,field,value,written_by)
                VALUES (?,?,'goal','입시 합격','actor')
                """, UUID.randomUUID(), user);
    }

    private UUID structuredPractice() {
        UUID practice = analyzedPractice();
        UUID analysis = jdbc.queryForObject("SELECT id FROM analyses WHERE practice_id=?", UUID.class, practice);
        var record = (tools.jackson.databind.node.ObjectNode) mapper.readTree(getClass().getResourceAsStream("/coaching/record.json"));
        record.put("record_id", analysis.toString());
        jdbc.update("UPDATE analyses SET format='video_record_v1',record=CAST(? AS jsonb) WHERE practice_id=?", record.toString(), practice);
        return practice;
    }

    private UUID insertConversation(UUID practice, List<String> messages) {
        UUID conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO coach_conversations(id,practice_id,start_request_id,status) VALUES (?,?,?,'open')",
                conversation, practice, UUID.randomUUID());
        for (int i = 0; i < messages.size(); i++) {
            jdbc.update("INSERT INTO coach_messages(id,conversation_id,turn_index,role,text) VALUES (?,?,?,?,?)",
                    UUID.randomUUID(), conversation, i, i % 2 == 0 ? "ai" : "actor", messages.get(i));
        }
        return conversation;
    }

    private JsonNode successful(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus())
                .as(response.getContentAsString() + " reported=" + failures.reports().stream()
                        .map(report -> "[" + report.context() + "] " + report.failure().getClass().getSimpleName() + ": " + report.failure().getMessage()
                                + " @ " + java.util.Arrays.stream(report.failure().getStackTrace()).limit(4)
                                        .map(StackTraceElement::toString).toList()
)
                        .toList())
                .isEqualTo(200);
        return mapper.readTree(response.getContentAsString());
    }

    private String bearer() {
        return "Bearer " + jwt.issueAccessToken(user).value();
    }

    @TestConfiguration
    static class CoachFixture {
        @Bean
        ScriptedCoach scriptedCoach() {
            return new ScriptedCoach();
        }
    }
}
