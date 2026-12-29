package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;

/** 공통 매핑 시험에서 이 기능의 엔티티를 실제 저장 경로로 넣는다. */
public final class CoachFixtures {
    private CoachFixtures() { }

    public static void saveConversation(EntityManager manager, UUID practiceId, UUID userId) {
        UUID conversationId = UUID.randomUUID();
        new SimpleJpaRepository<CoachConversationEntity, UUID>(CoachConversationEntity.class, manager)
                .save(new CoachConversationEntity(conversationId, practiceId, UUID.randomUUID(), Instant.now()));
        manager.flush();
        new SimpleJpaRepository<CoachMessageEntity, UUID>(CoachMessageEntity.class, manager)
                .save(new CoachMessageEntity(UUID.randomUUID(), conversationId, 0, "ai", "첫 질문", Instant.now()));
        manager.flush();
        UUID noteId = UUID.randomUUID();
        new SimpleJpaRepository<CoachNoteEntity, UUID>(CoachNoteEntity.class, manager)
                .save(new CoachNoteEntity(noteId, conversationId, "v2", "action", 1, Instant.now()));
        manager.flush();
        new SimpleJpaRepository<NoteRatingEntity, UUID>(NoteRatingEntity.class, manager)
                .save(new NoteRatingEntity(UUID.randomUUID(), practiceId, noteId, userId, "helpful",
                        UUID.randomUUID(), Instant.now()));
        manager.flush();
        new SimpleJpaRepository<ActorJournalEntity, UUID>(ActorJournalEntity.class, manager)
                .save(new ActorJournalEntity(UUID.randomUUID(), userId, practiceId, "{}", Instant.now()));
        manager.flush();
    }
}
