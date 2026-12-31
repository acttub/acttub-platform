package com.acttub.actingapi.content.poster;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code app_posters}(V29·V58·V73·V156) — 앱 첫 화면 공지 포스터 한 장.
 *
 * <p>값 목록 칸은 DB 값이자 API 값이라 문자열 그대로 둔다. 허용 값은 DB 의 CHECK 와 {@code PosterRules} 가 지킨다.
 * {@code (slug, COALESCE(locale,''))} 유일은 표현식 유니크 인덱스 {@code uq_app_posters_slug_locale} 가 판정한다.
 * {@code platforms} 는 {@code text[]} 이고 순서를 지킨다.
 */
@Entity
@Table(name = "app_posters")
class AppPosterEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public String slug;

    @Column(nullable = false)
    public int revision;

    @Column(nullable = false)
    public boolean active;

    @Column(nullable = false)
    public int priority;

    public Instant startsAt;

    public Instant endsAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    private String[] platforms;

    public String locale;

    public String minAppVersion;

    @Column(nullable = false)
    public String frequency;

    @Column(nullable = false)
    public String audience;

    @Column(nullable = false)
    public boolean dismissible;

    public String badge;

    @Column(nullable = false)
    public String title;

    public String body;

    public String image;

    public String audio;

    public String ctaLabel;

    @Column(nullable = false)
    public String ctaAction;

    public String ctaTarget;

    public String footnote;

    public String imageBg;

    /** 처음 켠 시각. 켠 적이 없는 초안은 null 이다. */
    private Instant firstActiveAt;

    @Column(nullable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false)
    public Instant updatedAt;

    protected AppPosterEntity() {
    }

    public AppPosterEntity(UUID id, String slug, String[] platforms, String title, Instant createdAt) {
        super(id);
        this.slug = slug;
        this.revision = 1;
        this.platforms = platforms.clone();
        this.frequency = "daily";
        this.audience = "all";
        this.dismissible = true;
        this.title = title;
        this.ctaAction = "none";
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    public String[] getPlatforms() {
        return platforms.clone();
    }

}
