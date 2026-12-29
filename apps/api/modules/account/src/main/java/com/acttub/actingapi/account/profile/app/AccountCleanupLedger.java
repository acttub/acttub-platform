package com.acttub.actingapi.account.profile.app;

import com.acttub.actingapi.account.portfolio.app.PortfolioPhotoCleanup;

/**
 * 계정 일(프로필 사진, 탈퇴, 매일 정리)이 정리 장부({@code account_cleanup_operations})에 요구하는 것.
 *
 * <p>사진을 바꾸거나 지우는 트랜잭션이 옛 객체의 삭제를 <b>같은 트랜잭션에서</b> 장부에 올리고, 커밋 뒤에 시도한다. 탈퇴와 3년
 * 파기는 각 기능이 올린 정리의 id 를 모아 커밋 뒤에 한 번 시도한다(apps/api/CONTRACT.md §6-8). 사진 객체를 올리는 모양은 포트폴리오와 같아 그것을 잇는다.
 *
 * <p>선언은 쓰는 쪽(여기)에 있고 구현은 장부의 주인인 배관({@code operation})이 한다(ADR-017,
 * {@code portfolio/app/PortfolioPhotoCleanup} 과 같은 형태).
 */
public interface AccountCleanupLedger extends PortfolioPhotoCleanup {

    /**
     * 때가 된 정리를 다시 시도하고 기한이 지난 것을 치운다. 5분마다 도는 예약 작업과 같은 일이다.
     *
     * @return 이번에 시도한 정리의 수
     */
    int runDue();
}
