package com.acttub.actingapi.community.challenge;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PostgresUserBlocking implements UserBlocking {

    private final UserBlockJpaRepository blocks;
    private final EntryLocks locks;
    private final AccountRowLock accountRows;

    PostgresUserBlocking(UserBlockJpaRepository blocks, EntryLocks locks, AccountRowLock accountRows) {
        this.blocks = blocks;
        this.locks = locks;
        this.accountRows = accountRows;
    }

    @Override
    @Transactional
    public void block(UUID blockerId, UUID blockedId, Counterpart counterpart, Instant now) {
        boolean exists = locks.people(blockerId, blockedId, true);
        refuseIf(!exists || counterpart == Counterpart.ACTIVE_ONLY && !accountRows.lockActive(blockedId),
                404, "user_not_found");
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
        return !blocks.eitherWay(first, second, Limit.of(1)).isEmpty();
    }
}
