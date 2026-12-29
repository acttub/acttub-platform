package com.acttub.actingapi.community.message;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 메시지에서 읽는 이름·사진과 계정 상태. {@link MessagePeopleReader}가 계정 모듈의 프로필 읽기 창구를 부른다.
 * 메시지 저장소는 {@code users}·{@code user_profiles}를 읽지 않는다.
 */
interface MessagePeople {

    /** 여러 사람을 한 번에, 계정 id 로. 없는 계정은 들어 있지 않다. */
    Map<UUID, Person> find(Collection<UUID> userIds);

    /** 계정이 없으면 {@code null}. */
    default Person find(UUID userId) {
        return find(List.of(userId)).get(userId);
    }

    /**
     * @param name 공개 이름(없으면 {@code null}). 탈퇴했으면 파기돼 {@code null} 이다
     * @param photoUrl 프로필 사진을 볼 짧은 주소. 사진이 없거나 스토리지가 없으면 {@code null}
     * @param active 계정이 활성인가(탈퇴하면 거짓)
     * @param member 게스트가 아닌 회원인가
     */
    record Person(UUID id, String name, String photoUrl, boolean active, boolean member) {
    }
}
