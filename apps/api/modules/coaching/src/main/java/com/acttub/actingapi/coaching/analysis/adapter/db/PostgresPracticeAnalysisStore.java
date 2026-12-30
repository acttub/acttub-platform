package com.acttub.actingapi.coaching.analysis.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.coaching.analysis.app.AnalysisContext;
import com.acttub.actingapi.coaching.analysis.app.AnalysisResult;
import com.acttub.actingapi.coaching.analysis.app.PracticeAnalysisStore;
import com.acttub.actingapi.coaching.practice.app.PracticeStageTransitions;
import com.acttub.actingapi.library.video.app.AnalyzedVideos;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 0.1.0 회차의 분석 저장소 — 큐는 {@code ai_jobs}, 결과는 {@code analyses}·{@code video_transcripts} 다.
 *
 * <p><b>완료는 한 트랜잭션이고 그 안에서 주인과 계정 상태를 다시 본다</b>(specs/practice 「연습 자료의 이관·삭제·
 * 탈퇴」). 이관이 먼저 끝났으면 회차의 주인이 이미 회원이라 결과는 회원의 것이 되고, 탈퇴가 먼저 끝났으면
 * 결과를 저장하지 않고 작업을 {@code account_deactivated} 로 닫는다. lease 는 {@link AiJobLedger} 가 본다 —
 * 다른 워커가 재선점했으면 완료가 거절되고 이 트랜잭션은 통째로 되돌아간다(CONTRACT §5-7).
 *
 * <p><b>결과는 완료 뒤 불변이다.</b> 같은 회차에 두 번째 분석이 끝나도 기록을 덮지 않는다({@code ON CONFLICT
 * DO NOTHING}) — 워커 재시도가 기록의 내용이나 판을 바꾸지 않는다.
 *
 * <p><b>받아쓰기는 영상 단위다.</b> 영상당 묶음 하나이고 같은 영상의 다음 회차는 새로 만들지 않는다.
 *
 * <p>자기 표({@code analyses})를 쓰는 기록 넣기만 HQL 이다. 다른 기능의 표에 쓰는 일은 그 주인의 Port 가 한다: 회차의 단계는
 * {@link PracticeStageTransitions}, 영상 길이와 받아쓰기는 {@link AnalyzedVideos}, 작업은 {@link AiJobLedger}. 다른 기능의 표
 * ({@code ai_jobs}·{@code practices}·{@code videos}·{@code upload_intents})를 읽거나 잠그는 문장은 native SQL 로
 * 둔다 — 다른 feature 의 Schema Entity 를 import 하지 않는다(apps/api/CONTRACT.md §5-1·§5-9).
 */
@Repository
class PostgresPracticeAnalysisStore implements PracticeAnalysisStore {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final EntityManager entityManager;
    private final AnalysisJpaRepository analyses;
    private final TransactionTemplate transaction;
    private final AiJobLedger jobs;
    private final PracticeStageTransitions stages;
    private final AnalyzedVideos videos;
    private final AccountRowLock accountRows;

    PostgresPracticeAnalysisStore(EntityManager entityManager, AnalysisJpaRepository analyses,
            PlatformTransactionManager transactionManager, AiJobLedger jobs, PracticeStageTransitions stages,
            AnalyzedVideos videos, AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.stages = stages;
        this.videos = videos;
        this.entityManager = entityManager;
        this.analyses = analyses;
        this.transaction = new TransactionTemplate(transactionManager);
        this.jobs = jobs;
    }

    /** 집은 워커가 죽어 lease 가 지난 작업도 다시 집는다. 앞 워커가 뒤늦게 끝내면 토큰이 달라 그 완료는 되돌아간다. */
    @Override
    public UUID claimNext(UUID leaseToken, Duration leaseDuration, Instant now) {
        AiJobLedger.Claimed claimed = jobs.claimNext("analyze", leaseToken, leaseDuration, now, true);
        return claimed == null ? null : claimed.id();
    }

    /**
     * 분석이 바깥 호출을 시작하기 전에 읽는 입력. 영상의 검증값({@code etag})은 보관함이 확정 때 적어 둔 것이라
     * 예약 장부에서 가져온다 — 없으면(직접 심은 영상) 워커가 견주지 않는다.
     */
    @Override
    public AnalysisContext getContext(UUID jobId) {
        List<Tuple> rows = list(entityManager.createNativeQuery("""
                SELECT j.user_id,p.id AS practice_id,v.object_key,v.content_type,v.duration_ms,
                       p.situation,p.character_context,p.goal,p.blockage_kind,p.blockage_detail,
                       p.experience_version,p.face_mosaic,
                       (SELECT etag FROM upload_intents u WHERE u.video_id=v.id ORDER BY finalized_at DESC LIMIT 1) AS etag
                FROM ai_jobs j
                JOIN practices p ON p.id=j.target_id
                JOIN videos v ON v.id=p.video_id
                WHERE j.id=:jobId
                  AND j.kind='analyze'
                """, Tuple.class)
                .setParameter("jobId", jobId));
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        return new AnalysisContext(
                jobId,
                row.get("practice_id", UUID.class),
                row.get("object_key", String.class),
                row.get("content_type", String.class),
                row.get("etag", String.class),
                row.get("duration_ms", Integer.class),
                row.get("situation", String.class),
                row.get("character_context", String.class),
                row.get("goal", String.class),
                row.get("blockage_kind", String.class),
                row.get("blockage_detail", String.class),
                row.get("experience_version", String.class),
                row.get("user_id", UUID.class),
                Boolean.TRUE.equals(row.get("face_mosaic", Boolean.class)));
    }

