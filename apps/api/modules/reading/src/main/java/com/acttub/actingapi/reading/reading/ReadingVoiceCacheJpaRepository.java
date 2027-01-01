package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 고품질 목소리의 합성 결과를 찾고 사용량과 함께 적는다. */
interface ReadingVoiceCacheJpaRepository extends Repository<ReadingVoiceCacheEntity, String> {

    @Query("select c.hash from ReadingVoiceCacheEntity c where c.hash = :hash")
    Optional<String> find(String hash);

    @Query("select count(*) from ReadingVoiceCacheEntity c where c.hash in :hashes")
    long countIn(Collection<String> hashes);

    /**
     * 트랜잭션이 끝날 때까지 그 키의 권고 잠금을 쥔다. 같은 키를 쥔 다른 트랜잭션이 있으면 기다린다. 표를 읽지 않는 문장이라
     * 저장 기록 저장소에 둔다 — 이 잠금이 지키는 것이 저장 확인과 차감 사이다.
     */
    @Query("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
    Object lockUntilCommit(String key);

    /** 같은 해시를 먼저 넣은 한 요청만 사용자 줄 수에 센다. */
    @NativeQuery("""
            WITH cached AS (
                INSERT INTO reading_voice_cache(hash,model,voice,stage,byte_size,created_at)
                VALUES (:hash,:model,:voice,:stage,:byteSize,:now)
                ON CONFLICT (hash) DO NOTHING RETURNING hash),
            used AS (
                INSERT INTO reading_voice_usage(user_id,day,lines)
                SELECT :userId,:day,1 FROM cached
                ON CONFLICT (user_id,day) DO UPDATE SET lines=reading_voice_usage.lines+1
                RETURNING lines)
            SELECT COUNT(*) FROM used
            """)
    long recordSuccess(String hash, String model, String voice, String stage, int byteSize, Instant now, UUID userId, LocalDate day);
}
