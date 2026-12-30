package com.acttub.actingapi.community.community;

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
 * 계정을 닫을 때 게시판 글 사진의 행을 지우고(SOMA-873) 모집 중인 연습 파트너 모집을 마감한다(SOMA-1309) (account.withdraw).
 *
 * <p>글과 댓글의 행은 남아 "탈퇴한 사용자"로 보인다. 사진은 행을 지워 글에서 빠지게 한다(붙지 않은 올리기 포함). 사진 객체의
 * 삭제는 행을 지우기 전에 키를 읽어 정리 장부에 올린다. 사진은 보관 동의와 무관하게 지운다.
 *
 * <p>모집은 문의를 받을 사람도 마감할 사람도 없어지므로 「모집 중만」 목록에서 빠지게 한다. 이미 마감한 모집은 고르지 않아 다시
 * 불려도 처음 마감한 시각이 그대로다.
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresCommunityAccountErasure implements AccountErasure {

    private final PartnerRecruitmentJpaRepository recruitments;
    private final CommunityPostImageJpaRepository photos;
    private final CommunityImageCleanup cleanups;

    PostgresCommunityAccountErasure(PartnerRecruitmentJpaRepository recruitments,
            CommunityPostImageJpaRepository photos, CommunityImageCleanup cleanups) {
        this.recruitments = recruitments;
        this.photos = photos;
        this.cleanups = cleanups;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.COMMUNITY_IMAGES, AccountErasureStep.COMMUNITY_RECRUITMENTS);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        if (step == AccountErasureStep.COMMUNITY_RECRUITMENTS) {
            recruitments.closeByAuthor(account.userId(), account.now(), PartnerRecruitment.OPEN, PartnerRecruitment.CLOSED);
            return List.of();
        }
        return eraseImages(account);
    }

    private List<UUID> eraseImages(ClosingAccount account) {
        List<CommunityPostImageEntity> images = photos.uploadedBy(account.userId());
        List<UUID> scheduled = images.isEmpty()
                ? List.of()
                : cleanups.scheduleTwice(
                        account.userId(),
                        images.stream().flatMap(image -> CommunityImageKeys.stored(image.objectKey).stream()).toList(),
                        account.now(),
                        images.stream().map((CommunityPostImageEntity e) -> e.expiresAt).max(Instant::compareTo).orElseThrow());
        photos.deleteByUploader(account.userId());
        return scheduled;
    }
}
