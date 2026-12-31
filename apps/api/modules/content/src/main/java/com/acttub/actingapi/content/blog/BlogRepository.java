package com.acttub.actingapi.content.blog;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.persistence.UniqueViolation;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@code blog_posts} 를 읽고 쓰는 문장. slug 를 다투는 넣기·고치기는 한 문장이다(apps/api/CONTRACT.md §5-9). */
interface BlogRepository extends Repository<BlogPostEntity, UUID> {

    @Query("""
            select p from BlogPostEntity p
            where p.status = 'published' and (:category is null or p.category = :category)
            order by p.publishedAt desc, p.id
            """)
    List<BlogPostEntity> publishedRows(String category, Limit limit);

    @Query("select p from BlogPostEntity p where p.status = 'published' and p.slug = :slug")
    Optional<BlogPostEntity> publishedBySlug(String slug);

    @Query("select p from BlogPostEntity p order by p.updatedAt desc, p.id")
    List<BlogPostEntity> allRows();

    @Query("select p from BlogPostEntity p where p.id = :id")
    Optional<BlogPostEntity> byId(UUID id);

    /** 같은 slug 가 있으면 0행이다. 함께 넣는 다른 트랜잭션이 있으면 그 커밋을 기다렸다가 판정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into BlogPostEntity (id, slug, title, summary, category, coverImageUrl, bodyMarkdown, appCta, status,
                                        publishedAt, createdAt, updatedAt)
            values (:id, :slug, :title, :summary, :category, :cover, :body, :cta, :status, :publishedAt, :now, :now)
            on conflict (slug) do nothing
            """)
    int insertUnlessSlugTaken(UUID id, String slug, String title, String summary, String category, String cover,
            String body, String cta, String status, Instant publishedAt, Instant now);

    /**
     * 다른 글이 그 slug 를 쓰면 0행이다. NOT EXISTS 는 문장 시작의 스냅숏으로 보므로, 함께 같은 slug 로 바꾸는 두 트랜잭션은
     * 둘 다 지나고 뒤의 것은 {@code uq_blog_posts_slug} 에서 막힌다. 그 위반은 {@code BlogRepository#update} 가 0행과
     * 같게 돌려준다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update BlogPostEntity p
            set p.slug = :slug, p.title = :title, p.summary = :summary, p.category = :category,
                p.coverImageUrl = :cover, p.bodyMarkdown = :body, p.appCta = :cta, p.status = :status,
                p.publishedAt = :publishedAt, p.updatedAt = :now
            where p.id = :id
              and not exists (select 1 from BlogPostEntity o where o.slug = :slug and o.id <> :id)
            """)
    int updateUnlessSlugTaken(UUID id, String slug, String title, String summary, String category, String cover,
            String body, String cta, String status, Instant publishedAt, Instant now);

    default List<BlogPost> published(String category, int limit) {
        return publishedRows(category, Limit.of(limit)).stream().map(BlogRepository::map).toList();
    }

    default Optional<BlogPost> findPublished(String slug) {
        return publishedBySlug(slug).map(BlogRepository::map);
    }

    default List<BlogPost> all() {
        return allRows().stream().map(BlogRepository::map).toList();
    }

    default Optional<BlogPost> find(UUID id) {
        return byId(id).map(BlogRepository::map);
    }

    /** 0행이면 다시 읽지 않는다. 쓴 행은 이 트랜잭션이 커밋까지 잡는다. */
    @Transactional
    default Optional<BlogPost> insert(BlogDraft draft, Instant publishedAt, Instant now) {
        UUID id = UUID.randomUUID();
        return insertUnlessSlugTaken(id, draft.slug(), draft.title(), draft.summary(),
                draft.category(), draft.coverImageUrl(), draft.bodyMarkdown(), draft.appCta(), draft.status(),
                publishedAt, now) == 0 ? Optional.<BlogPost>empty() : find(id);
    }

    default Optional<BlogPost> update(UUID id, BlogDraft draft, Instant publishedAt, Instant now) {
        try {
            return updateAndRead(id, draft, publishedAt, now);
        } catch (DataIntegrityViolationException race) {
            if (UniqueViolation.of(race, "uq_blog_posts_slug")) {
                return Optional.empty();
            }
            throw race;
        }
    }

    /** 같은 키를 동시에 고치다 난 유일성 충돌은 이 트랜잭션이 끝난 뒤 update에서 판정한다. */
    @Transactional
    default Optional<BlogPost> updateAndRead(UUID id, BlogDraft draft, Instant publishedAt, Instant now) {
        return updateUnlessSlugTaken(id, draft.slug(), draft.title(),
                draft.summary(), draft.category(), draft.coverImageUrl(), draft.bodyMarkdown(), draft.appCta(),
                draft.status(), publishedAt, now) == 0 ? Optional.<BlogPost>empty() : find(id);
    }

    private static BlogPost map(BlogPostEntity row) {
        BlogDraft draft = new BlogDraft(row.slug, row.title, row.summary, row.category,
                row.coverImageUrl, row.bodyMarkdown, row.appCta, row.status, row.publishedAt);
        return new BlogPost(row.getId(), draft, row.authorName, row.publishedAt, row.createdAt,
                row.updatedAt);
    }
}
