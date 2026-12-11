package com.acttub.actingapi.coaching.report.adapter;

import java.util.UUID;

import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.coaching.report.app.ReportProfile;
import org.springframework.stereotype.Component;

/**
 * 노트가 프로필을 읽는 Port 의 구현. 코치의 것과 같은 프로필({@link ProfileService#labeledProfileOf})을 노트의 타입으로
 * 내준다 — 완성된 프로필만, 표시말로, 생년월일 대신 만 나이로. 화살표는 연습 코칭 → 계정 한 방향이다.
 */
@Component
class ReportProfileReader implements ReportProfile {

    private final ProfileService profiles;

    ReportProfileReader(ProfileService profiles) {
        this.profiles = profiles;
    }

    @Override
    public ActorProfile completeFor(UUID userId) {
        ProfileService.LabeledProfile profile = profiles.labeledProfileOf(userId);
        return profile == null ? null : new ActorProfile(
                profile.name(), profile.gender(), profile.age(), profile.directions(), profile.experience(), profile.goal());
    }
}
