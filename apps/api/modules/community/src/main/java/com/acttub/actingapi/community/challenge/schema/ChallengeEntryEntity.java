package com.acttub.actingapi.community.challenge.schema;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name="challenge_entries")
public class ChallengeEntryEntity extends AppGeneratedUuidEntity {
    @Column(name="challenge_id", nullable=false)
    private UUID challengeId;
    @Column(name="user_id", nullable=false)
    private UUID userId;
    @Column(name="video_id", nullable=true)
    private UUID videoId;
    @Column(name="caption", nullable=true)
    private String caption;
    @Column(name="content_version", nullable=false)
    private int contentVersion;
    @Column(name="published_at", nullable=true)
    private Instant publishedAt;
    @Convert(converter=ChallengeEntryVisibility.JpaConverter.class)
    @Column(name="visibility", nullable=false, columnDefinition="text")
    private ChallengeEntryVisibility visibility;
    @Convert(converter=ChallengeEntryStatus.JpaConverter.class)
    @Column(name="status", nullable=false, columnDefinition="text")
    private ChallengeEntryStatus status;
    @Column(name="view_count", nullable=false)
    private long viewCount;
    @Column(name="final_like_count", nullable=true)
    private Long finalLikeCount;
    @Column(name="final_eligible", nullable=true)
    private Boolean finalEligible;
    @Column(name="final_rank", nullable=true)
    private Integer finalRank;
    @Column(name="request_id", nullable=false)
    private UUID requestId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name="request_fingerprint", nullable=false, columnDefinition="char(64)")
    private String requestFingerprint;
    @Column(name="created_at", nullable=false)
    private Instant createdAt;
    @Column(name="updated_at", nullable=false)
    private Instant updatedAt;
    @Column(name="deleted_at", nullable=true)
    private Instant deletedAt;
    @Column(name="face_mosaic", nullable=false)
    private boolean faceMosaic;
    @Column(name="mosaic_status", nullable=true, columnDefinition="text")
    private String mosaicStatus;
    @Column(name="mosaic_key", nullable=true)
    private String mosaicKey;
    @Column(name="mosaic_attempts", nullable=false)
    private int mosaicAttempts;
    @Column(name="mosaic_next_at", nullable=true)
    private Instant mosaicNextAt;
    @Column(name="moderation_status", nullable=true, columnDefinition="text")
    private String moderationStatus;
    @Column(name="moderation_attempts", nullable=false)
    private int moderationAttempts;
    @Column(name="moderation_next_at", nullable=true)
    private Instant moderationNextAt;
    @Column(name="moderation_model", nullable=true, columnDefinition="text")
    private String moderationModel;
    @Column(name="moderated_at", nullable=true)
    private Instant moderatedAt;
    /** 공개 참여작 AI 검사가 본 얼굴 여부(SOMA-1066). 네이티브 쿼리만 쓰므로 엔티티 저장이 덮어쓰지 않게 읽기 전용이다. */
    @Column(name="face_visible", nullable=true, insertable=false, updatable=false)
    private Boolean faceVisible;
    @Column(name="face_attempts", nullable=false, insertable=false, updatable=false)
    private int faceAttempts;
    /** 공유 프레임 영상·미리보기의 객체 키(SOMA-1156). 네이티브 쿼리만 쓰므로 엔티티 저장이 덮어쓰지 않게 읽기 전용이다. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name="share_frame_keys", nullable=false, insertable=false, updatable=false, columnDefinition="text[]")
    private String[] shareFrameKeys;
    protected ChallengeEntryEntity() { }
    public UUID getChallengeId() { return challengeId; }
    public UUID getUserId() { return userId; }
    public UUID getVideoId() { return videoId; }
    public String getCaption() { return caption; }
    public int getContentVersion() { return contentVersion; }
    public Instant getPublishedAt() { return publishedAt; }
    public ChallengeEntryVisibility getVisibility() { return visibility; }
    public ChallengeEntryStatus getStatus() { return status; }
    public long getViewCount() { return viewCount; }
    public Long getFinalLikeCount() { return finalLikeCount; }
    public Boolean getFinalEligible() { return finalEligible; }
    public Integer getFinalRank() { return finalRank; }
    public UUID getRequestId() { return requestId; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public boolean isFaceMosaic() { return faceMosaic; }
    public String getMosaicStatus() { return mosaicStatus; }
    public String getMosaicKey() { return mosaicKey; }
    public int getMosaicAttempts() { return mosaicAttempts; }
    public Instant getMosaicNextAt() { return mosaicNextAt; }
    public String getModerationStatus() { return moderationStatus; }
    public int getModerationAttempts() { return moderationAttempts; }
    public Instant getModerationNextAt() { return moderationNextAt; }
    public String getModerationModel() { return moderationModel; }
    public Instant getModeratedAt() { return moderatedAt; }
    public Boolean getFaceVisible() { return faceVisible; }
    public int getFaceAttempts() { return faceAttempts; }
}
