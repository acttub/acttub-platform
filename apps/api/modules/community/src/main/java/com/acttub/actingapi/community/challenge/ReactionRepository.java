package com.acttub.actingapi.community.challenge;

import static com.acttub.actingapi.community.challenge.Cursors.decode;
import static com.acttub.actingapi.community.challenge.Cursors.encode;
import static com.acttub.actingapi.community.challenge.Cursors.invalidCursor;
import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.ChallengeRepository.ChallengeParticipant;
import com.acttub.actingapi.community.challenge.EntryDtos.ChallengeEntry;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.EntryCommentStatus;
import com.acttub.actingapi.platform.web.ApiException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * 좋아요·저장·댓글과 차단 목록 (challenge.react, challenge.block). 좋아요 수는 연결 행을 다시 센다(CONTRACT §7). 차단을
 * 걸고 푸는 것은 {@code UserBlocking} 이 한다.
 */
@Repository
class ReactionRepository {
    private static final String WITHDRAWN = "탈퇴한 사용자";
    private final EntityManager em;
    private final EntryLikeJpaRepository likes;
    private final EntrySaveJpaRepository saves;
    private final EntryCommentJpaRepository comments;
    private final EntryReportJpaRepository reports;
    private final ChallengeEntryJpaRepository challengeEntries;
    private final UserBlockJpaRepository blocks;
    private final EntryLocks locks;
    private final EntryCards cards;
    private final NotificationEvents events;

    ReactionRepository(EntityManager em, EntryLikeJpaRepository likes, EntrySaveJpaRepository saves,
            EntryCommentJpaRepository comments, EntryReportJpaRepository reports,
            ChallengeEntryJpaRepository challengeEntries, EntryLocks locks, EntryCards cards,
            NotificationEvents events, UserBlockJpaRepository blocks) {
        this.blocks = blocks;
        this.em = em;
        this.likes = likes;
        this.saves = saves;
        this.comments = comments;
        this.reports = reports;
        this.challengeEntries = challengeEntries;
        this.locks = locks;
        this.cards = cards;
        this.events = events;
    }

    @Transactional
    public EntryLikeState like(UUID viewer, UUID entryId, boolean on, Instant now) {
        var target = locks.entry(viewer, entryId, now, false, false);
        refuseIf(viewer.equals(target.author()), 422, "self_like");
        if (on) {
            // 좋아요 id 를 참여작·사람으로 정한다 — 취소 뒤 다시 눌러도 같은 원인이라 알림은 한 번만 남는다.
            UUID like = UUID.nameUUIDFromBytes(("like|" + entryId + "|" + viewer).getBytes(StandardCharsets.UTF_8));
            if (likes.insertUnlessLiked(like, entryId, viewer, now) == 1) {
                events.record(target.author(), "entry_liked", viewer, target.challengeId(), entryId, null, "like:" + like, now);
            }
        } else {
            likes.remove(entryId, viewer);
        }
        return new EntryLikeState(likes.countOf(entryId), on);
    }

    @Transactional
    public EntrySaveState save(UUID viewer, UUID entryId, boolean on, Instant now) {
        var target = locks.entry(viewer, entryId, now, false, false);
        refuseIf(viewer.equals(target.author()), 422, "self_save");
        if (on) saves.insertUnlessSaved(UUID.randomUUID(), entryId, viewer, now);
        else saves.remove(entryId, viewer);
        return new EntrySaveState(on);
    }

    @Transactional(readOnly = true)
    public SavedChallengeEntries saved(UUID viewer, String cursor) {
        String[] after = cursor == null || cursor.isBlank() ? null : decode(cursor, "V", 3);
        if (after != null && !after[1].equals(viewer.toString())) throw invalidCursor(cursor);
        var query = em.createNativeQuery("SELECT s.entry_id,s.id,s.created_at " + EntrySaveJpaRepository.VISIBLE
                + (after == null ? "" : " AND (s.created_at,s.id)<(:at,:after) ") + " ORDER BY s.created_at DESC,s.id DESC", Tuple.class)
                .setParameter("viewer", viewer).setMaxResults(ChallengeRules.ENTRY_PAGE + 1);
        if (after != null) {
            try { query.setParameter("at", Instant.parse(after[2]).atOffset(ZoneOffset.UTC)).setParameter("after", UUID.fromString(after[3])); }
            catch (RuntimeException invalid) { throw invalidCursor(cursor); }
        }
        var rows = NativeTuples.list(query);
        boolean more = rows.size() > ChallengeRules.ENTRY_PAGE;
        var page = rows.subList(0, Math.min(rows.size(), ChallengeRules.ENTRY_PAGE));
        var entries = cards.cards(viewer, page.stream().map(row -> row.get("entry_id", UUID.class)).toList(), Map.of(), null, false);
        String next = more ? encode("V", viewer.toString(), page.getLast().get("created_at", Instant.class).toString(),
                page.getLast().get("id", UUID.class).toString()) : null;
        long mine = challengeEntries.countLiveOwnedBy(viewer);
        long savedCount = saves.countVisible(viewer);
        return new SavedChallengeEntries(entries, mine, savedCount, next);
    }

