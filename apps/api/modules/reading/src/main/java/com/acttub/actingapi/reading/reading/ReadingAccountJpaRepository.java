package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 이관과 탈퇴 때만 필요한 문장. 함께 옮기거나 파기할 리딩 자료를 계정 단위로 다룬다. */
interface ReadingAccountJpaRepository extends Repository<ReadingSessionEntity, UUID> {

    /** 회원이 같은 요청 id 의 대본을 갖고 있으면 게스트 쪽 값을 비운다(이관). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptEntity guest
            set guest.requestId = null
            where guest.userId = :from
              and guest.requestId is not null
              and exists (select 1 from ScriptEntity member
                          where member.userId = :to and member.requestId = guest.requestId)
            """)
    int clearScriptConflicts(UUID from, UUID to);

    /** 회원이 같은 요청 id 의 회차를 갖고 있으면 게스트 쪽 값을 비운다(이관). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingSessionEntity guest
            set guest.requestId = null
            where guest.userId = :from
              and guest.requestId is not null
              and exists (select 1 from ReadingSessionEntity member
                          where member.userId = :to and member.requestId = guest.requestId)
            """)
    int clearSessionConflicts(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ScriptEntity s set s.userId = :to where s.userId = :from")
    int moveScripts(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ReadingSessionEntity rs set rs.userId = :to where rs.userId = :from")
    int moveSessions(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ReadingRecordingEntity r set r.userId = :to where r.userId = :from")
    int moveRecordings(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update LineMemorizationEntity m set m.userId = :to where m.userId = :from")
    int moveMemorization(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ReadingSessionRatingEntity r set r.userId = :to where r.userId = :from")
    int moveRatings(UUID from, UUID to);

    /** 이관 — 게스트의 원본 파일을 회원에게 옮긴다. 객체는 게스트의 키 그대로 두고 행이 그 키를 든다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ScriptUploadEntity u set u.userId = :to where u.userId = :from")
    int moveUploads(UUID from, UUID to);

    /** 이관 — 게스트의 나누기 요청을 회원에게 옮긴다. 회원이 같은 요청 id 를 갖고 있으면 게스트 쪽은 자기 id 를 요청 id 로 삼는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptImportEntity guest
            set guest.userId = :to,
                guest.requestId = case when exists (select 1 from ScriptImportEntity member
                                                    where member.userId = :to and member.requestId = guest.requestId)
                                       then guest.id else guest.requestId end
            where guest.userId = :from
            """)
    int moveImports(UUID from, UUID to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s.id from ScriptEntity s where s.userId = :userId")
    List<UUID> lockScripts(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s.id from ReadingSessionEntity s where s.userId = :userId")
    List<UUID> lockSessions(UUID userId);

    @NativeQuery("""
            WITH removed AS (DELETE FROM reading_recordings WHERE user_id=:userId RETURNING object_key)
            SELECT object_key FROM removed
            """)
    List<String> deleteRecordings(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ReadingRecordingEntity r
            set r.readingSessionId = null, r.lineId = null, r.updatedAt = :now
            where r.userId = :userId and (r.readingSessionId is not null or r.lineId is not null)
            """)
    int retainRecordings(UUID userId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from LineMemorizationEntity m where m.userId = :userId")
    int deleteMemorization(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from ReadingSessionRatingEntity r
            where r.userId = :userId or r.sessionId in (select s.id from ReadingSessionEntity s where s.userId = :userId)
            """)
    int deleteRatings(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingSessionEntity s where s.userId = :userId")
    int deleteSessions(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptLineEntity l where l.scriptId in (select s.id from ScriptEntity s where s.userId = :userId)")
    int deleteLines(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptCharacterEntity c where c.scriptId in (select s.id from ScriptEntity s where s.userId = :userId)")
    int deleteCharacters(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptEntity s where s.userId = :userId")
    int deleteScripts(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptImportEntity i where i.userId = :userId")
    int deleteImports(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ScriptCocreationEntity c where c.userId = :userId")
    int deleteCocreations(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ReadingVoiceUsageEntity u where u.userId = :userId")
    int deleteVoiceUsage(UUID userId);
}
