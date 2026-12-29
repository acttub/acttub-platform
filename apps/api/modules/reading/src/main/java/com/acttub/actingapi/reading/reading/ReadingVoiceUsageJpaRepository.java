package com.acttub.actingapi.reading.reading;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code reading_voice_usage} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 저장본과 함께 줄 수를 올리는 쓰기는 저장 기록과 묶인 CTE 라
 * 저장소의 native SQL 에 있다.
 */
interface ReadingVoiceUsageJpaRepository extends Repository<ReadingVoiceUsageEntity, ReadingVoiceUsageEntity.Key> {

    /** 저장본 없이 줄 수만 하나 올린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingVoiceUsageEntity (userId, day, lines) values (:userId, :day, 1)
            on conflict (userId, day) do update set lines = lines + 1
            """)
    int addLine(UUID userId, LocalDate day);

    /** 그 녹음의 주인이 그날 받아쓰기 모델을 부른 횟수를 하나 올린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ReadingVoiceUsageEntity (userId, day, lines, retranscriptions)
            values ((select r.userId from ReadingRecordingEntity r where r.id = :recordingId), :day, 0, 1)
            on conflict (userId, day) do update set retranscriptions = retranscriptions + 1
            """)
    int addRetranscription(UUID recordingId, LocalDate day);

    /** 그날 모든 사람의 녹음으로 받아쓰기 모델을 부른 횟수. */
    @Query("select coalesce(sum(u.retranscriptions), 0) from ReadingVoiceUsageEntity u where u.day = :day")
    long retranscriptionsOn(LocalDate day);

    @Query("select coalesce(sum(u.lines), 0) from ReadingVoiceUsageEntity u where u.userId = :userId and u.day = :day")
    long linesOn(UUID userId, LocalDate day);

    /** 그 사람이 {@code day} 보다 앞선 날에 목소리를 만든 적이 있는가. */
    @Query("select exists (select 1 from ReadingVoiceUsageEntity u where u.userId = :userId and u.day < :day and u.lines > 0)")
    boolean spokenBefore(UUID userId, LocalDate day);

    /** {@code start} 부터 {@code end} 전까지 모든 사람의 줄 수. */
    @Query("select coalesce(sum(u.lines), 0) from ReadingVoiceUsageEntity u where u.day >= :start and u.day < :end")
    long linesBetween(LocalDate start, LocalDate end);

    @Query("""
            select coalesce(sum(u.lines), 0) from ReadingVoiceUsageEntity u
            where u.userId = :userId and u.day >= :start and u.day < :end
            """)
    long linesBetween(UUID userId, LocalDate start, LocalDate end);
}
