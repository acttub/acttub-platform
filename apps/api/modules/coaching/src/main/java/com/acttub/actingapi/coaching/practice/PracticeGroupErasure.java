package com.acttub.actingapi.coaching.practice;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.account.auth.DeletedPracticeAccount;
import com.acttub.actingapi.account.auth.MediaRetention;
import com.acttub.actingapi.account.profile.DeletedPracticePurge;
import com.acttub.actingapi.library.video.SharedVideos;
import com.acttub.actingapi.library.video.GroupVideo;
import com.acttub.actingapi.library.video.VideoObjectCleanup;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 연습 삭제의 구현 (practice.library 「연습 삭제」, SOMA-985). 여기는 순서와 회차를 맡고, 다른 기능의 표는 그 주인이 고친다
 * (ADR-040): 보관 계정은 auth, 영상은 video, 작업·일지·평가·의견·기억은 {@link PracticeGroupErasureSequence} 의 자리마다 그 주인.
 *
 * <p><b>사람과 끊어 남기는 방법.</b> 회차·노트 평가·의견·작업 행의 {@code user_id} 를 「지운 연습 보관 계정」
 * ({@link DeletedPracticeAccount}, 신원·프로필이 없는 비활성 계정)으로 바꾼다. 분석·대화·노트는 회차를 따라가므로 함께
 * 떠난다. 모든 조회가 {@code user_id} 로 주인을 고르므로 지운 묶음은 목록·상세·이어하기 어디에도 다시 나오지 않는다.
 * 그 계정은 첫 삭제 때 만든다.
 *
 * <p>잠그는 순서는 탈퇴와 같다: {@code users} → 영상 → 회차. 회차를 만드는 쪽도 {@code users} 행부터 잡는다.
 */
@Repository
public class PracticeGroupErasure implements DeletedPracticePurge {

    private final PracticeJpaRepository practices;
    private final TransactionTemplate transaction;
    private final DeletedPracticeAccount keeperAccount;
    private final SharedVideos videos;
    private final PracticeGroupErasureSequence otherRecords;
    private final MediaRetention retention;
    private final VideoObjectCleanup cleanups;
    private final DeletedPracticeVideoPurge deletedVideos;

    private final AccountRowLock accountRows;

    PracticeGroupErasure(
            PracticeJpaRepository practices,
            PlatformTransactionManager transactionManager,
            DeletedPracticeAccount keeperAccount,
            SharedVideos videos,
            PracticeGroupErasureSequence otherRecords,
            MediaRetention retention,
            VideoObjectCleanup cleanups,
            DeletedPracticeVideoPurge deletedVideos,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.practices = practices;
        this.transaction = new TransactionTemplate(transactionManager);
        this.keeperAccount = keeperAccount;
        this.videos = videos;
        this.otherRecords = otherRecords;
        this.retention = retention;
        this.cleanups = cleanups;
        this.deletedVideos = deletedVideos;
    }

    /** 주인이 아니거나 비활성 계정이면 null이다. 삭제할 객체는 커밋 뒤에 처리한다. */
    public List<UUID> erase(UUID userId, UUID rootId, Instant now) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return null;
            }
            // 영상을 먼저 잡는다 — 회차 시작·이어하기와 겹쳐도 순서가 정해진다.
            List<GroupVideo> groupVideos = videos.lockOf(userId, rootId);
            var rows = practices.lockForDeletion(rootId, userId);
            List<UUID> practiceIds = rows.stream().map(PracticeJpaRepository.DeletionRow::id).toList();
            if (!practiceIds.contains(rootId)) {
                return null;
            }
            UUID keeper = keeperAccount.ensure(now);

            // 지운 회차의 시각은 남겨 오늘 쓴 무료 코칭 횟수에서 빠지지 않게 한다. 분석이 실패한 회차는 세지 않으므로 남기지 않는다.
            for (var row : rows) {
                if ("analysis_failed".equals(row.closeReason())) {
                    continue;
                }
                practices.markUse(UUID.randomUUID(), userId, row.createdAt(), row.readingSessionId() != null, now);
            }

            otherRecords.erase(new ErasedPracticeGroup(userId, rootId, practiceIds, keeper, now));

            List<String> keys = new ArrayList<>();
            boolean retain = retention.granted(userId);
            for (GroupVideo video : groupVideos) {
                if (usedOutsideGroup(video.id(), userId, rootId)) {
                    continue;
                }
                if (!video.purged()) {
                    if (retain) {
                        practices.retainVideo(video.id(), userId, now);
                    } else {
                        videos.purgeFile(video.id(), now);
                        keys.addAll(video.objectKeys());
                    }
                }
                videos.handOver(video.id(), keeper, now);
            }
            List<UUID> scheduled = keys.isEmpty()
                    ? List.of()
                    : List.of(cleanups.scheduleObjectDelete(userId, keys, now, now));

            practices.handOverGroup(rootId, userId, keeper, now);
            return scheduled;
        });
    }

    public void attempt(List<UUID> operationIds) {
        cleanups.attemptObjectDelete(operationIds);
    }

    @Override
    public List<UUID> purgeExpired(Instant deletedBefore, Instant now) {
        return transaction.execute(tx -> deletedVideos.purgeExpired(deletedBefore, now));
    }

    /**
     * 이 회원의 다른 묶음의 회차나 챌린지 참여작이 이 영상을 쓰면 영상은 보관함에 그대로 둔다. 먼저 지운 묶음의 회차는 영상을 가리킨
     * 채 보관 계정에 있으므로 세지 않는다.
     */
    private boolean usedOutsideGroup(UUID videoId, UUID userId, UUID rootId) {
        return practices.usedOutsideGroup(videoId, userId, rootId) != null;
    }
}
