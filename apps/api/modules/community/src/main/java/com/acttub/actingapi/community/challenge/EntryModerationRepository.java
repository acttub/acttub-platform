package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.EntryModerationModel.Video;
import com.acttub.actingapi.community.challenge.EntryModerationVerdict.Decision;
import com.acttub.actingapi.platform.schema.ChallengeEntryStatus;
import com.acttub.actingapi.platform.schema.EntryReportReason;
import com.acttub.actingapi.platform.schema.EntryReportStatus;
import com.acttub.actingapi.platform.schema.EntryReportTarget;
import com.acttub.actingapi.platform.web.Hashing;
import jakarta.persistence.Tuple;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공개 참여작 AI 검사의 장부 (SOMA-907). 숨김·확인 필요·실패는 신고 목록에 사람이 아닌 신고(source='ai')로 남긴다 —
 * 운영은 사람 신고와 같은 화면에서 풀기·유지를 정한다.
 */
@Repository
class EntryModerationRepository {
    private static final EntryReportReason.JpaConverter REASONS = new EntryReportReason.JpaConverter();
    private final ChallengeEntryJpaRepository entries;
    private final EntryReportJpaRepository reports;
    private final ChallengeSettlement settlement;
    private final TransactionTemplate transaction;

    EntryModerationRepository(ChallengeEntryJpaRepository entries, EntryReportJpaRepository reports,
            ChallengeSettlement settlement, PlatformTransactionManager transactions) {
        this.entries = entries;
        this.reports = reports;
        this.settlement = settlement;
        this.transaction = new TransactionTemplate(transactions);
    }

    public Job claim(int maxAttempts, Instant now) {
        return transaction.execute(tx -> {
            for (UUID stale : entries.lockExhaustedModeration(maxAttempts, Limit.of(20))) closeFailed(stale, now);
            var rows = entries.claimModeration(maxAttempts, now.atOffset(ZoneOffset.UTC),
                    now.plus(ChallengeRules.RETRY_SOON).atOffset(ZoneOffset.UTC),
                    now.plus(ChallengeRules.RETRY_LATER).atOffset(ZoneOffset.UTC));
            if (rows.isEmpty()) return null;
            Tuple row = rows.getFirst();
            Number duration = (Number) row.get("duration_ms");
            return new Job(row.get("id", UUID.class), ((Number) row.get("moderation_attempts")).intValue(),
                    ((Number) row.get("content_version")).intValue(),
                    new Video(row.get("object_key", String.class), row.get("content_type", String.class),
                            duration == null ? 0 : duration.intValue()),
                    row.get("line", String.class), row.get("caption", String.class));
        });
    }

    public void judged(Job job, EntryModerationVerdict verdict, String model, Instant now) {
        transaction.executeWithoutResult(tx -> {
            ChallengeEntryJpaRepository.ModerationState entry = lock(job, now);
            if (entry == null || !current(job, entry) && !(aboutTheVideo(verdict) && undecided(entry))) return;
            String status = switch (verdict.decision()) {
                case PASS -> "passed";
                case HIDE -> "flagged";
                case REVIEW -> "review";
            };
            // 모델이 얼굴 여부를 답하지 않으면(null) 이미 아는 값을 지우지 않는다.
            entries.judge(job.entryId(), status, model, now, verdict.face());
            if (Boolean.FALSE.equals(verdict.face())) entries.openFaceless(job.entryId(), now);
            if (verdict.decision() == Decision.PASS) {
                if (entry.status() == ChallengeEntryStatus.HIDDEN_BY_REPORT && reportedByOnePerson(job.entryId()))
                    entries.releaseFromReports(job.entryId(), ChallengeEntryStatus.VISIBLE);
                return;
            }
            if (verdict.decision() == Decision.HIDE) entries.hideByReport(job.entryId(), now);
            report(job.entryId(), verdict.reportReason(), verdict.reportNote(), job.contentVersion(), job.caption(), now);
        });
    }

    public void fail(Job job, Instant now) {
        transaction.executeWithoutResult(tx -> {
            ChallengeEntryJpaRepository.ModerationState entry = lock(job, now);
            if (entry != null && current(job, entry)) closeFailed(job.entryId(), now);
        });
    }

