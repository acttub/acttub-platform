package com.acttub.actingapi.flyway;

import static com.acttub.actingapi.flyway.FlywaySupport.dataSource;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.support.PostgresContainerSupport;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** V145 는 연습 루프 전에 시작해 열린 채 남은 대화만 닫는다. 그 대화에 답하던 옛 코치가 없어졌다. */
class ConversationClosingMigrationTest {

    private static final Timestamp LAST_SAID = Timestamp.from(Instant.parse("2026-09-20T01:02:03Z"));

    private JdbcTemplate jdbc;

    @Test
    @DisplayName("practice.coach: 연습 루프 전에 시작해 열린 대화는 회차와 함께 닫히고 메시지는 남는다. 연습 루프 대화, 아직 말이 없는 대화, 이미 닫힌 대화는 그대로다")
    void v145ClosesOnlyConversationsThatStartedBeforeThePracticeLoop() throws Exception {
        String url = PostgresContainerSupport.createDatabase("conversation_closing_v145");
        Flyway.configure().dataSource(dataSource(url)).locations("classpath:db/migration").target("141").load().migrate();
        jdbc = new JdbcTemplate(dataSource(url));
        UUID old = conversation("open", "{\"revision\":1}", true);
        UUID withoutState = conversation("open", null, true);
        UUID loop = conversation("open", "{\"revision\":1,\"practice_loop\":{\"statuses\":[\"\"]}}", true);
        UUID silent = conversation("open", null, false);
        UUID closed = conversation("closed", "{\"revision\":3}", true);

        Flyway.configure().dataSource(dataSource(url)).locations("classpath:db/migration").target("145").load().migrate();

        for (UUID ended : new UUID[] {old, withoutState}) {
            assertThat(jdbc.queryForMap("SELECT status,close_reason,closed_at,updated_at FROM coach_conversations WHERE id=?", ended))
                    .containsEntry("status", "closed").containsEntry("close_reason", "unknown")
                    .containsEntry("closed_at", LAST_SAID).containsEntry("updated_at", LAST_SAID);
            assertThat(stage(ended)).isEqualTo("closed/conversation_closed");
            assertThat(jdbc.queryForObject("SELECT text FROM coach_messages WHERE conversation_id=?", String.class, ended))
                    .isEqualTo("첫 질문");
        }
        for (UUID kept : new UUID[] {loop, silent}) {
            assertThat(status(kept)).isEqualTo("open/null");
            assertThat(stage(kept)).isEqualTo("conversing/null");
        }
        assertThat(status(closed)).isEqualTo("closed/user_ended");
    }

    private String status(UUID conversation) {
        return jdbc.queryForObject("SELECT status || '/' || coalesce(close_reason,'null') FROM coach_conversations WHERE id=?",
                String.class, conversation);
    }

    private String stage(UUID conversation) {
        return jdbc.queryForObject("""
                SELECT p.stage || '/' || coalesce(p.close_reason,'null') FROM practices p
                JOIN coach_conversations c ON c.practice_id=p.id WHERE c.id=?
                """, String.class, conversation);
    }

    private UUID conversation(String status, String state, boolean spoken) {
        UUID user = UUID.randomUUID();
        UUID video = UUID.randomUUID();
        UUID practice = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        boolean open = "open".equals(status);
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        jdbc.update("INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms) VALUES (?,?,?,'video/mp4',1000,8000)",
                video, user, "videos/" + video);
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,close_reason,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,?,?,'three_layers_v1','그 외','그 외')
                """, practice, user, video, practice, open ? "conversing" : "closed", open ? null : "conversation_closed");
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,closed_at,state,updated_at)
                VALUES (?,?,?,?,?,?,coalesce(CAST(? AS jsonb),'{}'::jsonb),?)
                """, conversation, practice, UUID.randomUUID(), status, open ? null : "user_ended", open ? null : LAST_SAID,
                state, LAST_SAID);
        if (spoken) {
            jdbc.update("INSERT INTO coach_messages(id,conversation_id,turn_index,role,text) VALUES (?,?,0,'ai','첫 질문')",
                    UUID.randomUUID(), conversation);
        }
        return conversation;
    }
}
