package com.acttub.actingapi.account.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.acttub.actingapi.account.auth.AuthFixtures;
import com.acttub.actingapi.platform.schema.ActingDirection;
import com.acttub.actingapi.platform.schema.ActingExperience;
import com.acttub.actingapi.platform.schema.ActingGoal;
import com.acttub.actingapi.platform.schema.ProfileGender;
import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.EntityManager;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;

/** 계정의 엔티티를 공개하지 않고 공통 매핑 시험에서 실제 저장 경로를 거친다. */
public final class ProfileFixtures {
    private ProfileFixtures() { }

    public static void persistProfile(EntityManager entityManager, UUID userId) {
        entityManager.persist(new UserProfileEntity(userId, "이름", ProfileGender.UNSPECIFIED,
                java.time.LocalDate.of(2001, 3, 14), ActingExperience.Y1_TO_3, ActingGoal.AUDITION));
    }

    public static void saveDirection(EntityManager entityManager, UUID userId) {
        new SimpleJpaRepository<UserProfileDirectionEntity, UUID>(UserProfileDirectionEntity.class, entityManager)
                .save(new UserProfileDirectionEntity(UUID.randomUUID(), userId, ActingDirection.STAGE));
    }

    public static void assertProfileRoundTrip(EntityManager entityManager, JdbcTemplate jdbc) {
        UUID userId = UUID.randomUUID();
        entityManager.persist(AuthFixtures.user(userId, null, UserStatus.ACTIVE));
        entityManager.persist(new UserProfileEntity(userId, "김배우", ProfileGender.FEMALE,
                java.time.LocalDate.of(2001, 3, 14), ActingExperience.EXAM_PREP, ActingGoal.PROFESSIONAL));
        entityManager.flush();
        entityManager.persist(new UserProfileDirectionEntity(UUID.randomUUID(), userId, ActingDirection.MEDIA));
        entityManager.flush();
        entityManager.clear();

        UserProfileEntity loaded = entityManager.find(UserProfileEntity.class, userId);
        assertThat(loaded.name).isEqualTo("김배우");
        assertThat(loaded.gender).isEqualTo(ProfileGender.FEMALE);
        assertThat(loaded.birthDate).isEqualTo(java.time.LocalDate.of(2001, 3, 14));
        assertThat(loaded.experience).isEqualTo(ActingExperience.EXAM_PREP);
        assertThat(loaded.goal).isEqualTo(ActingGoal.PROFESSIONAL);
        assertThat(loaded.photoKey).isNull();
        assertThat(loaded.bio).isNull();
        assertThat(loaded.ageBand).isNull();
        // 토글 셋의 기본값은 모두 켜짐이다 (account.notification).
        assertThat(loaded.notifyAnalysisDone).isTrue();
        assertThat(loaded.notifyChallenge).isTrue();
        assertThat(loaded.notifyEveningReminder).isTrue();
        assertThat(loaded.createdAt).isNotNull();

        // DB 에 실제로 들어간 값은 결정 12 의 값 이름이다.
        assertThat(jdbc.queryForMap(
                "SELECT gender, experience, goal FROM user_profiles WHERE user_id = ?", userId))
                .containsEntry("gender", "female")
                .containsEntry("experience", "exam_prep")
                .containsEntry("goal", "professional");
        assertThat(jdbc.queryForList(
                "SELECT direction FROM user_profile_directions WHERE user_id = ?", String.class, userId))
                .containsExactly("media");
    }
}
