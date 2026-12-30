package com.acttub.actingapi.account.portfolio;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.integration.storage.StoredPhotos;
import com.acttub.actingapi.platform.schema.PortfolioCreditKind;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 상한과 순서를 다루는 연산은 <b>포트폴리오 행을 {@code FOR UPDATE} 로 잡은 채</b> 센다 — 두 기기가 동시에
 * 더해 상한을 넘기거나, 한쪽이 더하는 사이 다른 쪽의 순서 바꾸기가 그것을 빠뜨리지 못한다
 * (apps/api/CONTRACT.md §5-2). {@code sort_order} 에는 UNIQUE 가 없어 여러 행을 한 문장씩 고쳐도 된다(V7).
 *
 * <p>문장은 JPQL·HQL 이다(§5-9). {@link #lockOrCreate}는 {@link AccountRowLock}으로 계정부터 잠근다.
 */
@Repository
class PostgresPortfolioRepository implements AbandonedPortfolioPhotos, StoredPhotos {
    private final PortfolioJpaRepository portfolios;
    private final PortfolioCreditJpaRepository credits;
    private final PortfolioPhotoJpaRepository photos;
    private final TransactionTemplate transaction;
    private final PortfolioPhotoCleanup cleanup;
    private final AccountRowLock accountRows;

    PostgresPortfolioRepository(
            PortfolioJpaRepository portfolios,
            PortfolioCreditJpaRepository credits,
            PortfolioPhotoJpaRepository photos,
            PlatformTransactionManager transactionManager,
            PortfolioPhotoCleanup cleanup,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.portfolios = portfolios;
        this.credits = credits;
        this.photos = photos;
        this.transaction = new TransactionTemplate(transactionManager);
        this.cleanup = cleanup;
    }

    Portfolio find(UUID userId) {
        return portfolios.findById(userId)
                .map(row -> new Portfolio(
                        row.intro,
                        credits.listOf(userId).stream().map(PostgresPortfolioRepository::credit).toList(),
                        photos.uploadedOf(userId).stream()
                                .map(photo -> new Portfolio.Photo(photo.getId(), photo.objectKey))
                                .toList(),
                        new Portfolio.Share(row.shareEnabled, row.shareSlug)))
                .orElse(Portfolio.EMPTY);
    }

    void saveIntro(UUID userId, String intro) {
        lockOrCreate(userId, () -> portfolios.updateIntro(userId, intro));
    }

    Portfolio.Credit addCredit(UUID userId, String title, String role, int year, String kind, int limit) {
        return lockOrCreate(userId, () -> {
            if (credits.countByUserId(userId) >= limit) {
                return null;
            }
            UUID id = UUID.randomUUID();
            credits.append(id, userId, title, role, year, kind(kind));
            return new Portfolio.Credit(id, title, role, year, kind);
        });
    }

    /**
     * {@code RETURNING} 이 없어 고친 뒤 같은 트랜잭션에서 다시 읽는다(문장이 하나 는다). 고친 행은 이 트랜잭션이 잡고
     * 있어 그 사이에 바뀌지 않는다. 고친 행이 없으면 다시 읽지 않는다.
     */
    Portfolio.Credit updateCredit(
            UUID userId, UUID creditId, String title, String role, Integer year, String kind) {
        return transaction.execute(status -> {
            if (credits.patch(creditId, userId, title, role, year, kind == null ? null : kind(kind)) == 0) {
                return null;
            }
            return credits.findByIdAndUserId(creditId, userId).map(PostgresPortfolioRepository::credit).orElseThrow();
        });
    }

    boolean deleteCredit(UUID userId, UUID creditId) {
        return Boolean.TRUE.equals(transaction.execute(status -> credits.deleteOwned(creditId, userId) > 0));
    }

    boolean orderCredits(UUID userId, List<UUID> ids) {
        return reorder(userId, ids, () -> credits.idsOf(userId), (id, index) -> credits.moveTo(id, userId, index));
    }

    /**
     * 시한이 지난 올리기를 잡아 읽고 <b>그 행을 id 로</b> 지운다({@code DELETE … RETURNING} 대신, 치울 것이 있을 때만
     * 문장이 하나 는다). 앞서 잡은 포트폴리오 행이 그 회원의 사진 행이 새로 들어오는 것을 막고(FK 가 거는 잠금이
     * {@code FOR UPDATE} 뒤에서 기다린다), 잡은 행은 다른 트랜잭션이 지우지 못하니 읽은 키와 지운 행이 같다.
     */
    PhotoSlot beginPhoto(UUID userId, PendingPhoto photo, int limit, Instant now) {
        return lockOrCreate(userId, () -> {
            List<UUID> cleanups = discardExpired(userId, now, now);
            if (photos.countByUserId(userId) >= limit) {
                // 거절해도 치운 찌꺼기는 그대로 커밋된다.
                return new PhotoSlot(false, cleanups);
            }
            photos.save(new PortfolioPhotoEntity(
                    photo.id(), userId, photo.objectKey(), photo.mimeType(), photo.sizeBytes(), photo.expiresAt()));
            return new PhotoSlot(true, cleanups);
        });
    }

    @Override
    public List<String> photoKeys() {
        return photos.uploadedKeys();
    }

    @Override
    public void discardAbandoned(Instant expiredBefore, Instant now) {
        for (UUID owner : photos.ownersOfExpired(expiredBefore)) {
            transaction.executeWithoutResult(status -> {
                // 탈퇴는 사진을 행째 지우고 객체도 장부에 올린다. 그 사이 탈퇴한 회원이면 할 것이 없다.
                if (accountRows.lockActive(owner)) {
                    discardExpired(owner, expiredBefore, now);
                }
            });
        }
    }

    /**
     * 시한이 지난 올리기의 행을 지우고 객체 삭제를 같은 트랜잭션에서 장부에 남긴다 — 커밋 뒤에 저장소가 실패해도 키를 잃지
     * 않는다. 주소는 이미 죽었고, 바로 지워도 된다.
     */
    private List<UUID> discardExpired(UUID userId, Instant expiredBefore, Instant now) {
        List<PortfolioPhotoEntity> expired = photos.lockExpired(userId, expiredBefore);
        if (expired.isEmpty()) {
            return List.of();
        }
        photos.deleteRows(expired.stream().map(PortfolioPhotoEntity::getId).toList());
        return List.of(cleanup.schedule(userId, expired.stream().map((PortfolioPhotoEntity e) -> e.objectKey).toList(), now, now));
    }

    PendingPhoto photo(UUID userId, UUID photoId) {
        return photos.findByIdAndUserId(photoId, userId)
                .map(row -> new PendingPhoto(
                        row.getId(),
                        row.objectKey,
                        row.mimeType,
                        row.sizeBytes,
                        row.expiresAt,
                        row.uploadedAt != null))
                .orElse(null);
    }

    void completePhoto(UUID userId, UUID photoId, Instant now) {
        lockOrCreate(userId, () -> photos.complete(photoId, userId, now));
    }

    /** 사진 행을 잡아 읽고 그 행을 id 로 지운다({@code DELETE … RETURNING} 대신, 찾았을 때 문장이 하나 는다). */
    List<UUID> deletePhoto(UUID userId, UUID photoId, Instant now) {
        return transaction.execute(status -> {
            PortfolioPhotoEntity removed = photos.lockOwned(photoId, userId).orElse(null);
            if (removed == null) {
                return null;
            }
            photos.deleteRows(List.of(removed.getId()));
            return cleanup.scheduleTwice(userId, List.of(removed.objectKey), now, removed.expiresAt);
        });
    }

    boolean orderPhotos(UUID userId, List<UUID> ids) {
        return reorder(userId, ids, () -> photos.uploadedIdsOf(userId), (id, index) -> photos.moveTo(id, userId, index));
    }

    /** {@code RETURNING} 이 없어 고친 뒤 같은 트랜잭션에서 다시 읽는다(문장이 하나 는다). 행은 이 트랜잭션이 잡고 있다. */
    Portfolio.Share share(UUID userId, boolean enabled, String newSlug) {
        return lockOrCreate(userId, () -> {
            portfolios.updateShare(userId, enabled, newSlug);
            return portfolios.share(userId).orElseThrow();
        });
    }

    UUID sharedOwner(String slug) {
        return portfolios.sharedOwner(slug).orElse(null);
    }

    /**
     * 행이 없으면 만들고, 잠근 뒤 같은 트랜잭션에서 변경한다. 같은 회원의 상한·순서 연산이 여기서 줄을 선다.
     *
     * <p>그보다 먼저 <b>탈퇴와 같은 {@code users} 행</b>을 잡고 활성인지 본다. 탈퇴는 포트폴리오를 행째
     * 지우는데, 게이트를 지난 뒤에 탈퇴가 끝난 요청이 여기서 그 행을 다시 만들면 파기한 자료가 되살아난다.
     * {@code users} 는 {@code auth} 의 테이블이라 잠금은 {@code AccountRowLock} 이 잡는다. 이 확인은 쓰는 트랜잭션 안에
     * 있어야 뜻이 있다.
     */
    private <T> T lockOrCreate(UUID userId, Supplier<T> change) {
        return transaction.execute(status -> {
            if (!accountRows.lockActive(userId)) {
                throw new OwnerNotActive();
            }
            portfolios.createIfAbsent(userId);
            portfolios.lock(userId);
            return change.get();
        });
    }

    private boolean reorder(UUID userId, List<UUID> ids, Supplier<List<UUID>> current, BiConsumer<UUID, Integer> move) {
        return Boolean.TRUE.equals(lockOrCreate(userId, () -> {
            List<UUID> present = current.get();
            if (ids.size() != present.size() || !new HashSet<>(ids).equals(new HashSet<>(present))) {
                return false;
            }
            for (int index = 0; index < ids.size(); index++) {
                move.accept(ids.get(index), index);
            }
            return true;
        }));
    }

    private static PortfolioCreditKind kind(String kind) {
        return PortfolioCreditKind.valueOf(kind.toUpperCase(Locale.ROOT));
    }

    private static Portfolio.Credit credit(PortfolioCreditEntity row) {
        return new Portfolio.Credit(row.getId(), row.title, row.role, row.year, row.kind.dbValue());
    }

    /** 올릴 자리를 거절해도 시한이 지나 치운 객체는 커밋 뒤 정리한다. */
    record PhotoSlot(boolean accepted, List<UUID> cleanupOperationIds) {
    }

    record PendingPhoto(
            UUID id, String objectKey, String mimeType, long sizeBytes, Instant expiresAt, boolean uploaded) {
    }

    /** 게이트를 지난 뒤 계정이 닫혔다. 호출자가 오류 응답으로 바꾼다. */
    static final class OwnerNotActive extends RuntimeException {
        OwnerNotActive() {
            super("the portfolio owner is not an active account");
        }
    }
}
