package com.acttub.actingapi.community.challenge.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.community.challenge.app.UserBlocking;
import com.acttub.actingapi.platform.web.ApiException;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresUserBlocking implements UserBlocking {

    private final EntityManager entityManager;
    private final UserBlockJpaRepository blocks;
    private final EntryLocks locks;
    private final AccountRowLock accountRows;

    PostgresUserBlocking(EntityManager entityManager, UserBlockJpaRepository blocks, EntryLocks locks, AccountRowLock accountRows) {
        this.entityManager = entityManager;
        this.blocks = blocks;
        this.locks = locks;
        this.accountRows = accountRows;
    }

    @Override
    @Transactional
    public void block(UUID blockerId, UUID blockedId, Counterpart counterpart, Instant now) {
        boolean exists = locks.people(blockerId, blockedId, true);
        if (!exists || counterpart == Counterpart.ACTIVE_ONLY && !accountRows.lockActive(blockedId)) {
            throw new ApiException(404, "user_not_found");
        }
        blocks.insertUnlessBlocked(UUID.randomUUID(), blockerId, blockedId, now);
    }

    @Override
    @Transactional
    public void unblock(UUID blockerId, UUID blockedId) {
        locks.people(blockerId, blockedId, true);
        blocks.remove(blockerId, blockedId);
    }

    @Override
    public boolean blockedEitherWay(UUID first, UUID second) {
        return !entityManager.createQuery("""
                        select b.id from UserBlockEntity b
                        where (b.blockerId = :first and b.blockedId = :second)
                           or (b.blockerId = :second and b.blockedId = :first)
                        """, UUID.class)
                .setParameter("first", first)
                .setParameter("second", second)
                .setMaxResults(1)
                .getResultList()
                .isEmpty();
    }
}
