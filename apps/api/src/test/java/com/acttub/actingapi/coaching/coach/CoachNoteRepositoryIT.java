package com.acttub.actingapi.coaching.coach;

import static com.acttub.actingapi.coaching.coach.CoachStoreFixture.GATE_TRANSACTION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.coaching.coach.CoachStoreFixture.Race;
import com.acttub.actingapi.coaching.coach.CoachStoreFixture.Sent;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.NewNote;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.NoteView;
import com.acttub.actingapi.coaching.coach.app.ConversationRepository.Saved;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 코치 대화 저장소의 노트 쪽(닫는 답과 함께 만들기·고쳐 쓰기·대사별 메모·읽기)이 내는 결과·경합·문장을 고정한다. HTTP 의 노트 생성과
 * 조회는 {@link CoachConversationIT}, 평가가 실린 조회는 {@link NoteRatingIT} 가 본다.
 */
@CoachStoreTest
class CoachNoteRepositoryIT {
    private static final String OWNER = "select coach_conversations,practices";
    private static final String USER_LOCK = "select users for update";
    private static final String MESSAGES = "select coach_messages";
    private static final String NOTE = "select coach_conversations,coach_notes";

    @Autowired
    CoachStoreFixture.Tools tools;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwt;

    @Autowired
    ConversationRepository conversations;

    /** 나노초까지 있는 시각 — 저장은 마이크로초로 반올림된다. */
    private final Instant now = Instant.parse("2026-11-26T03:00:00.123456789Z");
    private final Instant stored = Instant.parse("2026-11-26T03:00:00.123457Z");

    private UUID member;
    private UUID practice;
    private UUID conversation;

    @BeforeEach
    void setUp() {
        tools.reset();
        member = tools.member();
        practice = tools.practice(member);
        conversation = tools.conversation(practice);
    }

    @Test
    @DisplayName("닫는 답: 노트를 답과 함께 만든다 — 글 칸과 jsonb 칸이 넘긴 값 그대로이고 만든 시각은 넘긴 시각, 대사별 메모는 빈 배열이다. 옛 원문 칸은 SQL NULL 이 아니라 JSON null 이다")
    void theClosingReplySavesTheNote() throws Exception {
        assertThat(close(note("붙잡는 순간", "시선을 두고 찍어보세요", 5), now)).isNotNull();

        NoteView saved = conversations.note(member, practice);
        assertThat(saved.conversationId()).isEqualTo(conversation);
        assertThat(saved.format()).isEqualTo("v2");
        assertThat(saved.kind()).isEqualTo("action");
        assertThat(saved.title()).isEqualTo("붙잡는 순간");
        assertThat(saved.summaryQuotes()).isEqualTo(mapper.readTree("[{\"quote\":\"가지 마\",\"kind\":\"actor\",\"source_ref\":\"turn:1\"}]"));
        assertThat(saved.nextTake()).isEqualTo("시선을 두고 찍어보세요");
        assertThat(saved.actorWords()).isEqualTo(mapper.readTree("[]"));
        assertThat(saved.corrections()).isEqualTo(mapper.readTree("[\"화난 게 아니에요\"]"));
        assertThat(saved.tags()).isEqualTo(mapper.readTree("[]"));
        assertThat(saved.fallback()).isFalse();
        assertThat(saved.sourceRevision()).isEqualTo(5);
        assertThat(saved.legacyReport().isNull()).as("JSON null 로 읽힌다").isTrue();
        assertThat(saved.createdAt()).isEqualTo(stored);
        assertThat(saved.lineNotes()).isEqualTo(mapper.readTree("[]"));
        assertThat(jdbc.queryForMap("""
                SELECT id,legacy_report IS NULL AS sql_null,jsonb_typeof(legacy_report) AS report_type,
                       summary_quotes::text AS quotes,line_notes::text AS line_notes
                FROM coach_notes
                """))
                .containsEntry("id", saved.id()).containsEntry("sql_null", false).containsEntry("report_type", "null")
                .containsEntry("quotes", "[{\"kind\": \"actor\", \"quote\": \"가지 마\", \"source_ref\": \"turn:1\"}]").containsEntry("line_notes", "[]");
    }

    @Test
    @DisplayName("닫으며 시작한 대화도 첫 말과 함께 노트를 만든다. 제목·다음 제안이 없으면 NULL 이다. 이미 턴이 있으면 노트도 쓰지 않는다")
    void theClosingOpeningSavesTheNote() throws Exception {
        UUID opened = conversations.open(tools.practice(member), UUID.randomUUID(), now);
        conversations.saveOpening(opened, "오늘은 여기까지 해요", null, "exhausted",
                new NewNote("record_only", null, mapper.readTree("[]"), null, mapper.readTree("[]"), 1), now);
        conversations.saveOpening(opened, "다시 온 첫 말", null, "exhausted", note("늦은 노트", "y", 2), now.plusSeconds(5));

        assertThat(jdbc.queryForMap("SELECT kind,title,next_take,source_revision FROM coach_notes WHERE conversation_id=?", opened))
                .containsEntry("kind", "record_only").containsEntry("title", null).containsEntry("next_take", null)
                .containsEntry("source_revision", 1);
    }

