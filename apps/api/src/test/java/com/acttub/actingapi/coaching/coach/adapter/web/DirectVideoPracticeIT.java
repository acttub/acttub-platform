package com.acttub.actingapi.coaching.coach.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.coaching.coach.adapter.db.CoachStorageFixtures;
import com.acttub.actingapi.coaching.coach.app.CoachVideoSource;
import com.acttub.actingapi.coaching.coach.app.TestDirectVideoCoach;
import com.acttub.actingapi.coaching.coach.app.DirectVideoCoach;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.acttub.actingapi.platform.json.LenientJson;

/** 새 저장소·HTTP·프로필을 실제로 연결하고 외부 영상/모델 경계만 대체한다. */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import(DirectVideoPracticeIT.Fixture.class)
class DirectVideoPracticeIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired CoachVideoSource videos;
    @Autowired DirectVideoModel model;
    @Autowired RecordingLlmTelemetry telemetry;
    @MockitoBean ObjectStorage storage;
    @MockitoBean TextGenerator text;
    UUID user;
    String bearer;
    CoachStorageFixtures fixtures;
    final DirectVideoModel.Video file = new DirectVideoModel.Video("files/test", "gemini://test", "video/mp4");

    @BeforeEach void prepare() {
        jdbc.execute("TRUNCATE users RESTART IDENTITY CASCADE");
        fixtures = new CoachStorageFixtures(jdbc);
        user = fixtures.insertUser();
        AccountFixtures.passGate(jdbc, user);
        bearer = "Bearer " + jwt.issueAccessToken(user).value();
        reset(model);
        telemetry.clear();
        when(storage.downloadToPath(anyString(), any())).thenAnswer(call -> {
            Files.writeString(call.getArgument(1, Path.class), "test video");
            return new StoredObjectMetadata(10, "video/mp4", "etag");
        });
        when(model.upload(any(), anyString())).thenReturn(file);
        when(model.ready(file)).thenReturn(true);
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"intention\"]}");
        when(model.reply(eq(file), anyList(), anyString())).thenReturn("영상에서 상대를 붙잡는 흐름이 보여요.");
        when(text.generate(anyString(), anyString())).thenThrow(new IllegalStateException("note model unavailable"));
    }

    @Test void rejectedOpeningClosesStoredConversationAndPracticeWithoutANote() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        // 목적이 있어도 입력 거절을 목적별 정리로 세지 않는다.
        jdbc.update("UPDATE practices SET session_purpose='stuck' WHERE id=?", practice);
        when(model.reply(eq(file), anyList(), anyString())).thenReturn(
                "<설계>영상: 연기 아님: 검은 화면</설계><코치>지어낸 코칭</코치>");
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", UUID.randomUUID()));
        assertThat(LenientJson.asText(opened.at("/conversation/status"))).isEqualTo("closed");
        assertStoredCloseReason(opened, "input_rejected");
        assertThat(LenientJson.asLong(opened.at("/conversation/revision"))).isEqualTo(1);
        assertThat(LenientJson.asText(opened.path("message"))).contains("연기 장면", "다시 올려").doesNotContain("지어낸");
        assertThat(opened.path("note").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT stage FROM practices WHERE id=?", String.class, practice)).isEqualTo("closed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM coach_notes", Integer.class)).isZero();
        String conversation = LenientJson.asText(opened.at("/conversation/id"));
        var response = mvc.perform(post("/v2/coach/reply").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "conversation_id", conversation, "request_id", UUID.randomUUID(), "text", "아무 말"))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(LenientJson.asText(json.readTree(response.getContentAsString()).path("detail"))).isEqualTo("conversation_closed");
        verify(model, times(1)).reply(eq(file), anyList(), anyString());
        verifyNoInteractions(text);
    }

    @Test void tooShortOpeningClosesWithoutUploadingVideoOrMakingNote() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        jdbc.update("UPDATE videos SET duration_ms=1300 WHERE id=(SELECT video_id FROM practices WHERE id=?)", practice);
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", UUID.randomUUID()));
        assertThat(LenientJson.asText(opened.at("/conversation/status"))).isEqualTo("closed");
        assertStoredCloseReason(opened, "input_rejected");
        assertThat(opened.path("note").isNull()).isTrue();
        verifyNoInteractions(model, text);
    }

    @Test void silentAudioClosesConversationWithoutANoteOrAFakeNonActingClaim() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        when(model.inspect(any())).thenReturn(new DirectVideoModel.InputInspection(true, null, false));
        UUID request = UUID.randomUUID();
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", request));
        assertThat(LenientJson.asText(opened.at("/conversation/status"))).isEqualTo("closed");
        assertStoredCloseReason(opened, "input_rejected");
        assertThat(LenientJson.asLong(opened.at("/conversation/revision"))).isEqualTo(1);
        assertThat(LenientJson.asText(opened.path("message"))).contains("소리를 들을 수 없어요", "다시 올려").doesNotContain("연기 장면");
        assertThat(opened.path("note").isNull()).isTrue();
        assertThat(jdbc.queryForObject("SELECT stage FROM practices WHERE id=?", String.class, practice)).isEqualTo("closed");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM coach_notes", Integer.class)).isZero();
        String conversation = LenientJson.asText(opened.at("/conversation/id"));
        JsonNode state = json.readTree(jdbc.queryForObject("SELECT state::text FROM coach_conversations WHERE id=?",
                String.class, UUID.fromString(conversation)));
        assertThat(LenientJson.asText(state.at("/practice_loop/input_issue"))).isEqualTo("silent_audio");
        assertThat(state.at("/practice_loop/not_acting").isMissingNode()).isTrue();
        var restarted = mvc.perform(post("/v2/coach/start").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "practice_id", practice, "request_id", request)))).andReturn().getResponse();
        assertThat(restarted.getStatus()).isEqualTo(409);
        assertThat(LenientJson.asText(json.readTree(restarted.getContentAsString()).path("detail"))).isEqualTo("conversation_closed");
        var response = mvc.perform(post("/v2/coach/reply").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "conversation_id", conversation, "request_id", UUID.randomUUID(), "text", "아무 말"))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(LenientJson.asText(json.readTree(response.getContentAsString()).path("detail"))).isEqualTo("conversation_closed");
        verify(model, never()).upload(any(), anyString());
        verify(model, never()).upload(any(), anyString(), any());
        verify(model, never()).reply(any(), anyList(), anyString());
        verifyNoInteractions(text);
    }

    @Test void audioDecodeFailureCannotSaveAReplyNoteOrFalseRejection() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        when(model.inspect(any())).thenThrow(new IllegalStateException("audio signal inspection failed"));
        var response = mvc.perform(post("/v2/coach/start").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "practice_id", practice, "request_id", UUID.randomUUID())))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(LenientJson.asText(json.readTree(response.getContentAsString()).path("detail"))).isEqualTo("coach_response_unavailable");
        assertThat(jdbc.queryForObject("SELECT stage FROM practices WHERE id=?", String.class, practice)).isEqualTo("conversing");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM coach_notes", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT state::text FROM coach_conversations", String.class))
                .allSatisfy(value -> { if (value != null) assertThat(value).doesNotContain("input_issue", "not_acting"); });
        verify(model, never()).upload(any(), anyString());
        verify(model, never()).upload(any(), anyString(), any());
        verify(model, never()).reply(any(), anyList(), anyString());
        verifyNoInteractions(text);
    }

    @Test void newPracticeUsesItsVideoAndCurrentProfileWithoutPersistingProfile() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        jdbc.update("INSERT INTO actor_memories(id,user_id,field,value,written_by) VALUES (?,?,'goal','오디션 준비','actor')",
                UUID.randomUUID(), user);
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", UUID.randomUUID()));
        String conversation = LenientJson.asText(opened.at("/conversation/id"));
        jdbc.update("UPDATE user_profiles SET experience='over_5y' WHERE user_id=?", user);
        JsonNode next = postJson("/v2/coach/reply", Map.of("conversation_id", conversation,
                "request_id", UUID.randomUUID(), "text", "상대를 붙잡고 싶어요"));
        assertThat(next.at("/conversation/messages")).hasSize(3);
        var prompts = ArgumentCaptor.forClass(String.class);
        verify(model, times(2)).reply(eq(file), anyList(), prompts.capture());
        assertThat(prompts.getAllValues().getFirst()).contains("테스트 배우", "1–3년", "오디션 준비", "영상 근거가 아니다");
        assertThat(prompts.getAllValues().getLast()).contains("5년 이상").doesNotContain("1–3년");
        assertThat(telemetry.calls()).allSatisfy(call -> assertThat(call.input()).doesNotContain("테스트 배우"));
        // 분류 AI가 "그만"을 그만으로 고른다.
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"stop\"]}");
        var ended = postJson("/v2/coach/reply", Map.of("conversation_id", conversation,
                "request_id", UUID.randomUUID(), "text", "그만"));
        assertThat(LenientJson.asText(ended.at("/conversation/status"))).isEqualTo("closed");
        assertThat(LenientJson.asText(ended.at("/conversation/close_reason"))).isEqualTo("user_ended");
        assertThat(LenientJson.asText(ended.at("/note/report/schema_version"))).isEqualTo("acttub.public_practice_note.v1");
        for (String tableColumn : List.of("coach_conversations.state", "coach_notes.legacy_report")) {
            String[] parts = tableColumn.split("\\.");
            assertThat(jdbc.queryForList("SELECT " + parts[1] + "::text FROM " + parts[0], String.class))
                    .allSatisfy(value -> assertThat(value).doesNotContain("테스트 배우", "5년 이상"));
        }
        // "그만"은 분류 AI가 그만으로 고르고 코드가 끝으로 정해 영상을 올리지 않는다(시작·둘째 답 두 번만 올림).
        verify(model, times(2)).delete(file);
    }

    @Test void practiceVideoComesOnlyFromTheRoundAndNeverFromAPurgedOrForeignVideo() {
        UUID legacy = UUID.randomUUID();
        assertThat(videos.find(user, legacy)).as("대화는 practices 만 가리킨다").isNull();
        practice(legacy);
        var video = videos.find(user, legacy);
        assertThat(video.objectKey()).startsWith("videos/");
        assertThat(video.etag()).isEqualTo("etag");
        assertThat(videos.find(UUID.randomUUID(), legacy)).isNull();
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=(SELECT video_id FROM practices WHERE id=?)", legacy);
        assertThat(videos.find(user, legacy)).isNull();
    }

    @Test void finishingTheQuestionLoopStillStoresExhaustedAndReplaysIt() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", UUID.randomUUID()));
        UUID conversation = UUID.fromString(LenientJson.asText(opened.at("/conversation/id")));
        jdbc.update("UPDATE coach_conversations SET state=jsonb_set(state,'{practice_loop,statuses}',CAST(? AS jsonb)) WHERE id=?",
                "[\"할 일: 정리하기\"]", conversation);
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"answered\",\"ack\"]}");
        Map<String, Object> reply = Map.of("conversation_id", conversation, "request_id", UUID.randomUUID(), "text", "네 알겠어요");
        JsonNode closed = postJson("/v2/coach/reply", reply);
        assertStoredCloseReason(closed, "exhausted");
        assertStoredCloseReason(postJson("/v2/coach/reply", reply), "exhausted");
    }

    @Test void wrappingForTheCoachingPurposeStoresPurposeClosedAndReplaysIt() throws Exception {
        UUID practice = practice(UUID.randomUUID());
        jdbc.update("UPDATE practices SET session_purpose='stuck' WHERE id=?", practice);
        JsonNode opened = postJson("/v2/coach/start", Map.of("practice_id", practice, "request_id", UUID.randomUUID()));
        UUID conversation = UUID.fromString(LenientJson.asText(opened.at("/conversation/id")));
        jdbc.update("UPDATE coach_conversations SET state=jsonb_set(state,'{purpose_loop,step}','3'::jsonb) WHERE id=?", conversation);
        when(model.classify(anyList(), anyString(), anyList())).thenReturn("{\"signals\":[\"answered\"]}");
        when(model.reply(eq(file), anyList(), anyString())).thenReturn("상대를 붙잡듯 말해 봐도 좋아요.\n<다음 테이크>붙잡듯 말하기</다음 테이크>");
        Map<String, Object> reply = Map.of("conversation_id", conversation, "request_id", UUID.randomUUID(), "text", "붙잡듯 말하기");
        JsonNode closed = postJson("/v2/coach/reply", reply);
        assertStoredCloseReason(closed, "purpose_closed");
        assertStoredCloseReason(postJson("/v2/coach/reply", reply), "purpose_closed");
    }

    private void assertStoredCloseReason(JsonNode result, String expected) throws Exception {
        UUID conversation = UUID.fromString(LenientJson.asText(result.at("/conversation/id")));
        assertThat(LenientJson.asText(result.at("/conversation/status"))).isEqualTo("closed");
        assertThat(LenientJson.asText(result.at("/conversation/close_reason"))).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT close_reason FROM coach_conversations WHERE id=?", String.class, conversation))
                .isEqualTo(expected);
        var response = mvc.perform(get("/v2/coach/conversations/{id}", conversation).header("Authorization", bearer))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(LenientJson.asText(json.readTree(response.getContentAsString()).path("close_reason"))).isEqualTo(expected);
    }

    private UUID practice(UUID id) {
        UUID video = UUID.randomUUID();
        jdbc.update("INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms) VALUES (?,?,?,'video/mp4',10,8000)",
                video, user, "videos/" + video);
        jdbc.update("""
                INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,
                                           duration_ms,expires_at,video_id,etag,finalized_at)
                VALUES (?,?,'finalized','s3',?,'video/mp4',10,8000,now(),?,'etag',now())
                """, UUID.randomUUID(), user, "videos/" + video, video);
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'conversing','three_layers_v1','그 외','그 외')
                """, id, user, video, id);
        jdbc.update("""
                INSERT INTO analyses(id,practice_id,format,status,model,record,completed_at)
                VALUES (?,?,'legacy','ready','test','{"scene_summary":"","observations":[],"uncertainties":[]}',now())
                """, UUID.randomUUID(), id);
        return id;
    }

    private JsonNode postJson(String path, Map<String, Object> body) throws Exception {
        var response = mvc.perform(post(path).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    @TestConfiguration static class Fixture {
        @Bean DirectVideoModel directVideoModel() { return mock(DirectVideoModel.class); }
        @Bean @Primary RecordingLlmTelemetry recordingTelemetry() { return new RecordingLlmTelemetry(); }
        @Bean DirectVideoCoach directVideoCoach(DirectVideoModel model, CoachVideoSource videos, ObjectStorage storage,
                FailureReporter failures, RecordingLlmTelemetry telemetry) {
            return TestDirectVideoCoach.of(model, videos, storage, failures, telemetry).build();
        }
    }
}
