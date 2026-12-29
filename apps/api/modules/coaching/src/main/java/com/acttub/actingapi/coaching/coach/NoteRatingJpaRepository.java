package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.transfer.NoteRatingOwnership;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 회차 주인을 확인하고, 노트·사용자마다 마지막 평가를 한 줄씩 둔다. */
interface NoteRatingJpaRepository extends Repository<NoteRatingEntity, UUID>, NoteRatingOwnership {
    record Rating(String rating, String comment, Instant updatedAt) { }

    record Existing(String rating, String comment, UUID requestId, Instant updatedAt) {
        Rating value() {
            return new Rating(rating, comment, updatedAt);
        }
    }

    @NativeQuery("""
            SELECT n.id
            FROM practices p
            JOIN coach_conversations c ON c.practice_id=p.id
            JOIN coach_notes n ON n.conversation_id=c.id
            WHERE p.id=:practiceId AND p.user_id=:userId
            """)
    UUID ownedNote(UUID userId, UUID practiceId);

    @Query("""
            select r.rating, r.comment, r.updatedAt from NoteRatingEntity r
            where r.noteId = :noteId and r.userId = :userId
            """)
    Optional<Rating> mine(UUID noteId, UUID userId);

    /** 멱등 판정에는 마지막으로 반영한 요청 id가 필요하다. */
    @Query("""
            select r.rating, r.comment, r.requestId, r.updatedAt from NoteRatingEntity r
            where r.noteId = :noteId and r.userId = :userId
            """)
    Optional<Existing> existing(UUID noteId, UUID userId);

    /** 처음이면 넣고, 있으면 값·한 줄·요청 id·고친 시각을 덮어쓴다(id 와 만든 시각은 그대로). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into NoteRatingEntity (id, practiceId, noteId, userId, rating, comment, requestId, createdAt, updatedAt)
            values (:id, :practiceId, :noteId, :userId, :rating, :comment, :requestId, :now, :now)
            on conflict (noteId, userId) do update set
                rating = excluded.rating, comment = excluded.comment, requestId = excluded.requestId,
                updatedAt = excluded.updatedAt
            """)
    int upsert(UUID id, UUID practiceId, UUID noteId, UUID userId, String rating, String comment, UUID requestId, Instant now);

    /** 이관할 때 평가한 시각은 그대로 두고 주인만 바꾼다. */
    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update NoteRatingEntity r set r.userId = :to where r.userId = :from")
    void reassign(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update NoteRatingEntity r
            set r.comment = null, r.updatedAt = :now
            where r.userId = :userId and r.comment is not null
            """)
    void clearComments(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update NoteRatingEntity r
            set r.comment = null, r.userId = :keeper, r.updatedAt = :now
            where r.practiceId in (:practiceIds)
            """)
    void handOverRatings(List<UUID> practiceIds, UUID keeper, Instant now);
}
