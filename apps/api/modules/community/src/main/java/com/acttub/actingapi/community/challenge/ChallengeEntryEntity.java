package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name="challenge_entries")
class ChallengeEntryEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID challengeId;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = true)
    public UUID videoId;
    @Column(nullable = true)
    public String caption;
    @Column(nullable = false)
    public int contentVersion;
    @Column(nullable = true)
    public Instant publishedAt;
    @Convert(converter=ChallengeEntryVisibility.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ChallengeEntryVisibility visibility;
    @Convert(converter=ChallengeEntryStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public ChallengeEntryStatus status;
    @Column(nullable = false)
    public long viewCount;
    @Column(nullable = true)
    public Long finalLikeCount;
    @Column(nullable = true)
    public Boolean finalEligible;
    @Column(nullable = true)
    public Integer finalRank;
    @Column(nullable = false)
    public UUID requestId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String requestFingerprint;
    @Column(nullable = false)
    public Instant createdAt;
    @Column(nullable = false)
    public Instant updatedAt;
    @Column(nullable = true)
    public Instant deletedAt;
    @Column(nullable = false)
    public boolean faceMosaic;
    @Column(nullable = true, columnDefinition = "text")
    public String mosaicStatus;
    @Column(nullable = true)
    public String mosaicKey;
    @Column(nullable = false)
    public int mosaicAttempts;
    @Column(nullable = true)
    public Instant mosaicNextAt;
    @Column(nullable = true, columnDefinition = "text")
    public String moderationStatus;
    @Column(nullable = false)
    public int moderationAttempts;
    @Column(nullable = true)
    public Instant moderationNextAt;
    @Column(nullable = true, columnDefinition = "text")
    public String moderationModel;
    @Column(nullable = true)
    public Instant moderatedAt;
    /** 공개 참여작 AI 검사가 본 얼굴 여부(SOMA-1066). 네이티브 쿼리만 쓰므로 엔티티 저장이 덮어쓰지 않게 읽기 전용이다. */
    @Column(nullable = true, insertable = false, updatable = false)
    public Boolean faceVisible;
    @Column(nullable = false, insertable = false, updatable = false)
    public int faceAttempts;
    /** 공유 프레임 영상·미리보기의 객체 키(SOMA-1156). 네이티브 쿼리만 쓰므로 엔티티 저장이 덮어쓰지 않게 읽기 전용이다. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, insertable = false, updatable = false, columnDefinition = "text[]")
    private String[] shareFrameKeys;

    protected ChallengeEntryEntity() { }
}
