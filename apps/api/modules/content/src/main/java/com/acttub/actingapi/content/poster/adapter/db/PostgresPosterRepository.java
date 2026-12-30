package com.acttub.actingapi.content.poster.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.content.poster.app.PosterRepository;
import com.acttub.actingapi.content.poster.domain.Poster;
import com.acttub.actingapi.content.poster.domain.PosterDraft;
import com.acttub.actingapi.content.poster.schema.AppPosterEntity;
import com.acttub.actingapi.platform.persistence.UniqueViolation;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 공지 포스터의 Postgres 구현 — {@code app_posters}(V29).
 *
 * <p>{@code (slug, COALESCE(locale,''))} 유일은 DB 가 판정한다 — 만들기는 {@code ON CONFLICT DO NOTHING} 의 0행,
 * 고치기는 겹치는 다른 행이 있으면 갱신하지 않는 조건의 0행으로 "이미 있다" 를 안다. HQL 에 {@code RETURNING} 이 없어 영향 행
 * 수가 1 이면 같은 트랜잭션에서 id 로 다시 읽는다. 쓴 행은 이 트랜잭션이 커밋까지 잡고 있어 읽은 값은 방금 쓴 값이다. 0 이면
 * 다시 읽지 않는다(apps/api/CONTRACT.md §5-9).
 *
 * <p>두 포스터를 함께 같은 {@code (slug, locale)} 로 고치면 둘 다 겹치는 행이 없다고 보고 뒤의 것은
 * {@code uq_app_posters_slug_locale} 에서 막힌다. 그 위반도 "이미 있다" 로 돌려준다.
 */
@Repository
class PostgresPosterRepository implements PosterRepository {

    private final AppPosterJpaRepository posters;
    private final TransactionTemplate transaction;

    PostgresPosterRepository(AppPosterJpaRepository posters, PlatformTransactionManager transactionManager) {
        this.posters = posters;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<Poster> live(String platform, String locale, Instant now) {
        return posters.live(platform, locale, now).stream().map(PostgresPosterRepository::poster).toList();
    }

    @Override
    public List<Poster> history(String platform, String locale, Instant now, int limit) {
        return posters.history(platform, locale, now, Limit.of(limit)).stream()
                .map(PostgresPosterRepository::poster).toList();
    }

    @Override
    public List<Poster> all() {
        return posters.all().stream().map(PostgresPosterRepository::poster).toList();
    }

    @Override
    public Optional<Poster> find(UUID id) {
        return posters.find(id).map(PostgresPosterRepository::poster);
    }

    @Override
    public Optional<Poster> insert(PosterDraft draft, Instant now) {
        UUID id = UUID.randomUUID();
        return transaction.execute(tx -> posters.insertUnlessTaken(id, draft.slug(), draft.active(), draft.priority(),
                draft.startsAt(), draft.endsAt(), platforms(draft), draft.locale(), draft.minAppVersion(),
                draft.frequency(), draft.audience(), draft.dismissible(), draft.badge(), draft.title(), draft.body(),
                draft.image(), draft.audio(), draft.ctaLabel(), draft.ctaAction(), draft.ctaTarget(), draft.footnote(),
                draft.imageBg(), firstActiveAt(draft, now), now) == 0 ? Optional.<Poster>empty() : find(id));
    }

    @Override
    public Optional<Poster> update(UUID id, PosterDraft draft, boolean bumpRevision, Instant now) {
        try {
            return transaction.execute(tx -> posters.updateUnlessTaken(id, bumpRevision, draft.slug(), draft.active(),
                    draft.priority(), draft.startsAt(), draft.endsAt(), platforms(draft), draft.locale(),
                    draft.minAppVersion(), draft.frequency(), draft.audience(), draft.dismissible(), draft.badge(),
                    draft.title(), draft.body(), draft.image(), draft.audio(), draft.ctaLabel(), draft.ctaAction(),
                    draft.ctaTarget(), draft.footnote(), draft.imageBg(),
                    firstActiveAt(draft, now), now) == 0 ? Optional.<Poster>empty() : find(id));
        } catch (DataIntegrityViolationException race) {
            if (UniqueViolation.of(race, "uq_app_posters_slug_locale")) {
                return Optional.empty();
            }
            throw race;
        }
    }

    /** 이번에 켜면 지금. 전에 켠 시각이 있으면 고치는 문장이 그것을 남긴다. */
    private static Instant firstActiveAt(PosterDraft draft, Instant now) {
        return draft.active() ? now : null;
    }

    private static String[] platforms(PosterDraft draft) {
        return draft.platforms().toArray(String[]::new);
    }

    private static Poster poster(AppPosterEntity row) {
        PosterDraft draft = new PosterDraft(row.getSlug(), row.isActive(), row.getPriority(), row.getStartsAt(),
                row.getEndsAt(), List.of(row.getPlatforms()), row.getLocale(), row.getMinAppVersion(),
                row.getFrequency(), row.getAudience(), row.isDismissible(), row.getBadge(), row.getTitle(),
                row.getBody(), row.getImage(), row.getAudio(), row.getCtaLabel(), row.getCtaAction(),
                row.getCtaTarget(), row.getFootnote(), row.getImageBg());
        return new Poster(row.getId(), row.getRevision(), draft, row.getCreatedAt(), row.getUpdatedAt());
    }
}
