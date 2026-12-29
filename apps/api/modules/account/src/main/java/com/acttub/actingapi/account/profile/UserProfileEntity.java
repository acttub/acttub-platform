package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ActingExperience;
import com.acttub.actingapi.platform.schema.ActingGoal;
import com.acttub.actingapi.platform.schema.ProfileGender;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code user_profiles} — 회원당 하나. PK 가 {@code user_id} 로 <b>FK 겸 PK</b> 다
 * (apps/api/CONTRACT.md §5-3-2).
 *
 * <p>필수 여섯 항목의 컬럼이 NULL 을 허용한다. 0.1.0 이전 회원은 옛 닉네임만 {@code name} 에
 * 들고 오고, 다 채웠는지는 게이트가 요청마다 판정한다. 추구하는 방향은 복수 선택이라
 * {@link UserProfileDirectionEntity} 에 따로 있다.
 *
 * <p>알림 토글 셋의 DB 기본값은 켜짐이다. JPA 는 필드 값을 항상 INSERT 에 싣으므로 같은 값을
 * 초기화값으로 둔다 (apps/api/CONTRACT.md §5-3-3).
 */
@Entity
@Table(name = "user_profiles")
class UserProfileEntity {

    @Id
    @Column(nullable = false)
    public UUID userId;

    public String name;

    @Convert(converter = ProfileGender.JpaConverter.class)
    @Column(columnDefinition = "text")
    public ProfileGender gender;

    public LocalDate birthDate;

    @Convert(converter = ActingExperience.JpaConverter.class)
    @Column(columnDefinition = "text")
    public ActingExperience experience;

    @Convert(converter = ActingGoal.JpaConverter.class)
    @Column(columnDefinition = "text")
    public ActingGoal goal;

    public String photoKey;

    public String bio;

    /** 주소를 받고 아직 끝을 알리지 않은 사진 올리기. 넷은 함께 차고 함께 빈다 (V8). */
    public String photoUploadKey;

    public String photoUploadMimeType;

    public Long photoUploadSizeBytes;

    public Instant photoUploadExpiresAt;

    /** 탈퇴 때 생년월일을 뭉갠 5세 단위 연령대. 구간의 아래 끝이다(25 = 만 25~29세). */
    public Integer ageBand;

    /** 프로필을 처음 완성한 클라이언트 판(V44, 예: app/0.1.4). 처음 한 번만 적고 저장소 native SQL 이 쓴다. */
    private String signupClient;

    @Column(nullable = false)
    public boolean notifyAnalysisDone = true;

    @Column(nullable = false)
    public boolean notifyChallenge = true;

    @Column(nullable = false)
    public boolean notifyEveningReminder = true;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant updatedAt;

    protected UserProfileEntity() {
    }

    public UserProfileEntity(
            UUID userId,
            String name,
            ProfileGender gender,
            LocalDate birthDate,
            ActingExperience experience,
            ActingGoal goal) {
        this.userId = userId;
        this.name = name;
        this.gender = gender;
        this.birthDate = birthDate;
        this.experience = experience;
        this.goal = goal;
    }

}
