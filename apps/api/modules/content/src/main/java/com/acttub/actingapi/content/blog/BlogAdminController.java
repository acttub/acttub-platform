package com.acttub.actingapi.content.blog;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.content.admin.AdminPatch;
import com.acttub.actingapi.content.admin.AdminService;
import com.acttub.actingapi.content.blog.BlogDtos.AdminBlogPost;
import com.acttub.actingapi.content.blog.BlogDtos.AdminBlogPostList;
import com.acttub.actingapi.content.blog.BlogDtos.AdminBlogImage;
import com.acttub.actingapi.content.blog.BlogDtos.BlogPostFields;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 블로그의 운영 경로(app.blog). 다른 {@code /v2/admin} 과 같이 {@code ADMIN_OPS_TOKEN} 을 Bearer 로 받고, 토큰을 주지 않은
 * 기동에는 통째로 없다({@link AdminService#ENABLED_WHEN}). 지우기는 없다 — 내리는 것은 {@code status=draft} 다.
 */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class BlogAdminController {
    private final BlogService blog;
    private final AdminPatch<BlogPostFields> patch;

    BlogAdminController(BlogService blog, ObjectMapper mapper) {
        this.blog = blog;
        this.patch = new AdminPatch<>(mapper, BlogPostFields.class);
    }

    @Operation(description = "초안까지 전부. 최근에 고친 것부터.")
    @GetMapping("/blog/posts")
    ResponseEntity<AdminBlogPostList> listBlogPosts() {
        return ok(200, new AdminBlogPostList(blog.all().stream().map(AdminBlogPost::of).toList()));
    }

    @Operation(description = "같은 slug 가 있으면 409 slug_taken. published 로 만들면 published_at 은 보낸 값이거나 지금이다.")
    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping("/blog/posts")
    ResponseEntity<AdminBlogPost> createBlogPost(
            @Valid @RequestBody BlogPostFields body) {
        return ok(201, AdminBlogPost.of(blog.create(body.toDraft())));
    }

    @Operation(description = "보낸 칸만 바꾼다. 처음 게시할 때 published_at 이 한 번 채워지고 이후 내렸다 올려도 그대로다. 없으면 404 post_not_found.")
    @PatchMapping("/blog/posts/{id}")
    ResponseEntity<AdminBlogPost> updateBlogPost(
            @PathVariable UUID id,
            @RequestBody JsonNode body) {
        ObjectNode changes = patch.changes(body);
        return ok(200, AdminBlogPost.of(blog.update(id, current -> {
            // 저장된 게시 시각은 글자로 바꾸지 않고 그대로 이어 간다. 보낸 값이 있을 때만 바뀐다.
            BlogDraft next = patch.merge(BlogPostFields.of(publishedAt(current, null)), changes).toDraft();
            return changes.has("published_at") ? next : publishedAt(next, current.publishedAt());
        })));
    }

    @Operation(description = "multipart 의 image 한 장. PNG·JPEG·WebP 만(아니면 415), 2MB 까지(넘으면 413). 글에 넣을 url 을 돌려준다.")
    @PostMapping(path = "/blog-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<AdminBlogImage> uploadBlogImage(
            @RequestParam("image") MultipartFile image) throws IOException {
        return ok(200, new AdminBlogImage(blog.uploadImage(image.getContentType(), image.getBytes())));
    }

    private static BlogDraft publishedAt(BlogDraft draft, Instant at) {
        return new BlogDraft(draft.slug(), draft.title(), draft.summary(), draft.category(), draft.coverImageUrl(),
                draft.bodyMarkdown(), draft.appCta(), draft.status(), at);
    }

    private static <T> ResponseEntity<T> ok(int status, T body) {
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(body);
    }
}
