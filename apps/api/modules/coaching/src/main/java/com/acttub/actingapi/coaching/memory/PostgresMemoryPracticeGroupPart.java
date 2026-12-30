package com.acttub.actingapi.coaching.memory;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.ErasedPracticeGroup;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasurePart;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasureStep;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * 연습을 지울 때 그 묶음에서 나온 배우 기억을 지운다 (practice.library 「연습 삭제」). 코치가 다시 꺼내지 않게 하려는 것이고,
 * 다른 연습에서 나온 기억은 그대로다.
 *
 * <p>트랜잭션을 열지 않는다 — 연습을 지우는 트랜잭션에 참여한다.
 */
interface PostgresMemoryPracticeGroupPart extends Repository<ActorMemoryEntity, UUID>, PracticeGroupErasurePart {

    @Override
    default Set<PracticeGroupErasureStep> steps() {
        return EnumSet.of(PracticeGroupErasureStep.ACTOR_MEMORIES);
    }

    @Override
    default void erase(PracticeGroupErasureStep step, ErasedPracticeGroup group) {
        deleteFor(group.userId(), group.practiceIds(), group.rootId());
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from ActorMemoryEntity m
            where m.userId = :userId
              and (m.sourcePracticeId in (:practiceIds) or m.sceneRootId = :rootId)
            """)
    void deleteFor(UUID userId, List<UUID> practiceIds, UUID rootId);
}