    @Test
    @DisplayName("노트와 답은 함께 남거나 함께 남지 않는다: 노트를 쓰지 못하면 대화는 열린 채이고 답도 없다. 낡은 revision·활성이 아닌 주인·노트가 없는 닫기는 노트를 만들지 않는다")
    void theNoteAndTheReplyStandOrFallTogether() throws Exception {
        conversations.reopen(conversation, 4, null, now);
        NewNote unknownKind = new NewNote("unknown", "제목", mapper.readTree("[]"), null, mapper.readTree("[]"), 6);
        assertThatThrownBy(() -> append(5, unknownKind, now)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForMap("SELECT status,state_revision FROM coach_conversations WHERE id=?", conversation))
                .containsEntry("status", "open").containsEntry("state_revision", 5);
        assertThat(tools.count("coach_messages")).isZero();

        assertThat(append(4, note("낡은 노트", "y", 5), now)).as("낡은 revision").isNull();
        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", member);
        assertThatThrownBy(() -> append(5, note("늦은 노트", "y", 6), now)).isInstanceOf(ConversationRepository.OwnerNotActive.class);
        jdbc.update("UPDATE users SET status='active',deactivated_at=NULL WHERE id=?", member);
        assertThat(append(5, null, now)).isNotNull();
        assertThat(tools.count("coach_notes")).isZero();
    }

    @Test
    @DisplayName("saveLineNotes: 그 대화의 노트에 대사별 메모를 통째로 갈아 끼운다. 다른 칸은 그대로다. 노트가 없으면 아무것도 쓰지 않는다")
    void saveLineNotesReplacesTheWholeValue() throws Exception {
        conversations.saveLineNotes(conversation, mapper.readTree("[{\"line\":\"없는 노트\"}]"));
        assertThat(tools.count("coach_notes")).isZero();
        close(note("붙잡는 순간", "시선을 두고 찍어보세요", 5), now);

        conversations.saveLineNotes(conversation,
                mapper.readTree("[{\"line\":\"가지 마\",\"seen\":\"손이 먼저 나갔다\",\"try\":\"한 박자 늦게\"}]"));

        NoteView read = conversations.note(member, practice);
        assertThat(read.lineNotes())
                .isEqualTo(mapper.readTree("[{\"line\":\"가지 마\",\"seen\":\"손이 먼저 나갔다\",\"try\":\"한 박자 늦게\"}]"));
        assertThat(read.title()).isEqualTo("붙잡는 순간");
        assertThat(read.createdAt()).isEqualTo(stored);
        assertThat(jdbc.queryForObject("SELECT line_notes::text FROM coach_notes", String.class))
                .isEqualTo("[{\"try\": \"한 박자 늦게\", \"line\": \"가지 마\", \"seen\": \"손이 먼저 나갔다\"}]");
    }

    @Test
    @DisplayName("이어 가던 대화가 다시 닫히면 있던 노트의 id 와 만든 시각을 지키며 내용을 새것으로 고치고 대사별 메모를 비운다. 옛 원문도 JSON null 로 덮는다. 새 노트 없이 닫히면 있던 노트가 그대로 남는다")
    void closingAgainRewritesTheSameRow() throws Exception {
        long revision = close(note("처음 제목", "처음 제안", 5), now).revision();
        NoteView first = conversations.note(member, practice);
        conversations.saveLineNotes(conversation, mapper.readTree("[{\"line\":\"가지 마\"}]"));
        jdbc.update("""
                UPDATE coach_notes SET format='legacy',fallback=true,actor_words='["옛 말"]',tags='["시선"]',legacy_report='{"title":"원문"}'
                """);

        conversations.reopen(conversation, revision, null, now.plusSeconds(30));
        append(revision + 1, new NewNote("observation", null, mapper.readTree("[]"), null, mapper.readTree("[]"), revision + 2),
                now.plusSeconds(60));

        NoteView second = conversations.note(member, practice);
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.createdAt()).as("만든 시각은 그대로다").isEqualTo(stored);
        assertThat(second.format()).isEqualTo("v2");
        assertThat(second.kind()).isEqualTo("observation");
        assertThat(second.title()).isNull();
        assertThat(second.nextTake()).isNull();
        assertThat(second.summaryQuotes()).isEqualTo(mapper.readTree("[]"));
        assertThat(second.actorWords()).isEqualTo(mapper.readTree("[]"));
        assertThat(second.tags()).isEqualTo(mapper.readTree("[]"));
        assertThat(second.fallback()).isFalse();
        assertThat(second.sourceRevision()).isEqualTo(revision + 2);
        assertThat(second.legacyReport().isNull()).isTrue();
        assertThat(second.lineNotes()).isEqualTo(mapper.readTree("[]"));
        assertThat(jdbc.queryForMap("SELECT legacy_report IS NULL AS sql_null,jsonb_typeof(legacy_report) AS report_type FROM coach_notes"))
                .containsEntry("sql_null", false).containsEntry("report_type", "null");
        assertThat(tools.count("coach_notes")).isEqualTo(1);

