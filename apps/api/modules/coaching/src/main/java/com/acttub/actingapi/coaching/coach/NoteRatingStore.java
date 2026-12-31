package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.coaching.coach.NoteRatingJpaRepository.Rating;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 노트 평가의 Postgres 구현 — {@code note_ratings} (V22).
 *
 * <p><b>쓰기는 탈퇴와 같은 {@code users} 행을 잡고 활성인지 다시 본다</b>(CONTRACT §6-8) — 탈퇴가 한 줄을 비운 뒤에
 * 늦게 온 평가가 한 줄을 되살리지 못한다. 같은 사람의 평가도 이 잠금에서 줄을 서므로 멱등 판정(행의
 * {@code request_id} 와 값을 견주기)과 덮어쓰기 사이에 끼어드는 것이 없다.
 */
@Repository
class NoteRatingStore {
    private final NoteRatingJpaRepository ratings;
    private final AccountRowLock accountRows;

    NoteRatingStore(NoteRatingJpaRepository ratings, AccountRowLock accountRows) {
        this.ratings = ratings;
        this.accountRows = accountRows;
    }

    enum Outcome {
        /** 새로 남겼거나 덮어썼다. */
        SAVED,
        /** 같은 요청의 재전송 — 아무것도 바꾸지 않았다. */
        REPLAYED,
        /** 같은 요청 id 에 다른 본문. */
        MISMATCH,
        /** 이 사람의 회차가 아니거나 그 회차에 0.1.0 노트가 없다. */
        NOTE_NOT_FOUND,
        /** 게이트를 지난 뒤 탈퇴가 끝났다. */
        INACTIVE
    }

    /** @param rating {@link Outcome#SAVED}·{@link Outcome#REPLAYED} 일 때만 있다 */
    record Saved(Outcome outcome, Rating rating) {
    }

    @Transactional
    public Saved save(UUID userId, UUID practiceId, UUID requestId, String rating, String comment, Instant now) {
        if (!accountRows.lockActive(userId)) {
            return new Saved(Outcome.INACTIVE, null);
        }
        // 노트 조회와 같은 소유권이다 — 회차의 주인이 이 사람이고 그 회차의 대화에 0.1.0 노트가 있어야 한다.
        UUID noteId = ratings.ownedNote(userId, practiceId);
        if (noteId == null) return new Saved(Outcome.NOTE_NOT_FOUND, null);

        NoteRatingJpaRepository.Existing existing = ratings.existing(noteId, userId).orElse(null);
        if (existing != null && requestId.equals(existing.requestId())) {
            Rating stored = existing.value();
            boolean same = stored.rating().equals(rating) && Objects.equals(stored.comment(), comment);
            return same ? new Saved(Outcome.REPLAYED, stored) : new Saved(Outcome.MISMATCH, null);
        }

        // 넣거나 덮어쓴 줄은 이 트랜잭션이 잡고 있고, 같은 사람의 다른 평가는 위의 사용자 행 잠금에서 기다린다. 다시 읽은 값이 방금 쓴 값이다.
        ratings.upsert(UUID.randomUUID(), practiceId, noteId, userId, rating, comment, requestId, now);
        return new Saved(Outcome.SAVED, ratings.mine(noteId, userId).orElseThrow());
    }

    Rating mine(UUID userId, UUID noteId) {
        return ratings.mine(noteId, userId).orElse(null);
    }
}
