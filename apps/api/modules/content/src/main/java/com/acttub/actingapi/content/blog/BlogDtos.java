package com.acttub.actingapi.content.blog;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 블로그(app.blog)의 요청·응답. 칸 이름은 snake_case 다. */
final class BlogDtos {
    private BlogDtos() {
    }

    // ─── 공개 ───────────────────────────────────────────────────────────

    record BlogPostSummary(String slug, String title, String summary,
            @Schema(allowableValues = {"practice", "admissions", "audition", "news"}) String category,
            @Schema(nullable = true) String coverImageUrl, Instant publishedAt, int readingMinutes) {

        static BlogPostSummary of(BlogPost post) {
            BlogDraft d = post.draft();
            return new BlogPostSummary(d.slug(), d.title(), d.summary(), d.category(), d.coverImageUrl(),
                    post.publishedAt(), post.readingMinutes());
        }
    }

    record BlogPostList(List<BlogPostSummary> items) {
    }

    record BlogPostDetail(String slug, String title, String summary,
            @Schema(allowableValues = {"practice", "admissions", "audition", "news"}) String category,
            @Schema(nullable = true) String coverImageUrl, Instant publishedAt, int readingMinutes, String authorName,
            String bodyMarkdown,
            @Schema(allowableValues = {"coaching", "reading", "challenge", "none"}) String appCta) {

        static BlogPostDetail of(BlogPost post) {
            BlogDraft d = post.draft();
            return new BlogPostDetail(d.slug(), d.title(), d.summary(), d.category(), d.coverImageUrl(),
                    post.publishedAt(), post.readingMinutes(), post.authorName(), d.bodyMarkdown(), d.appCta());
        }
    }

    // ─── 운영 ───────────────────────────────────────────────────────────

    /** 만들기·고치기가 받는 칸. 고치기는 보낸 칸만 얹는다. */
    record BlogPostFields(@NotNull @Schema(description = "^[a-z0-9]+(-[a-z0-9]+)*$, 80자 이하") String slug,
            @NotNull @Schema(description = "120자 이하") String title,
            @NotNull @Schema(description = "160자 이하") String summary,
            @NotNull @Schema(allowableValues = {"practice", "admissions", "audition", "news"}) String category,
            @Schema(nullable = true, description = "https 주소이거나 / 로 시작하는 경로(blog-images 가 돌려준 url)")
            String coverImageUrl,
            @NotNull String bodyMarkdown,
            @NotNull @Schema(allowableValues = {"coaching", "reading", "challenge", "none"}) String appCta,
            @NotNull @Schema(allowableValues = {"draft", "published"}) String status,
            @Schema(nullable = true, format = "date-time", description = "ISO-8601. 비우면 처음 게시할 때의 시각") String publishedAt) {

        BlogDraft toDraft() {
            return new BlogDraft(slug, title, summary, category, coverImageUrl, bodyMarkdown, appCta, status, parse(publishedAt));
        }

        private static Instant parse(String value) {
            if (value == null) {
                return null;
            }
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException invalid) {
                throw ApiValidationException.valueError(List.of("body", "published_at"),
                        "Value error, published_at must be an ISO-8601 date-time", value);
            }
        }

        static BlogPostFields of(BlogDraft d) {
            return new BlogPostFields(d.slug(), d.title(), d.summary(), d.category(), d.coverImageUrl(),
                    d.bodyMarkdown(), d.appCta(), d.status(),
                    d.publishedAt() == null ? null : d.publishedAt().toString());
        }
    }

    record AdminBlogPost(UUID id, String slug, String title, String summary,
            @Schema(allowableValues = {"practice", "admissions", "audition", "news"}) String category,
            @Schema(nullable = true) String coverImageUrl, String bodyMarkdown,
            @Schema(allowableValues = {"coaching", "reading", "challenge", "none"}) String appCta,
            @Schema(allowableValues = {"draft", "published"}) String status, String authorName,
            @Schema(nullable = true) Instant publishedAt, int readingMinutes, Instant createdAt, Instant updatedAt) {

        static AdminBlogPost of(BlogPost post) {
            BlogDraft d = post.draft();
            return new AdminBlogPost(post.id(), d.slug(), d.title(), d.summary(), d.category(), d.coverImageUrl(),
                    d.bodyMarkdown(), d.appCta(), d.status(), post.authorName(), post.publishedAt(),
                    post.readingMinutes(), post.createdAt(), post.updatedAt());
        }
    }

    record AdminBlogPostList(List<AdminBlogPost> items) {
    }

    record AdminBlogImage(@Schema(description = "글의 cover_image_url 이나 본문에 넣는 공개 주소") String url) {
    }
}
