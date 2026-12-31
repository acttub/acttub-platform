package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.transfer.JournalOwnership;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 배우 일지는 회차마다 하나다. 본인만 읽고 고치며, 배우의 답과 자동 칸은 JSON 글로 따로 둔다. */
interface JournalRepository extends Repository<ActorJournalEntity, UUID>, JournalOwnership {

    /**
     * @param title 회차(없으면 첫 회차)의 장면 제목. 없으면 null
     * @param purpose 코칭 목적(evaluate·stuck·character·concern). 목적 없이 한 코칭은 null
     * @param roleName 배역 이름. 모르면 null
     */
    record Row(
            UUID id,
            UUID practiceId,
            UUID conversationId,
            String answers,
            String draft,
            String draftStatus,
            Instant editedAt,
            Instant createdAt,
            Instant updatedAt,
            String title,
            String purpose,
            String roleName) {
    }

    record Stored(UUID id, UUID practiceId, UUID conversationId, String answers, String draft, String draftStatus,
            Instant editedAt, Instant createdAt, Instant updatedAt, String title, String purpose, String role,
            String actorName, String actorNickname) {
        Row view() {
            return new Row(id, practiceId, conversationId, answers, draft, draftStatus, editedAt, createdAt, updatedAt,
                    title, purpose, roleOrNull(role, actorName, actorNickname));
        }
    }

    /**
     * 일지와 화면 머리에 쓸 회차 정보 — 제목(사람·AI 가 붙인 장면 이름), 목적, 배역 이름(AI 가 영상에서 알아본 인물, 없으면 배우가
     * 적은 짧은 인물 칸). 영상 없는 회차의 목적도 저장된 값 그대로다.
     */
    String SELECT = """
            SELECT j.id,j.practice_id,j.conversation_id,j.answers,j.draft,j.draft_status,j.edited_at,j.created_at,j.updated_at,
                   COALESCE(NULLIF(btrim(p.title),''),NULLIF(btrim(root.title),'')) AS title,
                   p.session_purpose AS purpose,
                   COALESCE(NULLIF(btrim(c.state->'purpose_loop'->'scene'->>'character'),''),
                            CASE WHEN char_length(btrim(p.character_context)) BETWEEN 1 AND 12 THEN btrim(p.character_context) END) AS role_name,
                   NULLIF(btrim(up.name),'') AS actor_name,NULLIF(btrim(u.nickname),'') AS actor_nickname
            FROM actor_journals j
            JOIN practices p ON p.id=j.practice_id
            JOIN practices root ON root.id=p.root_id
            LEFT JOIN coach_conversations c ON c.id=j.conversation_id
            LEFT JOIN users u ON u.id=j.user_id
            LEFT JOIN user_profiles up ON up.user_id=j.user_id
            """;

    @NativeQuery(SELECT + " WHERE j.practice_id=:practiceId AND j.user_id=:userId")
    Stored stored(UUID userId, UUID practiceId);

    default Row find(UUID userId, UUID practiceId) {
        Stored stored = stored(userId, practiceId);
        return stored == null ? null : stored.view();
    }

    /**
     * 배역 이름이 배우 자신의 이름이면 배역을 모르는 것으로 본다 — 영상에서 인물을 못 알아본 AI 가 배우 이름을 인물 칸에 넣어
     * 일지 머리가 「WooYoung 역」으로 보였다(10/28 dev).
     */
    static String roleOrNull(String role, String actorName, String actorNickname) {
        if (role == null || role.isBlank()) return null;
        String r = role.strip();
        if (actorName != null && r.equalsIgnoreCase(actorName.strip())) return null;
        if (actorNickname != null && r.equalsIgnoreCase(actorNickname.strip())) return null;
        return r;
    }

    default boolean insert(UUID id, UUID userId, UUID practiceId, UUID conversationId, String answers, Instant now) {
        return insertIfMissing(id, userId, practiceId, conversationId, answers, now) == 1;
    }

    /** 고친 뒤의 읽기는 쓰기 트랜잭션을 마친 뒤에 한다. */
    default Row update(UUID userId, UUID practiceId, String answers, String draft, Instant now) {
        return edit(userId, practiceId, answers, draft, now) == 1 ? find(userId, practiceId) : null;
    }

    /** 일지를 넣는다. 자동 칸은 비어 있다. 같은 회차에 이미 있으면 넣지 않는다(0). */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ActorJournalEntity (id, userId, practiceId, conversationId, answers, draftStatus, createdAt, updatedAt)
            values (:id, :userId, :practiceId, :conversationId, :answers, 'ready', :now, :now)
            on conflict (practiceId) do nothing
            """)
    int insertIfMissing(UUID id, UUID userId, UUID practiceId, UUID conversationId, String answers, Instant now);

    /** 배우가 고친다. 전에 만들다 멈춘(pending) 줄은 ready 가 된다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ActorJournalEntity j
            set j.answers = :answers, j.draft = :draft,
                j.draftStatus = case when j.draftStatus = 'pending' then 'ready' else j.draftStatus end,
                j.editedAt = :now, j.updatedAt = :now
            where j.practiceId = :practiceId and j.userId = :userId
            """)
    int edit(UUID userId, UUID practiceId, String answers, String draft, Instant now);

    /** 이관과 삭제는 계정 또는 연습이 시작한 트랜잭션을 쓴다. */
    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ActorJournalEntity j set j.userId = :to where j.userId = :from")
    void reassign(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorJournalEntity j where j.userId = :userId")
    void deleteOf(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorJournalEntity j where j.practiceId in (:practiceIds)")
    void deleteJournals(List<UUID> practiceIds);
}
