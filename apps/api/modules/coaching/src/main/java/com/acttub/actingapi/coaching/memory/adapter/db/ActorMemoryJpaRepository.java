package com.acttub.actingapi.coaching.memory.adapter.db;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.memory.schema.ActorMemoryEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 기억 표({@code actor_memories})만 읽고 쓰는 문장. 다른 기능의 표를 함께 보는 문장은 {@link PostgresActorMemoryStore} 의 native 에 남았다. */
interface ActorMemoryJpaRepository extends Repository<ActorMemoryEntity, UUID> {

    /** 이 사람의 기억 행을 최근 고친 것부터. */
    @Query("""
            select n.field as field, n.value as value, n.writtenBy as writtenBy, n.sceneRootId as sceneRootId
            from ActorMemoryEntity n
            where n.userId = :userId
            order by n.updatedAt desc
            """)
    List<ScopedRow> scopedRows(UUID userId);

    @Query("select count(n) from ActorMemoryEntity n where n.userId = :userId")
    long count(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorMemoryEntity n where n.userId = :userId")
    int deleteAll(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ActorMemoryEntity n where n.userId = :userId and n.field = :field")
    int deleteField(UUID userId, String field);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ActorMemoryEntity n set n.userId = :to where n.userId = :from")
    int reassign(UUID from, UUID to);

    interface ScopedRow {
        String getField();

        String getValue();

        String getWrittenBy();

        UUID getSceneRootId();
    }
}
