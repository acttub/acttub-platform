package com.acttub.actingapi.content.ads;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 빈도 상한의 {@code ad_settings}(한 줄)·{@code ad_serves} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface AdFrequency extends Repository<AdSettingsEntity, Integer> {

    record Limits(int windowMinutes, int windowCap, int firstDayCap) {
        public static final int MAX_WINDOW_MINUTES = 1440;
        public static final int MAX_CAP = 100;
    }

    @Query("select s from AdSettingsEntity s where s.id = 1")
    Optional<AdSettingsEntity> settings();

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into AdSettingsEntity (id, windowMinutes, windowCap, firstDayCap, updatedAt)
            values (1, :minutes, :cap, :firstDay, :now)
            on conflict (id) do update
            set windowMinutes = excluded.windowMinutes, windowCap = excluded.windowCap,
                firstDayCap = excluded.firstDayCap, updatedAt = excluded.updatedAt
            """)
    int upsertSettings(int minutes, int cap, int firstDay, Instant now);

    @Query("select count(*) from AdServeEntity s where s.userId = :userId and s.servedAt > :since")
    long countSince(UUID userId, Instant since);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("insert into AdServeEntity (id, userId, servedAt) values (:id, :userId, :at)")
    int insertServe(UUID id, UUID userId, Instant at);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from AdServeEntity s where s.servedAt < :before")
    int purgeBefore(Instant before);

    default Limits limits() {
        return settings().map(row -> new Limits(row.windowMinutes, row.windowCap, row.firstDayCap))
                .orElseGet(() -> new Limits(10, 5, 3));
    }

    /** 쓰기 트랜잭션이 끝난 뒤 다시 읽는다. */
    default Limits update(Limits limits, Instant now) {
        upsertSettings(limits.windowMinutes(), limits.windowCap(), limits.firstDayCap(), now);
        return limits();
    }

    default int servedSince(UUID userId, Instant since) {
        return (int) countSince(userId, since);
    }

    default void recordServe(UUID userId, Instant at) {
        insertServe(UUID.randomUUID(), userId, at);
    }
}