    @Transactional(readOnly = true)
    public EntryCommentPage comments(UUID viewer, UUID entryId, String cursor) {
        refuseIf(!locks.visible(viewer, entryId, true), 404, "entry_not_found");
        String[] after = cursor == null || cursor.isBlank() ? null : decode(cursor, "C", 3);
        if (after != null && !after[1].equals(entryId.toString())) throw invalidCursor(cursor);
        var query = em.createNativeQuery(EntryCommentJpaRepository.COMMENT + " WHERE cm.entry_id=:entry AND " + ChallengeVisibility.VISIBLE_COMMENT
                + (after == null ? "" : " AND (cm.created_at,cm.id)<(:at,:after) ") + " ORDER BY cm.created_at DESC,cm.id DESC", Tuple.class)
                .setParameter("entry", entryId).setParameter("viewer", viewer).setMaxResults(ChallengeRules.ENTRY_PAGE + 1);
        if (after != null) {
            try { query.setParameter("at", Instant.parse(after[2]).atOffset(ZoneOffset.UTC)).setParameter("after", UUID.fromString(after[3])); }
            catch (RuntimeException invalid) { throw invalidCursor(cursor); }
        }
        var rows = NativeTuples.list(query);
        boolean more = rows.size() > ChallengeRules.ENTRY_PAGE;
        var comments = rows.subList(0, Math.min(rows.size(), ChallengeRules.ENTRY_PAGE)).stream().map(row -> comment(row, viewer)).toList();
        String next = more ? encode("C", entryId.toString(), comments.getLast().createdAt().toString(),
                comments.getLast().id().toString()) : null;
        return new EntryCommentPage(comments, next);
    }

    @Transactional
    public CommentCreation comment(UUID viewer, UUID entryId, UUID requestId, String fingerprint, String body, Instant now) {
        // 재전송 확인이 한도·노출 검사보다 먼저다 — 응답을 잃은 재전송이 두 번째 댓글이나 429가 되지 않는다. 사람 행은
        // 작성자와 함께 id 순서로 잠가야 하므로(EntryLocks) 먼저 잠그지 않고 읽고, 잠근 뒤 한 번 더 본다.
        CommentCreation replayed = replayComment(viewer, requestId, fingerprint);
        if (replayed != null) return replayed;
        var target = locks.entry(viewer, entryId, now, false, true);
        replayed = replayComment(viewer, requestId, fingerprint);
        if (replayed != null) return replayed;
        Instant midnight = ChallengeRules.koreanMidnight(now);
        refuseIf(comments.countSince(viewer, midnight) >= ChallengeRules.DAILY_COMMENTS, 429, "daily_comment_limit");
        UUID id = UUID.randomUUID();
        comments.insert(id, entryId, viewer, body, EntryCommentStatus.VISIBLE, requestId, fingerprint, now);
        events.record(target.author(), "entry_commented", viewer, target.challengeId(), entryId, id, "comment:" + id, now);
        return new CommentCreation(commentById(id, viewer), true);
    }

    private CommentCreation replayComment(UUID viewer, UUID requestId, String fingerprint) {
        var previous = comments.findReplay(viewer, requestId);
        if (previous.isEmpty()) return null;
        refuseIf(!fingerprint.equals(previous.get().requestFingerprint().strip()), 422, "request_fingerprint_mismatch");
        return new CommentCreation(commentById(previous.get().id(), viewer), false);
    }

    @Transactional
    public void deleteComment(UUID viewer, UUID commentId, Instant now) {
        locks.people(viewer, viewer, false);
        var locked = comments.lockOwned(commentId, viewer).orElseThrow(() -> new ApiException(404, "comment_not_found"));
        if (locked.deletedAt() != null) return;
        comments.purge(commentId, now);
        reports.purgeCommentCopies(commentId);
    }

    @Transactional(readOnly = true)
    public BlockedUsers blocks(UUID viewer) {
        return new BlockedUsers(blocks.byUser(viewer).stream()
                .map(row -> new BlockedUser(row.get("blocked_id", UUID.class), row.get("name", String.class),
                        row.get("created_at", Instant.class))).toList());
    }

    private EntryComment commentById(UUID id, UUID viewer) {
        return comment(comments.comment(id).getFirst(), viewer);
    }

    /** 작성자 이름·사진은 지금의 프로필 것이고, 탈퇴했으면 이름이 바뀌고 사진은 싣지 않는다. 그 밖의 프로필 정보는 싣지 않는다. */
    private EntryComment comment(Tuple row, UUID viewer) {
        boolean withdrawn = !"active".equals(row.get("author_status", String.class));
        UUID author = row.get("user_id", UUID.class);
        return new EntryComment(row.get("id", UUID.class), new ChallengeParticipant(author, withdrawn ? WITHDRAWN : row.get("author_name", String.class),
                withdrawn ? null : cards.photoUrl(row.get("author_photo_key", String.class))),
                row.get("body", String.class), row.get("created_at", Instant.class), viewer.equals(author), withdrawn,
                row.get("status", String.class));
    }

    record CommentCreation(EntryComment comment, boolean created) { }

    record EntryLikeState(long likeCount, boolean liked) { }

    record EntrySaveState(boolean saved) { }

    record SavedChallengeEntries(List<ChallengeEntry> entries,
            @Schema(description = "삭제되지 않은 내 참여작 수") long myEntryCount,
            @Schema(description = "지금 보이는 저장한 참여작 수") long savedCount, @Schema(nullable = true) String nextCursor) { }

    record EntryComment(UUID id, @Schema(description = "현재 프로필 이름만. 탈퇴했으면 \"탈퇴한 사용자\"") ChallengeParticipant author,
            @Schema(nullable = true) String body, Instant createdAt, boolean isMine, boolean authorWithdrawn,
            @Schema(allowableValues = {"visible", "hidden"}, description = "hidden 은 신고로 숨겨진 내 댓글이다(작성자에게만 온다)")
            String status) { }

    record EntryCommentPage(List<EntryComment> comments, @Schema(nullable = true) String nextCursor) { }

    record UserBlockState(UUID userId, boolean blocked) { }

    record BlockedUser(UUID userId, String name, Instant createdAt) { }

    record BlockedUsers(List<BlockedUser> users) { }
}
