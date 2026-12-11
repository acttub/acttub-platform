package com.acttub.actingapi.coaching.practice.adapter.db;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountErasure;
import com.acttub.actingapi.account.auth.app.AccountErasureStep;
import com.acttub.actingapi.account.auth.app.ClosingAccount;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 지운 연습의 뒤처리를 한다 (account.withdraw).
 *
 * <p>앞서 지운 연습의 무료 횟수 표시와 보상형 광고로 받은 코칭 1회의 기록은 지우고, 보관 동의가 없으면 지운 연습에서 남겨 둔 영상도 지금 파기한다. 회차
 * ({@code practices})의 행은 사람과 끊어 남긴다 — 지우지 않는다.
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresPracticeAccountErasure implements AccountErasure {

    private final EntityManager entityManager;
    private final DeletedPracticeVideoPurge deletedVideos;

    PostgresPracticeAccountErasure(EntityManager entityManager, DeletedPracticeVideoPurge deletedVideos) {
        this.entityManager = entityManager;
        this.deletedVideos = deletedVideos;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.DELETED_PRACTICES);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        deletedVideos.forgetMarksOf(account.userId());
        // 보상형 광고로 받은 코칭 1회(SOMA-1067, V106)의 기록도 행째 지운다 — 그날 한도를 세는 데만 쓰는 값이다.
        entityManager.createQuery("delete from CoachingRewardEntity r where r.userId = :userId")
                .setParameter("userId", account.userId())
                .executeUpdate();
        return account.retainMedia() ? List.of() : deletedVideos.purgeAllOf(account.userId(), account.now());
    }
}
