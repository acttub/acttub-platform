package com.acttub.actingapi.coaching.coach.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.schema.ActorJournalEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code actor_journals} 한 표만 쓰는 문장. 화면 머리(제목·목적·배역)를 함께 읽는 조회는 {@link PostgresJournalRepository} 의 native 다. */
interface ActorJournalJpaRepository extends Repository<ActorJournalEntity, UUID> {

    /** 일지를 넣는다. 자동 칸은 비어 있다. 같은 회차에 이미 있으면 넣지 않는다(0). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ActorJournalEntity (id, userId, practiceId, conversationId, answers, draftStatus, createdAt, updatedAt)
            values (:id, :userId, :practiceId, :conversationId, :answers, 'ready', :now, :now)
            on conflict (practiceId) do nothing
            """)
    int insert(UUID id, UUID userId, UUID practiceId, UUID conversationId, String answers, Instant now);

    /** 배우가 고친다. 전에 만들다 멈춘(pending) 줄은 ready 가 된다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ActorJournalEntity j
            set j.answers = :answers, j.draft = :draft,
                j.draftStatus = case when j.draftStatus = 'pending' then 'ready' else j.draftStatus end,
                j.editedAt = :now, j.updatedAt = :now
            where j.practiceId = :practiceId and j.userId = :userId
            """)
    int edit(UUID userId, UUID practiceId, String answers, String draft, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ActorJournalEntity j set j.userId = :to where j.userId = :from")
    int reassign(UUID from, UUID to);
}