    @Override
    public UUID complete(UUID jobId, UUID leaseToken, AnalysisResult result, String model, Instant now) {
        return transaction.execute(tx -> {
            boolean active = lockOwner(jobId);
            List<Tuple> rows = list(entityManager.createNativeQuery("""
                    SELECT p.id AS practice_id,p.video_id
                    FROM ai_jobs j
                    JOIN practices p ON p.id=j.target_id
                    WHERE j.id=:jobId
                    FOR UPDATE OF p
                    """, Tuple.class)
                    .setParameter("jobId", jobId));
            if (rows.isEmpty()) {
                throw new IllegalStateException("ai job not found: " + jobId);
            }
            Tuple row = rows.getFirst();
            // 그만두기·탈퇴·연습 삭제가 작업을 먼저 닫았으면 늦게 끝난 결과를 받지 않는다. 작업 행을 잡아 두므로
            // 이 트랜잭션이 끝날 때까지 그쪽도 작업을 닫지 못한다.
            if (!"running".equals(jobs.lockStatus(jobId))) {
                return null;
            }
            // 탈퇴가 먼저 끝났으면 결과를 저장하지 않고 작업만 닫는다 — 닫힌 계정에 분석이 남지 않는다.
            if (!active) {
                jobs.fail(jobId, leaseToken, "account_deactivated", now);
                return null;
            }
            UUID practiceId = row.get("practice_id", UUID.class);
            UUID videoId = row.get("video_id", UUID.class);
            // 새 분석은 늘 legacy 모양이다. 신형 회차는 1층 분석 없이 빈 관찰 묶음이다(DirectVideoPreparation).
            // video_record_v1 행은 예전에 1층 영상 기록을 만들던 때의 것이고 읽기만 한다.
            JsonNode record = JSON.valueToTree(result.observationPack());
            UUID analysisId = UUID.randomUUID();
            // 못 본 구간이 있으면 partial 이다 — 채우지 않는다.
            boolean partial = result.observationPack() != null && !result.observationPack().uncertainties().isEmpty();
            // 관찰 묶음이 없으면 SQL NULL 이 아니라 JSON null 이다(record 는 NOT NULL).
            analyses.insertUnlessRecorded(analysisId, practiceId, "legacy", partial ? "partial" : "ready", model,
                    record == null ? JsonNodeFactory.instance.nullNode() : record, now);
            storeTranscript(videoId, result, now);
            // 분석 결과가 저장되면 대화로 넘어간다. 이미 닫힌 회차(취소·이관)는 되살리지 않는다.
            stages.analysisSaved(practiceId, now);
            videos.recordDuration(videoId, result.durationMs(), now);
            jobs.succeed(jobId, leaseToken, now);
            return analysisId;
        });
    }

    /**
     * 받아쓰기 묶음은 <b>영상당 하나</b>다. 같은 영상의 다음 회차가 분석돼도 새로 만들지 않고, 먼저 만든 묶음이
     * 그대로 재사용된다({@code uq_video_transcripts_video} 가 그것을 보장한다).
     */
    private void storeTranscript(UUID videoId, AnalysisResult result, Instant now) {
        if (result.observationPack() == null || result.observationPack().speech() == null) {
            return;
        }
        videos.keepTranscript(videoId, JSON.valueToTree(result.observationPack().speech()), now);
    }

    /**
     * 회차의 지금 주인을 잠그고 활성인지 본다. 이관·연습 삭제도 계정 행부터 잡으므로 여기서 줄을 선다(apps/api/CONTRACT.md §5-2).
     * 기다리는 사이에 주인이 바뀌었으면 새 주인을 잡는다.
     */
    private boolean lockOwner(UUID jobId) {
        while (true) {
            UUID owner = currentOwner(jobId);
            boolean active = accountRows.lockActive(owner);
            if (owner.equals(currentOwner(jobId))) {
                return active;
            }
        }
    }

    private UUID currentOwner(UUID jobId) {
        List<Tuple> rows = list(entityManager.createNativeQuery("""
                SELECT p.user_id FROM ai_jobs j JOIN practices p ON p.id=j.target_id WHERE j.id=:jobId
                """, Tuple.class).setParameter("jobId", jobId));
        if (rows.isEmpty()) {
            throw new IllegalStateException("ai job not found: " + jobId);
        }
        return rows.getFirst().get("user_id", UUID.class);
    }

    /**
     * 작업과 회차를 <b>한 트랜잭션에서</b> 닫는다({@link #sweepMaxAttempts} 도 같다) — 사이에서 끊기면 failed 작업 옆에 analyzing
     * 회차가 남아 갇힌다. 그만두기와 같이 회차 → 작업 순서로 잡고, 내 작업이 아니면 회차도 되돌린다. 닫힌 회차는 배우가 다시
     * 시도하면 되살아난다.
     */
    @Override
    public boolean fail(UUID jobId, UUID leaseToken, String errorCode, String classification, Instant now) {
        return transaction.execute(tx -> {
            stages.analysisFailed(jobId, now);
            boolean closed = jobs.fail(jobId, leaseToken, errorCode, now);
            if (!closed) {
                tx.setRollbackOnly();
            }
            return closed;
        });
    }

    @Override
    public void release(UUID jobId, UUID leaseToken, String classification, Instant now) {
        jobs.release(jobId, leaseToken, classification, now);
    }

    /** 시도를 다 써서 다시 집히지 않을 작업을 그 회차와 함께 닫는다(분석이 없으면 배우에게 보여 줄 것이 없다). */
    @Override
    public int sweepMaxAttempts(Instant now) {
        return transaction.execute(tx -> {
            List<UUID> closed = jobs.failExhausted("analyze", now);
            closed.forEach(jobId -> stages.analysisFailed(jobId, now));
            return closed.size();
        });
    }
}
