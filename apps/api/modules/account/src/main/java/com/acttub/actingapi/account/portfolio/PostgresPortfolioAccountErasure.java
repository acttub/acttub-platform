package com.acttub.actingapi.account.portfolio;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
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

    private final PortfolioPhotoJpaRepository photos;
    private final PortfolioJpaRepository portfolios;
    private final PortfolioPhotoCleanup cleanups;

    PostgresPortfolioAccountErasure(
            PortfolioPhotoJpaRepository photos, PortfolioJpaRepository portfolios, PortfolioPhotoCleanup cleanups) {
        this.photos = photos;
        this.portfolios = portfolios;
        this.cleanups = cleanups;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.PORTFOLIO);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        List<PortfolioPhotoEntity> all = photos.findByUserId(account.userId());
        List<UUID> scheduled = all.isEmpty()
                ? List.of()
                : cleanups.scheduleTwice(
                        account.userId(),
                        all.stream().map(e -> e.objectKey).toList(),
                        account.now(),
                        all.stream().map(e -> e.expiresAt).max(Instant::compareTo).orElseThrow());
        portfolios.erase(account.userId());
        return scheduled;
    }
}
