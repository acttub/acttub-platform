package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 회차·영상·분석까지 한 번에 읽는다. 대화를 고치기 직전에 잠그고 revision을 확인한다. */
interface CoachConversationJpaRepository extends Repository<CoachConversationEntity, UUID> {

    /** 회차에 대화는 하나다. 이미 있으면 넣지 않는다(0). 상태와 revision 은 DB 기본값({}·0)이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into CoachConversationEntity (id, practiceId, startRequestId, status, createdAt, updatedAt)
            values (:id, :practiceId, :startRequestId, 'open', :now, :now)
            on conflict (practiceId) do nothing
            """)
    int open(UUID id, UUID practiceId, UUID startRequestId, Instant now);

    @Query("select c.id from CoachConversationEntity c where c.practiceId = :practiceId")
    UUID ofPractice(UUID practiceId);

    /** 대화 행을 잡는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c.id from CoachConversationEntity c where c.id = :id")
    Optional<UUID> lock(UUID id);

    /** 대화 행을 잡고 저장 직전의 revision 과 상태를 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c.stateRevision, c.status from CoachConversationEntity c where c.id = :id")
    Optional<Locked> lockState(UUID id);

    record Locked(int stateRevision, String status) { }

    /** 시작 응답을 저장하며 상태를 갈아 끼운다. 종료 사유가 있으면 닫는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CoachConversationEntity c
            set c.state = :state, c.stateRevision = c.stateRevision + 1,
                c.status = case when :closeReason is null then 'open' else 'closed' end,
                c.closeReason = :closeReason,
                c.closedAt = case when :closeReason is null then c.closedAt else :now end,
                c.updatedAt = :now
            where c.id = :id
            """)
    int saveOpening(UUID id, String state, String closeReason, Instant now);

    /** 한 턴을 저장하며 상태를 갈아 끼운다. closed 로 저장할 때만 닫힌 시각을 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CoachConversationEntity c
            set c.state = :state, c.stateRevision = c.stateRevision + 1,
                c.status = :status, c.closeReason = :closeReason,
                c.closedAt = case when :status = 'closed' then :now else c.closedAt end,
                c.updatedAt = :now
            where c.id = :id
            """)
    int saveTurn(UUID id, String state, String status, String closeReason, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CoachConversationEntity c
            set c.state = :state, c.stateRevision = c.stateRevision + 1,
                c.status = 'open', c.closeReason = null, c.closedAt = null, c.updatedAt = :now
            where c.id = :id
            """)
    int reopen(UUID id, String state, Instant now);

    /**
     * 코치가 읽는 세션 목적. 영상 없이 말로 하는 회차(SOMA-745)는 목적 앞에 말 표시({@code talk:})를 붙인다 — 코치는 이 표시로
     * 영상 없는 갈래를 탄다({@code PurposeLoop}). 저장된 값과 API 의 목적은 붙이지 않은 그대로다.
     */
    String SESSION_PURPOSE =
            // 리딩 녹음으로 시작한 회차(SOMA-791, reading)는 영상이 없어도 말 표시를 붙이지 않는다 — 소리를 듣는 따로 된 갈래다.
            "CASE WHEN p.video_id IS NULL AND p.session_purpose IS NOT NULL AND p.session_purpose<>'reading'"
            + " THEN 'talk:' || p.session_purpose ELSE p.session_purpose END";

    record Session(UUID practiceId, UUID userId, String stage, String situation, String characterContext,
            String goal, String blockageKind, String subBranch, String blockageDetail, String experienceVersion,
            String sessionPurpose, Integer durationMs, String record, UUID conversationId, String status,
            String closeReason, Integer stateRevision, String state) { }

    String SESSION = """
            SELECT p.id AS practice_id,p.user_id,p.stage,p.situation,p.character_context,p.goal,
                   p.blockage_kind,p.sub_branch,p.blockage_detail,p.experience_version,
            """ + SESSION_PURPOSE + " AS session_purpose," + """
                   v.duration_ms,
                   CAST(a.record AS text) AS record,
                   c.id AS conversation_id,c.status,c.close_reason,
                   c.state_revision,CAST(c.state AS text) AS state
            FROM practices p
            LEFT JOIN videos v ON v.id=p.video_id
            LEFT JOIN analyses a ON a.practice_id=p.id
            LEFT JOIN coach_conversations c ON c.practice_id=p.id
            """;

    @NativeQuery(SESSION + " WHERE p.id=:id AND p.user_id=:userId")
    Session byPractice(UUID userId, UUID id);

    @NativeQuery(SESSION + " WHERE c.id=:id AND p.user_id=:userId")
    Session byConversation(UUID userId, UUID id);

    @NativeQuery("SELECT language FROM practices WHERE id=:id AND user_id=:userId")
    String practiceLanguage(UUID userId, UUID id);

    @NativeQuery("""
            SELECT r.id FROM practices r
            WHERE r.id=(SELECT p.root_id FROM practices p
                        JOIN coach_conversations c ON c.practice_id=p.id
                        WHERE c.id=:conversationId)
            FOR UPDATE
            """)
    UUID lockRoot(UUID conversationId);

    @NativeQuery("""
            SELECT o.id
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            JOIN practices o ON o.root_id=p.root_id AND o.id<>p.id
            WHERE c.id=:conversationId
              AND o.stage<>'closed'
            """)
    List<UUID> otherOpen(UUID conversationId);

    @NativeQuery("""
            SELECT p.user_id FROM coach_conversations c JOIN practices p ON p.id=c.practice_id
            WHERE c.id=:id
            """)
    UUID currentOwner(UUID id);

    record Header(UUID id, UUID practiceId, String status, String closeReason, int stateRevision, Instant createdAt,
            String sessionPurpose, String state) { }

    @NativeQuery("""
            SELECT c.id,c.practice_id,c.status,c.close_reason,c.state_revision,c.created_at,
            """ + SESSION_PURPOSE + " AS session_purpose," + """
                   CAST(c.state AS text) AS state
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            WHERE c.id=:conversationId
              AND p.user_id=:userId
            """)
    Header header(UUID userId, UUID conversationId);

    /** 옛 대화는 한 회차에 여러 개다. 턴이 하나도 없는 대화도 LEFT JOIN으로 남긴다. */
    record LegacyTurn(UUID id, UUID practiceId, String closeReason, Long stateRevision, Instant createdAt,
            Integer turnIndex, String role, String text, Instant turnCreatedAt) { }

    @NativeQuery("""
            SELECT CAST(e->>'id' AS uuid) AS id,p.id AS practice_id,e->>'close_reason' AS close_reason,
                   CAST(e->>'state_revision' AS bigint) AS state_revision,
                   CAST(e->>'created_at' AS timestamptz) AS created_at,
                   CAST(m->>'turn_index' AS integer) AS turn_index,m->>'role' AS role,m->>'text' AS text,
                   CAST(m->>'created_at' AS timestamptz) AS turn_created_at
            FROM practices p
            CROSS JOIN LATERAL jsonb_array_elements(p.previous_conversations) e
            LEFT JOIN LATERAL jsonb_array_elements(e->'messages') m ON true
            WHERE p.user_id=:userId
              AND e->>'id'=:conversationId
            ORDER BY turn_index
            """)
    List<LegacyTurn> legacy(UUID userId, String conversationId);
}