        conversations.reopen(conversation, revision + 2, null, now.plusSeconds(90));
        append(revision + 3, null, now.plusSeconds(120));
        assertThat(conversations.note(member, practice)).as("새로 정리한 것이 없다").isEqualTo(second);
    }

    @Test
    @DisplayName("note: 내 회차의 노트를 읽는다. 남의 회차·노트가 없는 회차·없는 회차는 null 이다")
    void noteReadsMyPracticeOnly() {
        UUID quiet = tools.practice(member);
        tools.conversation(quiet);
        close(note("붙잡는 순간", "시선을 두고 찍어보세요", 5), now);

        assertThat(conversations.note(member, practice).title()).isEqualTo("붙잡는 순간");
        assertThat(conversations.note(tools.member(), practice)).isNull();
        assertThat(conversations.note(member, quiet)).isNull();
        assertThat(conversations.note(member, UUID.randomUUID())).isNull();
    }

    // ---- 경합 ----

    @Test
    @DisplayName("같은 대화를 두 요청이 함께 닫으면 뒤의 것이 주인의 사용자 행에서 기다렸다가 아무것도 쓰지 않는다 — 노트는 앞의 것 하나다")
    void twoClosingRepliesAtOnce() throws Exception {
        conversations.reopen(conversation, 4, null, now);
        Race<Saved, Saved> race = tools.race(
                () -> append(5, note("앞의 노트", "앞의 제안", 6), now),
                () -> append(5, note("뒤의 노트", "뒤의 제안", 6), now.plusSeconds(1)),
                "from users");

        assertThat(race.first()).isNotNull();
        assertThat(race.second()).isNull();
        assertThat(jdbc.queryForList("SELECT title FROM coach_notes", String.class)).containsExactly("앞의 노트");
    }

    // ---- 문장과 트랜잭션 ----

    @Test
    @DisplayName("포트 메서드마다 나가는 문장의 수와 종류, 새로 여는 트랜잭션 수. 노트 읽기는 연습 화면이 싣는 경로다")
    void eachPortMethodSendsTheseStatements() throws Exception {
        UUID quiet = tools.practice(member);
        conversations.reopen(conversation, 4, null, now);

        assertThat(tools.sent(() -> append(5, note("붙잡는 순간", "제안", 6), now))).as("노트는 닫는 답의 트랜잭션에 문장 하나를 더한다")
                .isEqualTo(new Sent(1, List.of(OWNER, USER_LOCK, OWNER, "select coach_conversations for update", MESSAGES,
                        "insert coach_messages", "insert coach_messages", "update coach_conversations",
                        "update coach_conversations,practices", "insert coach_notes", MESSAGES)));
        assertThat(tools.sent(() -> {
            conversations.saveLineNotes(conversation, mapper.readTree("[]"));
            return null;
        })).isEqualTo(new Sent(1, List.of("update coach_notes")));
        assertThat(tools.sent(() -> conversations.note(member, practice))).as("노트 읽기 — 요청이 많은 경로")
                .isEqualTo(new Sent(0, List.of("select practices", NOTE)));
        assertThat(tools.sent(() -> conversations.note(member, quiet))).as("노트가 없으면 옛 노트를 찾는다")
                .isEqualTo(new Sent(0, List.of("select practices", NOTE, "select practices")));

        tools.passGate(member);
        String bearer = "Bearer " + jwt.issueAccessToken(member).value();
        Sent read = tools.sent(() -> {
            var response = mvc.perform(get("/v2/practices/{id}/note", practice).header("Authorization", bearer))
                    .andReturn().getResponse();
            assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
            JsonNode body = mapper.readTree(response.getContentAsString());
            assertThat(body.path("my_rating").isNull()).isTrue();
            return body;
        });
        assertThat(read.after("select practices")).as("연습 화면의 노트 읽기(게이트 뒤)")
                .isEqualTo(new Sent(GATE_TRANSACTION, List.of("select practices", NOTE, "select note_ratings")));
    }

    /** 닫혀 있는 대화를 다시 열어 한 번 더 답하고 닫는다. */
    private Saved close(NewNote note, Instant at) {
        conversations.reopen(conversation, 4, null, at);
        return append(5, note, at);
    }

    private Saved append(long revision, NewNote note, Instant at) {
        return conversations.appendTurn(conversation, revision, UUID.randomUUID(), "지문", "그만할게요", "오늘은 여기까지 해요", null, "closed",
                "user_ended", note, at);
    }

    private NewNote note(String title, String nextTake, long sourceRevision) {
        return new NewNote("action", title, mapper.readTree("[{\"quote\":\"가지 마\",\"kind\":\"actor\",\"source_ref\":\"turn:1\"}]"), nextTake,
                mapper.readTree("[\"화난 게 아니에요\"]"), sourceRevision);
    }
}
