package com.acttub.actingapi.account.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import com.acttub.actingapi.platform.schema.IdentityProvider;
import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;

/** 계정의 엔티티를 공개하지 않고 공통 매핑 시험에서 실제 저장 경로를 거친다. */
public final class AuthFixtures {
    private AuthFixtures() { }

    public static Class<?> repositoryType() {
        return PostgresAuthRepository.class;
    }

    public static AppGeneratedUuidEntity user(UUID id, String email, UserStatus status) {
        return new UserEntity(id, email, status);
    }

    public static String email(EntityManager entityManager, UUID userId) {
        return entityManager.find(UserEntity.class, userId).email;
    }

    public static void saveUser(EntityManager entityManager, UUID userId, String email) {
        new SimpleJpaRepository<UserEntity, UUID>(UserEntity.class, entityManager)
                .save(new UserEntity(userId, email, UserStatus.ACTIVE));
    }

    public static void saveLogin(EntityManager entityManager, UUID userId) {
        saveUser(entityManager, userId, "all-" + userId + "@example.test");
        new SimpleJpaRepository<UserIdentityEntity, UUID>(UserIdentityEntity.class, entityManager)
                .save(new UserIdentityEntity(UUID.randomUUID(), userId, IdentityProvider.GOOGLE, "uid-" + userId));
        new SimpleJpaRepository<RefreshTokenEntity, UUID>(RefreshTokenEntity.class, entityManager)
                .save(new RefreshTokenEntity(UUID.randomUUID(), userId, "a".repeat(64), null,
                        Instant.now(), Instant.now().plusSeconds(60)));
    }

    public static void assertUserRoundTrip(EntityManager entityManager, JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        entityManager.persist(new UserEntity(id, "a@example.test", UserStatus.ACTIVE));
        entityManager.flush();
        entityManager.clear();

        UserEntity loaded = entityManager.find(UserEntity.class, id);
        assertThat(loaded.status).isEqualTo(UserStatus.ACTIVE);
        assertThat(loaded.email).isEqualTo("a@example.test");
        assertThat(loaded.ageConfirmedAt).isNull();
        assertThat(loaded.deactivatedAt).isNull();
        // server_default 가 발동했다 — 필드 초기화값을 주지 않은 결과다 (apps/api/CONTRACT.md §5-3-3).
        assertThat(loaded.createdAt).isNotNull();

        // DB 에 실제로 들어간 값은 Python enum 의 .value 다.
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, id))
                .isEqualTo("active");
    }
}
