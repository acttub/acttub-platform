package com.acttub.actingapi.coaching.coach.adapter;

import java.util.UUID;

import com.acttub.actingapi.coaching.coach.app.ActorProfile;
import com.acttub.actingapi.coaching.coach.app.CoachProfile;
import com.acttub.actingapi.account.profile.app.ProfileService;
import org.springframework.stereotype.Component;

/**
 * 코치가 프로필을 읽는 Port 의 구현. 프로필의 주인은 계정 도메인의 {@code profile} 이고, 코치는 그 읽기 창구
 * ({@link ProfileService#labeledProfileOf})를 본다. 화살표는 연습 코칭 → 계정 한 방향이다.
 *
 * <p>내주는 것은 <b>완성된</b> 프로필뿐이고 값은 표시말이다. 생년월일은 내주지 않는다 — 만 나이만 간다.
 */
@Component
class CoachProfileReader implements CoachProfile {

    private final ProfileService profiles;

    CoachProfileReader(ProfileService profiles) {
        this.profiles = profiles;
    }

    @Override
    public ActorProfile completeFor(UUID userId) {
        ProfileService.LabeledProfile profile = profiles.labeledProfileOf(userId);
        return profile == null ? null : new ActorProfile(
                profile.name(), profile.gender(), profile.age(), profile.directions(), profile.experience(), profile.goal());
    }
}
