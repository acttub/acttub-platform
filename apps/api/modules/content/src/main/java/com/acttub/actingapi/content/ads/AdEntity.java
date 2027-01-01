package com.acttub.actingapi.content.ads;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code ads}(V66) — 직접(광고주)·자체(우리 앱) 광고 한 건.
 *
 * <p>값 목록 칸은 DB 값이자 API 값이라 문자열 그대로 둔다. 광고 표에는 CHECK 가 없고 허용 값은 {@code AdRules} 가 지킨다
 * (apps/api/CONTRACT.md §5-3). {@code slots} 는 {@code text[]} 이고 순서를 지킨다.
 */
@Entity
@Table(name = "ads")
class AdEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public String kind;

    @Column(nullable = false)
    public String status;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] slots;

    @Column(nullable = false)
    public String audience;

    @Column(nullable = false)
    public int priority;

    public String advertiserName;

    public String headline;

    public String body;

    public String imageLargeBanner;

    public String imageBanner;

    public String imageMediumRectangle;

    public String linkUrl;

    public String appPath;

    @Column(nullable = false)
    public int sharePercent;

    /** 이 광고를 보이지 않을 사용자 id(V103). 운영자가 SQL 로만 넣고, 등록·수정 문장은 쓰지 않는다. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "uuid[]", insertable = false, updatable = false)
    private UUID[] excludedUserIds = new UUID[0];

    public Instant startsAt;

    public Instant endsAt;

    @Column(nullable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false)
    public Instant updatedAt;

    protected AdEntity() {
    }

    public AdEntity(UUID id, String kind, String status, String[] slots, String audience, int priority,
            String advertiserName, String headline, String body, String imageLargeBanner, String imageBanner,
            String imageMediumRectangle, String linkUrl, String appPath, int sharePercent, Instant startsAt,
            Instant endsAt, Instant createdAt) {
        super(id);
        this.kind = kind;
        this.status = status;
        this.slots = slots.clone();
        this.audience = audience;
        this.priority = priority;
        this.advertiserName = advertiserName;
        this.headline = headline;
        this.body = body;
        this.imageLargeBanner = imageLargeBanner;
        this.imageBanner = imageBanner;
        this.imageMediumRectangle = imageMediumRectangle;
        this.linkUrl = linkUrl;
        this.appPath = appPath;
        this.sharePercent = sharePercent;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    public String[] getSlots() {
        return slots.clone();
    }

    public UUID[] getExcludedUserIds() {
        return excludedUserIds == null ? new UUID[0] : excludedUserIds.clone();
    }

}
