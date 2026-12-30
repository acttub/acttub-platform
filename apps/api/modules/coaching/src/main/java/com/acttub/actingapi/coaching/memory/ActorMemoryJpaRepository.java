package com.acttub.actingapi.coaching.memory;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.PracticeLoopRound;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 배우 기억과 코치에게 넘길 같은 묶음의 지난 대화. */
interface ActorMemoryJpaRepository extends Repository<ActorMemoryEntity, UUID> {

    record ScopedRow(String field, String value, String writtenBy, UUID sceneRootId) { }

    /** 이 사람의 기억 행을 최근 고친 것부터. */
    @Query("""
            select n.field, n.value, n.writtenBy, n.sceneRootId
            from ActorMemoryEntity n
            where n.userId = :userId
            order by n.updatedAt desc
            """)
    List<ScopedRow> scopedRows(UUID userId);

    @Query("select count(n) from ActorMemoryEntity n where n.userId = :userId")
    long count(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorMemoryEntity n where n.userId = :userId")
    int deleteAll(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorMemoryEntity n where n.userId = :userId and n.field = :field")
    int deleteField(UUID userId, String field);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ActorMemoryEntity n set n.userId = :to where n.userId = :from")
    int reassign(UUID from, UUID to);

    /** 칸마다 배우가 쓴 행이 먼저고, 없으면 가장 최근 행이다. 숨긴 묶음은 값과 작성자를 남기고 링크만 뺀다. */
    @NativeQuery("""
            SELECT m.field,m.value,m.written_by,m.updated_at,m.source_practice_id
            FROM (
                SELECT DISTINCT ON (n.field) n.field,n.value,n.written_by,n.updated_at,
                       CASE WHEN root.hidden_at IS NULL THEN n.source_practice_id END AS source_practice_id
                FROM actor_memories n
                LEFT JOIN practices p ON p.id=n.source_practice_id
                LEFT JOIN practices root ON root.id=p.root_id
                WHERE n.user_id=:userId
                ORDER BY n.field,(n.written_by='actor') DESC,n.updated_at DESC
            ) m
            ORDER BY
                CASE m.field WHEN 'goal' THEN 1 WHEN 'blockage' THEN 2 WHEN 'wants' THEN 3
                             WHEN 'habits' THEN 4 WHEN 'avoid' THEN 5 WHEN 'tone' THEN 6
                             WHEN 'speech_self' THEN 7 WHEN 'speech_actual' THEN 8 ELSE 9 END
            """)
    List<Tuple> visible(UUID userId);

    /** 화면에서 고른 행을 고친다. 없으면 장면 없는 배우 단위 행을 만든다. 닫힌 계정은 두 경로 모두 0행이다. */
    @NativeQuery("""
            WITH target AS (
                SELECT m.id FROM actor_memories m
                WHERE m.user_id=:userId AND m.field=:field
                ORDER BY (m.written_by='actor') DESC,m.updated_at DESC
                LIMIT 1
            ), updated AS (
                UPDATE actor_memories m
                SET value=:value,written_by='actor',source_practice_id=NULL,updated_at=:now
                FROM target,users u
                WHERE m.id=target.id AND u.id=m.user_id AND u.status='active'
                RETURNING m.field,m.value,m.written_by,m.source_practice_id,m.updated_at
            ), inserted AS (
                INSERT INTO actor_memories(id,user_id,field,value,written_by,source_practice_id,
                                           scene_root_id,created_at,updated_at)
                SELECT :id,u.id,:field,:value,'actor',NULL,NULL,:now,:now
                FROM users u
                WHERE u.id=:userId AND u.status='active'
                  AND NOT EXISTS (SELECT 1 FROM target)
                ON CONFLICT ON CONSTRAINT uq_actor_memories_user_field_scene DO UPDATE
                SET value=EXCLUDED.value,written_by='actor',source_practice_id=NULL,
                    updated_at=EXCLUDED.updated_at
                RETURNING field,value,written_by,source_practice_id,updated_at
            )
            SELECT field,value,written_by,source_practice_id,updated_at FROM updated
            UNION ALL
            SELECT field,value,written_by,source_practice_id,updated_at FROM inserted
            """)
    List<Tuple> writeAsActor(UUID id, UUID userId, String field, String value, OffsetDateTime now);

    record Round(int ordinal, Instant createdAt, UUID conversationId, String format, String title, String nextTake,
            String report, String state) { }

    /** 숨긴 연습도 같은 묶음이면 이전 회차만 차수 순서로 읽는다. */
    @NativeQuery("""
            SELECT member.ordinal,member.created_at,c.id AS conversation_id,
                   CASE WHEN n.id IS NOT NULL THEN n.format
                        WHEN old.note IS NOT NULL THEN
                            CASE WHEN old.note->>'report_type'='practice_note' THEN 'v2' ELSE 'legacy' END END AS format,
                   CASE WHEN n.id IS NOT NULL THEN n.title
                        WHEN old.note->>'report_type'='practice_note' THEN old.note->'report'->'focus'->>'label'
                        ELSE old.note->'report'->>'title' END AS title,
                   CASE WHEN n.id IS NOT NULL THEN n.next_take
                        ELSE old.note->'report'->'practice'->'instruction'->>'text' END AS next_take,
                   CAST(CASE WHEN n.id IS NOT NULL THEN n.legacy_report ELSE old.note->'report' END AS text) AS report,
                   CAST(c.state AS text) AS state
            FROM practices current
            JOIN practices member ON member.root_id=current.root_id AND member.ordinal<current.ordinal
            JOIN coach_conversations c ON c.practice_id=member.id AND c.status='closed'
            LEFT JOIN coach_notes n ON n.conversation_id=c.id
            -- 전환이 최신 대화만 옮겨도 앞선 대화의 노트는 회차 행의 앞선 대화(V109)에 있다.
            -- 새 노트가 없을 때만 그 가운데 가장 최근 것을 읽는다.
            LEFT JOIN LATERAL (
                SELECT e->'note' AS note FROM jsonb_array_elements(member.previous_conversations) e
                WHERE n.id IS NULL AND jsonb_typeof(e->'note')='object'
                ORDER BY CAST(e->'note'->>'created_at' AS timestamptz) DESC,CAST(e->'note'->>'id' AS uuid) DESC
                LIMIT 1
            ) old ON true
            WHERE current.id=:practiceId AND current.user_id=:userId AND member.user_id=:userId
            ORDER BY member.ordinal
            """)
    List<Round> priorRounds(UUID userId, UUID practiceId);

    record Message(UUID conversationId, String role, String text) { }

    @NativeQuery("""
            SELECT conversation_id,role,text FROM coach_messages WHERE conversation_id IN (:ids)
            ORDER BY conversation_id,turn_index
            """)
    List<Message> messages(List<UUID> ids);

    @NativeQuery("""
            SELECT role,text FROM (
                SELECT role,text,turn_index FROM coach_messages
                WHERE conversation_id=:id ORDER BY turn_index DESC LIMIT :limit
            ) recent ORDER BY turn_index
            """)
    List<PracticeLoopRound.Turn> excerpt(UUID id, int limit);

    /**
     * 회차 {@code p} 의 이야기를 이미 담은 기억 작업. 이런 작업이 없을 때만 새로 건다. 아직 대기 중인 작업은 집을 때 최신 대화를 읽으므로
     * 담은 것으로 보고, 노트가 남은 뒤(대화가 닫힌 뒤)에 건 작업은 대화를 다시 열어도 담은 것으로 본다. 쉬는 사이에 건 작업은 그 뒤로
     * 배우가 두 번 이상 더 답했으면 담지 못한 것이다.
     */
    String COVERED = """
            EXISTS (SELECT 1 FROM ai_jobs j WHERE j.kind='memory_update' AND j.target_id=p.id
                      AND (j.status='pending'
                           OR EXISTS (SELECT 1 FROM coach_notes n JOIN coach_conversations c ON c.id=n.conversation_id
                                      WHERE c.practice_id=p.id AND n.created_at<=j.created_at)
                           OR (SELECT count(*) FROM coach_messages m JOIN coach_conversations c ON c.id=m.conversation_id
                               WHERE c.practice_id=p.id AND m.role='actor' AND m.created_at>j.created_at)<2))
            """;

    @NativeQuery("""
            SELECT (SELECT count(*) FROM coach_messages m JOIN coach_conversations c ON c.id=m.conversation_id
                    WHERE c.practice_id=p.id AND m.role='actor') AS answers
            FROM practices p
            WHERE p.id=:practiceId AND p.user_id=:userId
              AND (EXISTS (SELECT 1 FROM coach_notes n
                           JOIN coach_conversations c ON c.id=n.conversation_id
                           WHERE c.practice_id=p.id AND n.kind<>'record_only')
                   OR EXISTS (SELECT 1 FROM coach_conversations c
                              WHERE c.practice_id=p.id
                                AND (SELECT count(*) FROM coach_messages m
                                     WHERE m.conversation_id=c.id AND m.role='actor')>=2))
              AND NOT\s
            """ + COVERED)
    Long answersToRemember(UUID userId, UUID practiceId);

    @NativeQuery("""
            SELECT p.user_id,p.id AS practice_id
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            JOIN users u ON u.id=p.user_id AND u.status='active'
            WHERE ((SELECT count(*) FROM coach_messages m WHERE m.conversation_id=c.id AND m.role='actor')>=2
                   OR EXISTS (SELECT 1 FROM coach_notes n WHERE n.conversation_id=c.id AND n.kind<>'record_only'))
              AND (SELECT max(m.created_at) FROM coach_messages m WHERE m.conversation_id=c.id)
                  BETWEEN :from AND :until
              AND NOT\s
            """ + COVERED + """
            ORDER BY p.created_at,p.id
            LIMIT 50
            """)
    List<Pending> idle(OffsetDateTime from, OffsetDateTime until);

    record Pending(UUID userId, UUID practiceId) { }

    record Material(UUID userId, String goal, String blockageKind, String subBranch, String blockageDetail,
            UUID videoId, String record) { }

    @NativeQuery("""
            SELECT p.user_id,p.goal,p.blockage_kind,p.sub_branch,p.blockage_detail,
                   p.video_id,CAST(a.record AS text) AS record
            FROM practices p
            LEFT JOIN practices root ON root.id=p.root_id
            LEFT JOIN analyses a ON a.practice_id=p.id
            WHERE p.id=:practiceId
              AND root.hidden_at IS NULL
            """)
    Material material(UUID practiceId);

    record Conversation(UUID id, String state, String title, String nextTake, Integer ordinal) { }

    @NativeQuery("""
            SELECT c.id,CAST(c.state AS text) AS state,n.title,n.next_take,p.ordinal
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            LEFT JOIN coach_notes n ON n.conversation_id=c.id
            WHERE c.practice_id=:practiceId
            ORDER BY c.created_at,c.id
            """)
    List<Conversation> conversations(UUID practiceId);

    @NativeQuery("SELECT role,text FROM coach_messages WHERE conversation_id=:id ORDER BY turn_index")
    List<PracticeLoopRound.Turn> turns(UUID id);

    record ProfileRow(UUID id, String closeReason, String state, String day, long replies, String rating,
            String comment, String noteTitle, String nextTake, String goal, String situation, String characterContext) { }

    @NativeQuery("""
            SELECT c.id,c.close_reason,CAST(c.state AS text) AS state,
                   to_char(c.created_at AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD') AS day,
                   (SELECT count(*) FROM coach_messages m WHERE m.conversation_id=c.id AND m.role='actor') AS replies,
                   r.rating,r.comment,n.title AS note_title,n.next_take,
                   CAST(p.goal AS text) AS goal,CAST(p.situation AS text) AS situation,
                   CAST(p.character_context AS text) AS character_context
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            LEFT JOIN LATERAL (
                SELECT nr.rating,nr.comment FROM coach_notes n
                JOIN note_ratings nr ON nr.note_id=n.id AND nr.user_id=p.user_id
                WHERE n.conversation_id=c.id
                ORDER BY nr.updated_at DESC LIMIT 1
            ) r ON true
            LEFT JOIN LATERAL (
                SELECT n.title,n.next_take FROM coach_notes n WHERE n.conversation_id=c.id
                ORDER BY n.created_at DESC LIMIT 1
            ) n ON true
            WHERE p.user_id=:userId AND c.created_at>=:since
              AND EXISTS (SELECT 1 FROM coach_messages m WHERE m.conversation_id=c.id AND m.role='actor')
            ORDER BY c.created_at DESC,c.id DESC
            LIMIT :limit
            """)
    List<ProfileRow> profile(UUID userId, OffsetDateTime since, int limit);

    record Avoid(String value, String writtenBy, boolean actorOwned) { }

    @NativeQuery("""
            SELECT m.value,m.written_by,
                   EXISTS (SELECT 1 FROM actor_memories a
                           WHERE a.user_id=u.id AND a.field='avoid' AND a.scene_root_id IS NULL
                             AND a.written_by='actor') AS actor_owned
            FROM users u
            LEFT JOIN actor_memories m ON m.user_id=u.id AND m.field='avoid'
                 AND m.scene_root_id IS NOT DISTINCT FROM
                     (SELECT p.root_id FROM practices p WHERE p.id=:practiceId)
            WHERE u.id=:userId AND u.status='active'
            FOR UPDATE OF u
            """)
    Avoid lockAvoid(UUID userId, UUID practiceId);

    record LockedOwner(UUID userId, String status, int memoryEpoch) { }

    @NativeQuery("""
            SELECT j.user_id,u.status,u.memory_epoch
            FROM ai_jobs j
            JOIN users u ON u.id=j.user_id
            WHERE j.id=:jobId
            FOR UPDATE OF u
            """)
    LockedOwner lockOwner(UUID jobId);

    @NativeQuery("SELECT user_id FROM ai_jobs WHERE id=:jobId")
    List<UUID> currentOwner(UUID jobId);

    /** 회차가 사라졌거나 배우가 직접 쓴 칸이면 0행이다. 호출자가 먼저 계정 행을 잠근다. */
    @NativeQuery("""
            WITH written AS (
                INSERT INTO actor_memories(id,user_id,field,value,written_by,source_practice_id,
                                           scene_root_id,created_at,updated_at)
                SELECT :id,p.user_id,:field,:value,'agent',p.id,
                       CASE WHEN CAST(:scoped AS boolean) THEN p.root_id END,:now,:now
                FROM practices p
                WHERE p.id=:practiceId AND p.user_id=:userId
                -- 배우가 장면 없이 쓴 장면 칸은 배우가 그 칸 전체를 맡은 것이다(예전의 칸 단위 보호 그대로).
                  AND NOT (CAST(:scoped AS boolean)
                           AND EXISTS (SELECT 1 FROM actor_memories a
                                       WHERE a.user_id=:userId AND a.field=:field AND a.scene_root_id IS NULL
                                         AND a.written_by='actor'))
                ON CONFLICT ON CONSTRAINT uq_actor_memories_user_field_scene DO UPDATE
                SET value=EXCLUDED.value,written_by='agent',
                    source_practice_id=EXCLUDED.source_practice_id,updated_at=EXCLUDED.updated_at
                WHERE actor_memories.written_by<>'actor'
                RETURNING field
            )
            SELECT field FROM written
            """)
    List<Tuple> writeAsAgent(UUID id, UUID userId, String field, String value, UUID practiceId,
            boolean scoped, OffsetDateTime now);
}
