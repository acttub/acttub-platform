package com.acttub.actingapi.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import jakarta.persistence.EntityManager;

/** 공통 매핑 시험에서 기능 안의 엔티티를 실제 저장 경로로 다룬다. */
public final class PushFixtures {
    private PushFixtures() { }

    public static Class<?> tokenType() {
        return PushTokenEntity.class;
    }

    public static void assertRebound(EntityManager entityManager, UUID firstId, UUID secondUser, String token) {
        PushTokenEntity loaded = entityManager.find(PushTokenEntity.class, firstId);
        assertThat(loaded.id).isEqualTo(firstId);
        assertThat(loaded.userId).isEqualTo(secondUser);
        assertThat(loaded.token).isEqualTo(token);
        assertThat(loaded.platform).isEqualTo("android");
        assertThat(loaded.createdAt).isNotNull();
        assertThat(loaded.updatedAt).isNotNull();
    }
}