    public List<FaceJob> claimFaces(int limit, int maxAttempts) {
        return transaction.execute(tx -> entries.claimFaces(maxAttempts, limit).stream().map(row -> {
                    Number duration = (Number) row.get("duration_ms");
                    return new FaceJob(row.get("id", UUID.class), new Video(row.get("object_key", String.class),
                            row.get("content_type", String.class), duration == null ? 0 : duration.intValue()));
                }).toList());
    }

    public void faceSeen(UUID entryId, boolean face) {
        transaction.executeWithoutResult(tx -> entries.fillFace(entryId, face));
    }

    /** 지우지 않은 참여작을 잠근다. 없으면 {@code null}. */
    private ChallengeEntryJpaRepository.ModerationState lock(Job job, Instant now) {
        var parent = entries.findChallengeId(job.entryId());
        if (parent.isEmpty()) return null;
        // 신고와 같은 순서로 잠근다 — 마감 집계가 먼저다.
        settlement.aggregateIfDue(parent.get(), now);
        return entries.lockModeration(job.entryId()).filter(row -> row.status() != ChallengeEntryStatus.DELETED).orElse(null);
    }

    /** 집은 그대로인가 — 아직 검사 차례이고 같은 시도, 같은 내용이다. */
    private static boolean current(Job job, ChallengeEntryJpaRepository.ModerationState row) {
        return "pending".equals(row.moderationStatus()) && row.moderationAttempts() == job.attempts()
                && row.contentVersion() == job.contentVersion();
    }

    /**
     * 집은 뒤 캡션이 바뀌었어도 붙일 판정인가 — 영상은 바뀌지 않으므로 숨김은 그대로 맞다. 광고·연락처(spam)는 캡션 때문일 수 있어
     * 바뀐 캡션으로 다시 검사한다.
     */
    private static boolean aboutTheVideo(EntryModerationVerdict verdict) {
        return verdict.decision() == Decision.HIDE && !"spam".equals(verdict.category());
    }

    /** 아직 판정이 없는가 — 검사 차례이거나, 비공개 중에 캡션이 바뀌어 결과를 비운 것이다. */
    private static boolean undecided(ChallengeEntryJpaRepository.ModerationState row) {
        return row.moderationStatus() == null || "pending".equals(row.moderationStatus());
    }

    /**
     * 숨은 참여작이 검사 전에 한 사람의 신고로 숨은 것인가. 통과한 참여작은 {@link ChallengeRules#PASSED_ENTRY_REPORT_THRESHOLD} 명부터 숨기므로 다시
     * 보이고, 신고는 운영이 볼 수 있게 남는다. 운영이 숨기기로 한 것은 그때 신고가 모두 닫혀 열린 신고가 없으므로 여기 들지 않는다.
     */
    private boolean reportedByOnePerson(UUID entryId) {
        int people = reports.findOpenReporters(EntryReportTarget.ENTRY, entryId).size();
        return people > 0 && people < ChallengeRules.PASSED_ENTRY_REPORT_THRESHOLD
                && reports.countOpen(EntryReportTarget.ENTRY, entryId) == people;
    }

    /** 잠근 참여작을 실패로 닫고 운영 확인으로 올린다. 영상은 보이게 둔다. */
    private void closeFailed(UUID entryId, Instant now) {
        entries.failModeration(entryId, now);
        var row = entries.findContent(entryId).orElseThrow();
        report(entryId, "other", EntryModerationVerdict.failureNote(), row.contentVersion(), row.caption(), now);
    }

    private void report(UUID entryId, String reason, String note, int version, String caption, Instant now) {
        UUID requestId = UUID.randomUUID();
        reports.insert(UUID.randomUUID(), EntryReportTarget.ENTRY, entryId, null, "ai", REASONS.convertToEntityAttribute(reason), note,
                EntryReportStatus.RECEIVED, version, caption, requestId,
                Hashing.sha256Hex(String.join("|", List.of("ai_moderation", entryId.toString(), String.valueOf(version),
                        requestId.toString())).getBytes(java.nio.charset.StandardCharsets.UTF_8)), now);
    }

    record Job(UUID entryId, int attempts, int contentVersion, EntryModerationModel.Video video, String line, String caption) { }

    record FaceJob(UUID entryId, EntryModerationModel.Video video) { }
}
