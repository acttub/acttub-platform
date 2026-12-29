package com.acttub.actingapi.account.portfolio.adapter.db;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountErasure;
import com.acttub.actingapi.account.auth.app.AccountErasureStep;
import com.acttub.actingapi.account.auth.app.ClosingAccount;
import com.acttub.actingapi.account.portfolio.app.PortfolioPhotoCleanup;
import com.acttub.actingapi.account.portfolio.schema.PortfolioPhotoEntity;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 포트폴리오를 행째 지운다 (account.withdraw, account.portfolio).
 *
 * <p>경력·사진 행은 {@code ON DELETE CASCADE} 로 따라 지워진다. 공유 링크는 이 순간부터 404 다. 사진 객체의 삭제는 행을 지우기
 * 전에 키를 읽어 정리 장부에 올린다. 사진은 보관 동의와 무관하게 지운다.
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresPortfolioAccountErasure implements AccountErasure {

    private final EntityManager entityManager;
    private final PortfolioPhotoCleanup cleanups;

    PostgresPortfolioAccountErasure(EntityManager entityManager, PortfolioPhotoCleanup cleanups) {
        this.entityManager = entityManager;
        this.cleanups = cleanups;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.PORTFOLIO);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        List<PortfolioPhotoEntity> photos = entityManager
                .createQuery("select p from PortfolioPhotoEntity p where p.userId = :userId", PortfolioPhotoEntity.class)
                .setParameter("userId", account.userId())
                .getResultList();
        List<UUID> scheduled = photos.isEmpty()
                ? List.of()
                : cleanups.scheduleTwice(
                        account.userId(),
                        photos.stream().map(PortfolioPhotoEntity::getObjectKey).toList(),
                        account.now(),
                        photos.stream().map(PortfolioPhotoEntity::getExpiresAt).max(Instant::compareTo).orElseThrow());
        entityManager.createQuery("delete from PortfolioEntity p where p.userId = :userId")
                .setParameter("userId", account.userId())
                .executeUpdate();
        return scheduled;
    }
}
