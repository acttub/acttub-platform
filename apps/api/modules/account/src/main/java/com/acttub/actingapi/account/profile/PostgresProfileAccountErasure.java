package com.acttub.actingapi.account.profile;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.acttub.actingapi.account.auth.AccountErasure;
import com.acttub.actingapi.account.auth.AccountErasureStep;
import com.acttub.actingapi.account.auth.ClosingAccount;
import com.acttub.actingapi.account.portfolio.PortfolioPhotoStorage;
import org.springframework.stereotype.Repository;

/**
 * 계정을 닫을 때 {@code profile} 의 표에서 하는 일: 프로필, 가입 유입 기록, 유입 경로 답 (account.withdraw).
 *
 * <p>트랜잭션을 열지 않는다 — 계정을 닫는 트랜잭션에 참여한다.
 */
@Repository
class PostgresProfileAccountErasure implements AccountErasure {

    private final ProfileRepository profiles;
    private final SignupAttributionRepository attributions;
    private final AccountCleanupLedger cleanups;

    PostgresProfileAccountErasure(
            ProfileRepository profiles, SignupAttributionRepository attributions, AccountCleanupLedger cleanups) {
        this.attributions = attributions;
        this.profiles = profiles;
        this.cleanups = cleanups;
    }

    @Override
    public Set<AccountErasureStep> steps() {
        return EnumSet.of(AccountErasureStep.SIGNUP_ATTRIBUTION, AccountErasureStep.DISCOVERY_ANSWER, AccountErasureStep.PROFILE);
    }

    @Override
    public List<UUID> erase(AccountErasureStep step, ClosingAccount account) {
        switch (step) {
            case SIGNUP_ATTRIBUTION -> attributions.discardAttribution(account.userId());
            case DISCOVERY_ANSWER -> attributions.deleteAnswer(account.userId());
            case PROFILE -> {
                return blurProfile(account);
            }
            default -> throw new IllegalArgumentException("not a profile step: " + step);
        }
        return List.of();
    }

    /**
     * 이름·사진·소개를 지우고 생년월일을 연령대로 뭉갠다. 알림 토글은 끈다. 이미 뭉갠 프로필은 연령대를 그대로 둔다.
     *
     * <p>프로필 사진(대기 중인 올리기 포함)의 객체 삭제는 키를 비우기 전에 읽어 정리 장부에 올린다. 사진은 보관 동의와 무관하게
     * 지운다.
     *
     * @return 장부에 올린 객체 삭제의 id(사진이 없으면 빈 목록)
     */
    private List<UUID> blurProfile(ClosingAccount account) {
        UUID userId = account.userId();
        ProfileRepository.BeforeErasure profile = profiles.lockForErasure(userId);
        if (profile == null) {
            return List.of();
        }
        List<String> photoKeys = Stream.of(profile.photoKey(), profile.photoUploadKey())
                .filter(Objects::nonNull)
                .toList();
        List<UUID> scheduled = photoKeys.isEmpty()
                ? List.of()
                : cleanups.scheduleTwice(
                        userId, photoKeys, account.now(), account.now().plus(PortfolioPhotoStorage.UPLOAD_TTL));
        profiles.blur(userId, profile.birthDate() == null ? null : AgeBand.of(profile.birthDate(), account.today()));
        return scheduled;
    }
}
