package com.acttub.actingapi.community.challenge;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 대사·기간·운영 상태. 삭제·탈퇴에도 개설 이력을 보존한다. */
@Entity
@Table(name = "challenges")
class ChallengeEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public String line;
    @Column(nullable = false)
    public String work;
    @Column(nullable = true)
    public String character;
    @Column(nullable = true)
    public String sceneNote;
    @Column(nullable = false)
    public int durationDays;
    @Convert(converter = ChallengeOrigin.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ChallengeOrigin origin;
    @Column(nullable = true)
    public UUID hostUserId;
    @Column(nullable = false)
    public UUID requestId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String requestFingerprint;
    @Column(nullable = true)
    public LocalDate featuredOn;
    @Column(nullable = false)
    public Instant startsAt;
    @Column(nullable = false)
    public Instant endsAt;
    @Convert(converter = ChallengeModeration.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ChallengeModeration moderation;
    @Column(nullable = true)
    public Instant deletedAt;
    @Convert(converter = ChallengeRankingState.JpaConverter.class)
    @Column(nullable = true, columnDefinition = "text")
    public ChallengeRankingState rankingState;
    @Column(nullable = true)
    public Instant finalizedAt;

    protected ChallengeEntity() { }
    public ChallengeEntity(UUID id, String line, String work, String character, String sceneNote, int durationDays,
            ChallengeOrigin origin, UUID hostUserId, UUID requestId, String requestFingerprint,
            LocalDate featuredOn, Instant startsAt, Instant endsAt) {
        super(id);
        this.line = line;
        this.work = work;
        this.character = character;
        this.sceneNote = sceneNote;
        this.durationDays = durationDays;
        this.origin = origin;
        this.hostUserId = hostUserId;
        this.requestId = requestId;
        this.requestFingerprint = requestFingerprint;
        this.featuredOn = featuredOn;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.moderation = ChallengeModeration.VISIBLE;
    }
    public void moderate(ChallengeModeration next) { moderation = next; }
    public void delete(Instant now) { deletedAt = now; }
}
