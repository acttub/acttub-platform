package com.acttub.actingapi.community.challenge;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.ReactionRepository.BlockedUsers;
import com.acttub.actingapi.community.challenge.ReactionRepository.UserBlockState;
import com.acttub.actingapi.community.challenge.ReactionRepository.CommentCreation;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntryCommentPage;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntryLikeState;
import com.acttub.actingapi.community.challenge.ReactionRepository.EntrySaveState;
import com.acttub.actingapi.community.challenge.ReactionRepository.SavedChallengeEntries;
import com.acttub.actingapi.community.challenge.ReportRepository.AdminChallengeReport;
import com.acttub.actingapi.community.challenge.ReportRepository.AdminChallengeReportPage;
import com.acttub.actingapi.community.challenge.ReportRepository.Filed;
import com.acttub.actingapi.community.challenge.ReportRepository.NewReport;
import com.acttub.actingapi.community.challenge.UserBlocking.Counterpart;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 좋아요·저장·댓글·차단·신고 (challenge.react, challenge.block, challenge.report). 모양 검사와 요청 지문은 여기서 한다. */
@Service
public class ReactionService {
    private static final Set<String> TARGETS = Set.of("entry", "comment", "challenge");
    private static final Set<String> REASONS = Set.of("copyright", "inappropriate", "spam", "duplicate", "other");
    private static final Set<String> RESOLUTIONS = Set.of("kept_hidden", "dismissed");
    private final ReactionRepository reactions;
    private final ReportRepository reports;
    private final UserBlocking blocking;
    private final ReportNotifier notifier;
    private final CanonicalJson canonical;
    private final Clock clock;

    public ReactionService(ReactionRepository reactions, ReportRepository reports, UserBlocking blocking, CanonicalJson canonical,
                           Clock clock) {
        this(reactions, reports, blocking, canonical, clock, ReportNotifier.NONE);
    }

    @Autowired
    public ReactionService(ReactionRepository reactions, ReportRepository reports, UserBlocking blocking, CanonicalJson canonical,
                           Clock clock, ReportNotifier notifier) {
        this.reactions = reactions; this.reports = reports; this.blocking = blocking; this.canonical = canonical; this.clock = clock;
        this.notifier = notifier == null ? ReportNotifier.NONE : notifier;
    }

    public EntryLikeState like(UUID viewer, UUID entryId, boolean on) {
        return reactions.like(viewer, entryId, on, clock.instant());
    }

    public EntrySaveState save(UUID viewer, UUID entryId, boolean on) {
        return reactions.save(viewer, entryId, on, clock.instant());
    }

    public SavedChallengeEntries saved(UUID viewer, String cursor) { return reactions.saved(viewer, cursor); }

    public EntryCommentPage comments(UUID viewer, UUID entryId, String cursor) {
        return reactions.comments(viewer, entryId, cursor);
    }

    public CommentCreation comment(UUID viewer, UUID entryId, UUID requestId, String rawBody) {
        InputCharset.require(rawBody);
        String body = ChallengeRules.trim(rawBody);
        if (!ChallengeRules.length(body, 1, ChallengeRules.COMMENT_MAX)) {
            throw ApiValidationException.valueError(List.of("body", "body"), "Value error, invalid length", rawBody);
        }
        return reactions.comment(viewer, entryId, requestId, canonical.fingerprint(Arrays.asList(entryId.toString(), body)), body,
                clock.instant());
    }

    public void deleteComment(UUID viewer, UUID commentId) { reactions.deleteComment(viewer, commentId, clock.instant()); }

    public UserBlockState block(UUID viewer, UUID target, boolean on) {
        refuseIf(viewer.equals(target), 422, "self_block");
        if (on) blocking.block(viewer, target, Counterpart.ACTIVE_ONLY, clock.instant());
        else blocking.unblock(viewer, target);
        return new UserBlockState(target, on);
    }

    public BlockedUsers blocks(UUID viewer) { return reactions.blocks(viewer); }

    public Filed report(UUID reporter, UUID requestId, String targetType, UUID targetId, String reason, String rawNote) {
        if (!TARGETS.contains(targetType)) {
            throw ApiValidationException.valueError(List.of("body", "target_type"), "Value error, invalid target_type", targetType);
        }
        if (!REASONS.contains(reason)) {
            throw ApiValidationException.valueError(List.of("body", "reason"), "Value error, invalid reason", reason);
        }
        InputCharset.require(rawNote);
        String note = rawNote == null ? "" : ChallengeRules.trim(rawNote);
        if (!ChallengeRules.length(note, 0, ChallengeRules.REPORT_NOTE_MAX)) {
            throw ApiValidationException.valueError(List.of("body", "note"), "Value error, invalid length", rawNote);
        }
        String kept = note.isEmpty() ? null : note;
        Filed filed = reports.file(reporter, requestId, canonical.fingerprint(Arrays.asList(targetType, targetId.toString(), reason, kept)),
                new NewReport(targetType, targetId, reason, kept), clock.instant());
        // 저장소가 커밋한 뒤 새 신고만 팀에 알린다(재전송은 같은 신고라 다시 알리지 않는다). 알림 실패는 신고에 영향이 없다.
        if (filed.created()) {
            notifier.filed(new ReportNotifier.Notice(filed.receipt().id(), targetType, targetId, reason, kept, filed.targetText()));
        }
        return filed;
    }

    public AdminChallengeReportPage adminReports(String status, String cursor) {
        if (!Set.of("received", "reviewed").contains(status)) {
            throw ApiValidationException.valueError(List.of("query", "status"), "Value error, invalid status", status);
        }
        return reports.list(status, cursor);
    }

    public AdminChallengeReport resolve(UUID id, String resolution, String reviewer, String rawNote) {
        if (!RESOLUTIONS.contains(resolution)) {
            throw ApiValidationException.valueError(List.of("body", "resolution"), "Value error, invalid resolution", resolution);
        }
        String who = ChallengeRules.trim(reviewer);
        if (!ChallengeRules.length(who, 1, 100)) {
            throw ApiValidationException.valueError(List.of("body", "reviewer"), "Value error, invalid length", reviewer);
        }
        String note = rawNote == null ? null : ChallengeRules.trim(rawNote);
        return reports.resolve(id, resolution, who, note == null || note.isEmpty() ? null : note, clock.instant());
    }
}
