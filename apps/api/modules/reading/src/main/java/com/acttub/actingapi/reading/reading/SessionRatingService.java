package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 진행 중에도 회차 상태를 바꾸지 않고 평가를 남긴다. 재전송은 요청 id와 다듬은 한 줄을 함께 비교한다.
 * 탈퇴·이관·삭제와 겹쳐도 평가만 남지 않게 사용자, 대본, 회차 순서로 잠근다(CONTRACT §6-8).
 */
@Service
class SessionRatingService {
    record Rating(String rating, String comment, Instant updatedAt) {
    }

    enum Outcome {
        /** 새로 남겼거나 덮어썼다. */
        SAVED,
        /** 같은 요청의 재전송 — 아무것도 바꾸지 않았다. */
        REPLAYED,
        /** 같은 요청 id 에 다른 본문. */
        MISMATCH,
        /** 없는 회차이거나 이 사람의 회차가 아니다. */
        SESSION_NOT_FOUND,
        /** 게이트를 지난 뒤 탈퇴·이관이 끝났다. */
        INACTIVE
    }

    record Saved(Outcome outcome, Rating rating) {
    }

    private final Clock clock;
    private final ScriptJpaRepository scripts;
    private final ReadingSessionJpaRepository sessions;
    private final ReadingSessionRatingJpaRepository ratings;
    private final TransactionTemplate transaction;

    private final AccountRowLock accountRows;

    SessionRatingService(
            Clock clock, ScriptJpaRepository scripts,
            ReadingSessionJpaRepository sessions,
            ReadingSessionRatingJpaRepository ratings,
            PlatformTransactionManager transactionManager,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.clock = clock;
        this.scripts = scripts;
        this.sessions = sessions;
        this.ratings = ratings;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public static final int COMMENT_MAX_CHARS = 100;

    /**
     * @param rating 값 목록({@code good}·{@code bad})은 요청 DTO 가 이미 봤다
     * @param comment 다듬기 전의 한 줄. {@code null} 이면 없음
     */
    Rating rate(UUID userId, UUID sessionId, UUID requestId, String rating, String comment) {
        InputCharset.require(comment);
        String trimmed = comment == null ? null : comment.strip();
        String normalized = trimmed == null || trimmed.isEmpty() ? null : trimmed;
        refuseIf(normalized != null && normalized.codePointCount(0, normalized.length()) > COMMENT_MAX_CHARS,
                422, "comment_too_long");
        Saved saved = save(userId, sessionId, requestId, rating, normalized, clock.instant());
        return switch (saved.outcome()) {
            case SAVED, REPLAYED -> saved.rating();
            case MISMATCH -> throw new ApiException(422, "request_fingerprint_mismatch");
            case SESSION_NOT_FOUND -> throw new ApiException(404, "session_not_found");
            // 게이트를 지난 뒤 다른 기기의 탈퇴(게스트는 이관)가 끝났다 — 닫힌 계정에 새 평가를 남기지 않는다.
            case INACTIVE -> throw new ApiException(403, "account_deactivated");
        };
    }

    Saved save(UUID userId, UUID sessionId, UUID requestId, String rating, String comment, Instant now) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return new Saved(Outcome.INACTIVE, null);
            }
            // 회차 조회와 같은 소유권이다 — 회차의 주인이 이 사람이어야 한다.
            Optional<UUID> scriptId = sessions.scriptOf(sessionId, userId);
            if (scriptId.isEmpty()) {
                return new Saved(Outcome.SESSION_NOT_FOUND, null);
            }
            scripts.lock(scriptId.get());
            if (sessions.lockOwned(sessionId, userId).isEmpty()) {
                return new Saved(Outcome.SESSION_NOT_FOUND, null);
            }

            Optional<ReadingSessionRatingEntity> existing = ratings.find(sessionId, userId);
            if (existing.isPresent() && requestId.equals(existing.get().requestId)) {
                Rating stored = rating(existing.get());
                boolean same = stored.rating().equals(rating) && Objects.equals(stored.comment(), comment);
                return same ? new Saved(Outcome.REPLAYED, stored) : new Saved(Outcome.MISMATCH, null);
            }

            ratings.upsert(UUID.randomUUID(), sessionId, userId, rating, comment, requestId, now);
            return new Saved(Outcome.SAVED, rating(ratings.find(sessionId, userId).orElseThrow()));
        });
    }

    Rating mine(UUID userId, UUID sessionId) {
        return ratings.find(sessionId, userId).map(SessionRatingService::rating).orElse(null);
    }

    private static Rating rating(ReadingSessionRatingEntity row) {
        return new Rating(row.rating, row.comment, row.updatedAt);
    }
}
