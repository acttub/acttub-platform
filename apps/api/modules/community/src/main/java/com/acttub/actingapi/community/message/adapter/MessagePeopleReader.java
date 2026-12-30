package com.acttub.actingapi.community.message.adapter;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.acttub.actingapi.community.message.app.MessagePeople;
import com.acttub.actingapi.account.profile.app.ProfileService;
import org.springframework.stereotype.Component;

/**
 * 1:1 메시지가 읽는 상대의 공개 정보(SOMA-1039). 프로필의 주인은 계정 도메인의 {@code profile} 이고, 메시지는 그 읽기 창구
 * ({@link ProfileService#publicPeopleOf})를 본다. 화살표는 챌린지·커뮤니티 → 계정 한 방향이다.
 */
@Component
class MessagePeopleReader implements MessagePeople {

    private final ProfileService profiles;

    MessagePeopleReader(ProfileService profiles) {
        this.profiles = profiles;
    }

    @Override
    public Map<UUID, Person> find(Collection<UUID> userIds) {
        return profiles.publicPeopleOf(userIds).entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> {
            ProfileService.PublicPerson person = entry.getValue();
            return new Person(entry.getKey(), person.name(), person.photoUrl(), person.active(), person.member());
        }));
    }
}
