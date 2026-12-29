package com.acttub.actingapi.coaching.memory;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.MemoryEpoch;
import com.acttub.actingapi.account.transfer.MemoryOwnership;
import com.acttub.actingapi.coaching.practice.PracticeOwners;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 배우가 직접 고치는 기억과 이관을 맡는다. 삭제와 이관 선택이 기억 세대를 올린다.
 * {@link ActorMemoryUpdates}는 예약할 때와 세대가 달라지면 쓰지 않는다.
 */
@Repository
public class ActorMemoryStore implements MemoryOwnership {
    private final ActorMemoryJpaRepository memories;
    private final PracticeOwners practiceOwners;
    private final MemoryEpoch epochs;
    private final TransactionTemplate transaction;

    ActorMemoryStore(ActorMemoryJpaRepository memories, PracticeOwners practiceOwners, MemoryEpoch epochs,
            PlatformTransactionManager transactionManager) {
        this.memories = memories;
        this.practiceOwners = practiceOwners;
        this.epochs = epochs;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public List<ActorMemory> list(UUID userId) {
        return memories.visible(userId).stream().map(ActorMemoryStore::memory).toList();
    }

    private static ActorMemory memory(Tuple row) {
        return new ActorMemory(
                row.get("field", String.class),
                row.get("value", String.class),
                "actor".equals(row.get("written_by", String.class)),
                row.get("source_practice_id", UUID.class),
                row.get("updated_at", Instant.class));
    }

    public Map<String, String> forPractice(UUID userId, UUID practiceId) {
        UUID sceneRoot = practiceId == null ? null : practiceOwners.groupOf(userId, practiceId);
        var rows = memories.scopedRows(userId).stream()
                .map(row -> new MemoryScope.Row(
                        row.field(), row.value(), "actor".equals(row.writtenBy()), row.sceneRootId()))
                .toList();
        return MemoryScope.forScene(rows, sceneRoot);
    }

    /** 같은 장면에 직접 쓴 칸은 갱신 작업이 덮지 못한다. 계정이 닫혔으면 null을 돌려준다. */
    public ActorMemory writeAsActor(UUID userId, String field, String value) {
        Instant now = Instant.now();
        return transaction.execute(tx -> {
            var rows = memories.writeAsActor(UUID.randomUUID(), userId, field, value, now.atOffset(ZoneOffset.UTC));
            return rows.isEmpty() ? null : memory(rows.getFirst());
        });
    }

    /**
     * 지운 것이 없어도 세대를 올린다 — "삭제 직후 늦게 끝난 갱신"뿐 아니라 "삭제 전에 예약만 된 갱신"도
     * 반영되지 않아야 하고, 그 둘을 가르는 것은 지운 행 수가 아니라 세대다.
     *
     * <p>세대를 먼저 올린다. 그 문장이 계정 행을 잡으므로 저장하던 갱신이 끝난 뒤에 지우고, 그 갱신이 쓴 것까지 지운다.
     */
    public void delete(UUID userId, String field) {
        transaction.executeWithoutResult(tx -> {
            bumpEpoch(userId);
            if (field == null) {
                memories.deleteAll(userId);
            } else {
                memories.deleteField(userId, field);
            }
        });
    }

    @Override
    public boolean hasMemory(UUID userId) {
        return memories.count(userId) > 0;
    }

    /** 트랜잭션을 열지 않는다 — 부르는 쪽(이관)의 것에 참여한다. */
    @Override
    public void discard(UUID userId) {
        memories.deleteAll(userId);
    }

    @Override
    public void reassign(UUID from, UUID to) {
        memories.reassign(from, to);
    }

    @Override
    public void bumpEpoch(UUID userId) {
        epochs.bump(userId);
    }
}
