package com.acttub.actingapi.content.blog;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * {@code blog_posts}(V80) — 운영자가 쓰고 웹 블로그가 읽는 글 한 편.
 *
 * <p>{@code category}·{@code app_cta}·{@code status} 는 DB 값이자 API 값이라 문자열 그대로 둔다. 허용 값은 DB 의 CHECK 와
 * {@code BlogRules} 가 지킨다. {@code slug} 유일은 {@code uq_blog_posts_slug} 가 판정한다. {@code author_name} 은 앱이 쓰지
 * 않고 DB 기본값으로 채워진다.
 */
@Entity
@Table(name = "blog_posts")
class BlogPostEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public String slug;

    @Column(nullable = false)
    public String title;

    @Column(nullable = false)
    public String summary;

    @Column(nullable = false)
    public String category;

    @Column(nullable = false)
    public String bodyMarkdown;

    public String coverImageUrl;

    @Column(nullable = false)
    public String appCta;

    @Column(nullable = false)
    public String status;

    @Column(nullable = false, insertable = false, updatable = false)
    public String authorName;

    public Instant publishedAt;

    @Column(nullable = false, updatable = false)
    public Instant createdAt;

    @Column(nullable = false)
    public Instant updatedAt;

    protected BlogPostEntity() {
    }

    public BlogPostEntity(UUID id, String slug, String title, String summary, String category, String bodyMarkdown,
            String coverImageUrl, String appCta, String status, Instant publishedAt, Instant createdAt,
            Instant updatedAt) {
        super(id);
        this.slug = slug;
        this.title = title;
        this.summary = summary;
        this.category = category;
        this.bodyMarkdown = bodyMarkdown;
        this.coverImageUrl = coverImageUrl;
        this.appCta = appCta;
        this.status = status;
        this.publishedAt = publishedAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

}
