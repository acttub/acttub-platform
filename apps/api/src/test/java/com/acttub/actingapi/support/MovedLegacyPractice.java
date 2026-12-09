package com.acttub.actingapi.support;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * <b>옮긴 옛 연습</b>의 모양을 심는다 — 회차는 같은 id 로 새 표에 있고, 대화는 가장 최근 하나만 대화 표로 갔으며, 그보다 앞선
 * 대화는 턴과 그 대화의 가장 최근 노트와 함께 회차 행의 앞선 대화({@code practices.previous_conversations}, V109)에 있다
 * (specs/practice 「0.1.0 스키마 전환」). 옛 표에서 이 모양으로 옮기는 것은 {@code LegacyStorageCompatibilityIT} 가 본다.
 */
public final class MovedLegacyPractice {
    private MovedLegacyPractice() {
    }

    /** 옮긴 회차 하나. 묶음의 첫 회차이고 닫혀 있으며 같은 열쇠의 보관함 영상이 붙어 있다. */
    public static UUID practice(JdbcTemplate jdbc, UUID userId, String objectKey) {
        UUID videoId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,?,'video/mp4',1000,12000)
                """, videoId, userId, objectKey);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,close_reason,experience_version,
                                      situation,character_context,goal,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'closed','conversation_closed','legacy','문 앞에서 돌아선다','연인',
                        '망설임을 보여 주기','표현','감정')
                """, id, userId, videoId, id);
        return id;
    }

    /** 대화 표로 간 가장 최근 대화(닫힘, 노트 없음). 턴은 코치·배우가 번갈아 말한 순서다. */
    public static UUID latestConversation(JdbcTemplate jdbc, UUID practiceId, String createdAt, String... turns) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO coach_conversations(id,practice_id,start_request_id,status,close_reason,state,state_revision,
                                                created_at,updated_at,closed_at)
                VALUES (?,?,?,'closed','user_ended','{}'::jsonb,0,?::timestamptz,?::timestamptz,?::timestamptz)
                """, id, practiceId, id, createdAt, createdAt, createdAt);
        for (int index = 0; index < turns.length; index++) {
            jdbc.update("""
                    INSERT INTO coach_messages(id,conversation_id,turn_index,role,text,created_at)
                    VALUES (?,?,?,?,?,?::timestamptz)
                    """, UUID.randomUUID(), id, index, index % 2 == 0 ? "ai" : "actor", turns[index], createdAt);
        }
        return id;
    }

    /**
     * 앞선 대화 하나를 회차 행에 붙인다. {@code conversation} 은 V109 가 담은 대화 객체 하나다 — {@code id}·{@code summary_id}·
     * {@code status}·{@code close_reason}(옛 값 그대로)·{@code state_revision}·{@code created_at}·{@code messages}(턴 배열)·
     * {@code note}(그 대화의 가장 최근 리포트 또는 null).
     */
    public static void earlierConversation(JdbcTemplate jdbc, UUID practiceId, String conversation) {
        jdbc.update("""
                UPDATE practices
                SET previous_conversations = COALESCE(previous_conversations,'[]'::jsonb) || jsonb_build_array(CAST(? AS jsonb))
                WHERE id=?
                """, conversation, practiceId);
    }
}
