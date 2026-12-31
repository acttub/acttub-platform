package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ActingDirection;
import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** {@code user_profile_directions} — 회원이 고른 추구하는 방향마다 한 행. */
@Entity
@Table(name = "user_profile_directions")
class UserProfileDirectionEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public UUID userId;

    @Convert(converter = ActingDirection.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ActingDirection direction;

    @Column(nullable = false, insertable = false, updatable = false)
    public Instant createdAt;

    protected UserProfileDirectionEntity() {
    }

    public UserProfileDirectionEntity(UUID id, UUID userId, ActingDirection direction) {
        super(id);
        this.userId = userId;
        this.direction = direction;
    }

}
