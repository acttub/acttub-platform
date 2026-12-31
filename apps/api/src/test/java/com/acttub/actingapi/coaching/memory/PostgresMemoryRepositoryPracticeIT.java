package com.acttub.actingapi.coaching.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.PriorContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 0.1.0 이어하기의 장면 이력 — 같은 묶음 앞 회차의 노트를 차수별 한 줄로 싣는다 (practice.resume). 노트가 없는 회차,
 * 제목 없는 노트, 제목만 있는 옛 카드는 줄을 만들지 않는다. 옛 형식 노트(옛 카드)는 원문에서 줄과 "해 보기로 했지만 아직
 * 안 해본 것"을 꺼낸다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
@Import(RecordingFailureReporter.Fixture.class)
class PostgresMemoryRepositoryPracticeIT {

    private static final UUID OPERATION = UUID.fromString("99999999-8888-7777-6666-555555555555");

    @Autowired
    PostgresMemoryRepository repository;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    RecordingFailureReporter failureReporter;

    private UUID member;
    private UUID root;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        member = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", member);
        root = null;
    }

    @Test
    void sceneHistoryHasOneLinePerRoundWithATitledNote() {
        UUID first = round(1);
        note(first, "v2", "첫 노트", " ", null);
        round(2);
        UUID third = round(3);
        note(third, "legacy", null, null, "{\"report_type\":\"analysis\",\"title\":\" \"}");
        UUID fourth = round(4);
        note(fourth, "v2", "넷째 노트", "손을 쥐고 다시", null);
        UUID fifth = round(5);
        note(fifth, "v2", " ", "제안만 있음", null);
        UUID current = round(6);

        PriorContext context = repository.priorForPractice(member, current, null);

        assertThat(context.sceneHistory()).containsExactly("1차: 첫 노트", "4차: 넷째 노트 — 제안: 손을 쥐고 다시");
        assertThat(context.pendingTakes()).isEmpty();
    }

    @Test
    void lastSixTurnsKeepTheirOrderAndClipByCodePoint() {
        UUID previous = round(1);
        note(previous, "v2", "첫 노트", null, null);
        jdbc.update("UPDATE coach_conversations SET state='{\"practice_loop\":{}}' WHERE practice_id=?", previous);
        String longLine = "🎬".repeat(120);
        for (int i = 7; i >= 1; i--) {
            jdbc.update("""
                    INSERT INTO coach_messages(id,conversation_id,turn_index,role,text)
                    SELECT ?,id,?,?,? FROM coach_conversations WHERE practice_id=?
                    """, UUID.randomUUID(), i, i % 2 == 0 ? "actor" : "ai",
                    i == 7 ? longLine + "끝" : "  말" + i + "  ", previous);
        }

        PriorContext context = repository.priorForPractice(member, round(2), OPERATION);

        assertThat(context.earlierConversation()).isEqualTo(
                "배우: 말2\n코치: 말3\n배우: 말4\n코치: 말5\n배우: 말6\n코치: " + longLine + "…");
    }

    @Test
    void theMostRecentRoundSuppliesTheLinesEvenWithoutANote() {
        UUID first = round(1);
        note(first, "v2", "첫 노트", null, null);
        UUID second = round(2);
        jdbc.update("""
                UPDATE coach_conversations SET state='{"practice_loop":{"heard_lines":["둘째 대사"]}}'
                WHERE practice_id=?
                """, second);

        PriorContext context = repository.priorForPractice(member, round(3), OPERATION);

        assertThat(context.previousLines()).containsExactly("둘째 대사");
        assertThat(context.sceneHistory()).containsExactly("1차: 첫 노트");
    }

    @Test
    void firstRoundHasNoHistoryOrEarlierConversation() {
        UUID only = round(1);

        PriorContext context = repository.priorForPractice(member, only, null);

        assertThat(context.sceneHistory()).isEmpty();
        assertThat(context.earlierConversation()).isNull();
    }

    @Test
    void legacyCardPendingTakesIncludeUntestedTrainingAndSkipBlankDirections() {
        UUID first = round(1);
        note(first, "legacy", null, null, """
                {"report_type":"analysis","title":"카드",
                 "next_take":{"direction":"  ","tested":false},
                 "actor_training":[{"title":" 호흡 훈련 ","tested":false},{"title":"이미 함","tested":true},
                                   {"title":7,"tested":false},"문자열"]}
                """);
        UUID current = round(2);

        assertThat(repository.priorForPractice(member, current, null).pendingTakes()).containsExactly("호흡 훈련");
    }

    @Test
    void testedNextTakeIsNotAddedToTheSceneHistoryLine() {
        UUID first = round(1);
        jdbc.update("UPDATE practices SET created_at=? WHERE id=?",
                OffsetDateTime.of(2026, 8, 15, 3, 0, 0, 0, ZoneOffset.UTC), first);
        note(first, "legacy", null, null, """
                {"report_type":"analysis","title":"해 본 방향","next_take":{"direction":"이미 해 봄","tested":true}}
                """);
        UUID current = round(2);

        PriorContext context = repository.priorForPractice(member, current, null);

        assertThat(context.sceneHistory()).containsExactly("1차(8/15): 해 본 방향");
        assertThat(context.pendingTakes()).isEmpty();
    }

    @Test
    void aStoredNonObjectLegacyCardIsSkippedAndReported() {
        UUID first = round(1);
        note(first, "legacy", null, null, "[]");
        UUID current = round(2);
        int reportsBefore = failureReporter.reports().size();

        PriorContext context = repository.priorForPractice(member, current, OPERATION);

        assertThat(context.sceneHistory()).isEmpty();
        assertThat(context.pendingTakes()).isEmpty();
        assertThat(failureReporter.reports().subList(reportsBefore, failureReporter.reports().size()))
                .allSatisfy(report -> assertThat(report.kind()).isEqualTo(FailureKind.UNEXPECTED))
                .extracting(report -> report.context())
                .containsExactly(
                        "PostgresMemoryRepository.sceneHistoryParse operation_id=" + OPERATION,
                        "PostgresMemoryRepository.pendingTakesParse operation_id=" + OPERATION);
    }

    /** 앞 회차는 닫혀 있어야 다음 회차가 열린다 — 이번 회차를 열기 전에 묶음의 열린 회차를 닫는다. */
    private UUID round(int ordinal) {
        if (root != null) {
            jdbc.update("UPDATE practices SET stage='closed',close_reason='conversation_closed' WHERE root_id=?", root);
        }
        UUID video = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, video, member, "videos/" + member + "/" + video + ".mp4");
        UUID id = UUID.randomUUID();
        if (root == null) {
            root = id;
        }
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,
                                      blockage_kind,sub_branch,situation,goal)
                VALUES (?,?,?,?,?,'conversing','legacy','분석','캐릭터 분석','장면','목표')
                """, id, member, video, root, ordinal);
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,closed_at)
                VALUES (?,?,?,'closed','user_ended',now())
                """, UUID.randomUUID(), id, UUID.randomUUID());
        return id;
    }

    private void note(UUID practice, String format, String title, String nextTake, String legacyReport) {
        UUID conversation = jdbc.queryForObject("SELECT id FROM coach_conversations WHERE practice_id=?", UUID.class,
                practice);
        jdbc.update("""
                INSERT INTO coach_notes(id,conversation_id,format,kind,title,next_take,legacy_report,source_revision)
                VALUES (?,?,?,'analysis',?,?,CAST(? AS jsonb),1)
                """, UUID.randomUUID(), conversation, format, title, nextTake, legacyReport);
    }
}
