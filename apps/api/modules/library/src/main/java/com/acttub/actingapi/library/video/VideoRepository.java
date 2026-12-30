package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import tools.jackson.databind.JsonNode;

/**
 * 보관함의 문장. 예약 장부는 매핑이 없고, 다른 기능의 표와 한꺼번에 읽는 문장은 SQL로 둔다(CONTRACT §5-9).
 * 쓰기와 잠금의 트랜잭션은 VideoShelf 또는 창구를 부르는 쪽이 연다.
 */
interface VideoRepository extends Repository<VideoEntity, UUID>, SharedVideos {
    String VIDEO = """
            SELECT v.id, v.object_key, v.content_type, v.byte_size, v.duration_ms, v.favorite,
                   v.purged_at, v.created_at, v.poster_key,
                   (SELECT count(*) FROM practices p WHERE p.video_id=v.id) AS practice_count,
                   (SELECT count(*) FROM challenge_entries ce WHERE ce.video_id=v.id) AS entry_count,
                   (SELECT COALESCE(NULLIF(btrim(root.title),''), NULLIF(NULLIF(btrim(root.situation),''),'.'))
                    FROM practices p JOIN practices root ON root.id=p.root_id
                    WHERE p.video_id=v.id ORDER BY p.created_at DESC, p.id DESC LIMIT 1) AS practice_title
            FROM videos v
            """;

    @NativeQuery(VIDEO + "WHERE v.user_id=:userId AND v.id=:id")
    VideoView find(UUID userId, UUID id);

    @NativeQuery(VIDEO + """
            WHERE v.user_id=:userId AND (NOT :favorites OR v.favorite)
              AND (CAST(:since AS timestamptz) IS NULL OR v.created_at>=:since)
              AND (CAST(:afterAt AS timestamptz) IS NULL OR (v.created_at,v.id)<(:afterAt,:afterId))
            ORDER BY v.created_at DESC, v.id DESC LIMIT :limit
            """)
    List<VideoView> page(UUID userId, boolean favorites, Instant since, Instant afterAt, UUID afterId, int limit);

    @Query("select coalesce(sum(v.byteSize), 0) from VideoEntity v where v.userId = :userId and v.purgedAt is null")
    long storedBytes(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into VideoEntity (id, userId, objectKey, contentType, byteSize, durationMs, createdAt, updatedAt)
            values (:id, :userId, :objectKey, :contentType, :byteSize, :durationMs, :now, :now)
            """)
    void insert(UUID id, UUID userId, String objectKey, String contentType, long byteSize, int durationMs, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.favorite = :favorite, v.updatedAt = :now where v.id = :id and v.userId = :userId")
    int setFavorite(UUID userId, UUID id, boolean favorite, Instant now);

    /** 회차 시작·삭제·공개 전환·파기·포스터 붙이기가 같은 행에서 줄을 선다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.library.video.GroupVideo(v.id, v.objectKey, v.posterKey, v.purgedAt is not null)
            from VideoEntity v where v.userId = :userId and v.id = :id
            """)
    GroupVideo lockOwned(UUID userId, UUID id);

    @NativeQuery("""
            SELECT EXISTS(SELECT 1 FROM practices WHERE video_id=:id)
                OR EXISTS(SELECT 1 FROM challenge_entries WHERE video_id=:id)
            """)
    boolean referenced(UUID id);

    @NativeQuery("SELECT EXISTS(SELECT 1 FROM challenge_entries WHERE video_id=:id AND visibility='public')")
    boolean inPublicEntry(UUID id);

    @NativeQuery("""
            SELECT mosaic_key FROM challenge_entries WHERE video_id=:id AND mosaic_key IS NOT NULL
            UNION SELECT unnest(share_frame_keys) FROM challenge_entries WHERE video_id=:id
            """)
    List<String> entryFiles(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from VideoEntity v where v.id = :id")
    void deleteVideo(UUID id);

    // 올리기 예약

    String INTENT = """
            SELECT id, user_id, object_key, mime_type, size_bytes, duration_ms, expires_at, status, video_id, request_fingerprint
            FROM upload_intents
            """;

    record Intent(UUID id, UUID userId, String objectKey, String contentType, long byteSize, Integer durationMs,
            Instant expiresAt, String status, UUID videoId, String fingerprint) {
        boolean pending() {
            return "pending".equals(status);
        }

        boolean open(Instant now) {
            return pending() && now.isBefore(expiresAt);
        }
    }

    @NativeQuery(INTENT + "WHERE user_id=:userId AND request_id=:requestId")
    Intent intentOf(UUID userId, UUID requestId);

    @NativeQuery(INTENT + "WHERE user_id=:userId AND id=:id")
    Intent findIntent(UUID userId, UUID id);

    @NativeQuery(INTENT + "WHERE user_id=:userId AND id=:id FOR UPDATE")
    Intent lockIntent(UUID userId, UUID id);

    @NativeQuery(INTENT + """
            WHERE status='pending' AND expires_at<=:now
            ORDER BY expires_at LIMIT 200 FOR UPDATE SKIP LOCKED
            """)
    List<Intent> lockOverdueIntents(Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,duration_ms,
                                       created_at,expires_at,request_id,request_fingerprint)
            VALUES (:id,:userId,'pending','s3',:objectKey,:contentType,:byteSize,:durationMs,:now,:expiresAt,
                    :requestId,:fingerprint)
            """, nativeQuery = true)
    void insertIntent(UUID id, UUID userId, String objectKey, String contentType, long byteSize, int durationMs,
            Instant now, Instant expiresAt, UUID requestId, String fingerprint);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE upload_intents SET status='finalized', etag=:etag, finalized_at=:now, video_id=:videoId WHERE id=:id
            """, nativeQuery = true)
    void finalizeIntent(UUID id, String etag, Instant now, UUID videoId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE upload_intents SET status='expired' WHERE id=:id", nativeQuery = true)
    void expireIntent(UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE upload_intents SET video_id=NULL WHERE video_id=:videoId", nativeQuery = true)
    void forgetVideo(UUID videoId);

    // 포스터와 저장된 영상의 촬영 정보 정리

    /** 집을 때 시도 횟수를 올려 도중에 죽어도 한 번으로 센다. */
    @NativeQuery("""
            WITH next AS (
                SELECT v.id FROM videos v JOIN users u ON u.id=v.user_id
                WHERE v.poster_key IS NULL AND v.purged_at IS NULL AND v.poster_attempts<:maxAttempts AND u.status='active'
                ORDER BY v.created_at DESC, v.id DESC LIMIT 1 FOR UPDATE OF v SKIP LOCKED
            ), claimed AS (
                UPDATE videos SET poster_attempts=poster_attempts+1 FROM next WHERE videos.id=next.id
                RETURNING videos.id, videos.user_id, videos.object_key, videos.duration_ms
            )
            SELECT id, user_id, object_key, duration_ms FROM claimed
            """)
    Tuple claimPoster(int maxAttempts);

    /** 포스터가 붙어도 영상의 updated_at은 바뀌지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.posterKey = :posterKey where v.id = :id")
    void attachPoster(UUID id, String posterKey);

    @Query("select v.objectKey from VideoEntity v where v.purgedAt is null order by v.id")
    List<String> videoKeys();

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE upload_intents SET etag=:etag
            WHERE status='finalized' AND video_id IN (SELECT id FROM videos WHERE object_key=:objectKey)
            """, nativeQuery = true)
    void expect(String objectKey, String etag);

    // 분석·기억·연습 삭제·참여작이 쓰는 창구

    @Override
    @NativeQuery("SELECT EXISTS(SELECT 1 FROM upload_intents WHERE id=:intentId AND user_id=:ownerId AND video_id IS NULL)")
    boolean pending(UUID ownerId, UUID intentId);

    @Override
    @Query("select t.segments from VideoTranscriptEntity t where t.videoId = :videoId and t.status = 'ready'")
    Optional<JsonNode> readySegments(UUID videoId);

    @Override
    default void keepTranscript(UUID videoId, JsonNode segments, Instant now) {
        insertTranscript(UUID.randomUUID(), videoId, segments, now);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into VideoTranscriptEntity (id, videoId, status, source, segments, createdAt, updatedAt, completedAt)
            values (:id, :videoId, 'ready', 'stt', :segments, :now, :now, :now)
            on conflict (videoId) do nothing
            """)
    void insertTranscript(UUID id, UUID videoId, JsonNode segments, Instant now);

    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update VideoEntity v set v.durationMs = :durationMs, v.updatedAt = :now
            where v.id = :videoId and v.durationMs = 0
            """)
    void recordDuration(UUID videoId, int durationMs, Instant now);

    @Override
    @NativeQuery("""
            SELECT id, object_key, poster_key, purged_at IS NOT NULL AS purged FROM videos
            WHERE user_id=:userId AND id IN (SELECT video_id FROM practices WHERE root_id=:rootId AND user_id=:userId)
            ORDER BY id FOR UPDATE
            """)
    List<GroupVideo> lockOf(UUID userId, UUID rootId);

    @Override
    default void purgeFile(UUID videoId, Instant now) {
        deleteTranscript(videoId);
        markPurged(videoId, now);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from VideoTranscriptEntity t where t.videoId = :videoId")
    void deleteTranscript(UUID videoId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.purgedAt = :now, v.updatedAt = :now where v.id = :id")
    void markPurged(UUID id, Instant now);

    @Override
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.userId = :keeper, v.favorite = false, v.updatedAt = :now where v.id = :videoId")
    void handOver(UUID videoId, UUID keeper, Instant now);

    // 탈퇴·보관 기한 만료·게스트 이관

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v.id from VideoEntity v where v.userId = :userId")
    List<UUID> lockAll(UUID userId);

    @NativeQuery("""
            SELECT object_key FROM upload_intents WHERE user_id=:userId
            UNION SELECT object_key FROM videos WHERE user_id=:userId AND purged_at IS NULL
            UNION SELECT poster_key FROM videos WHERE user_id=:userId AND purged_at IS NULL AND poster_key IS NOT NULL
            """)
    List<String> filesOf(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.purgedAt = :now, v.updatedAt = :now where v.userId = :userId and v.purgedAt is null")
    void purgeAll(UUID userId, Instant now);

    /** 게스트와 회원의 요청 id가 겹치면 게스트 쪽만 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE upload_intents AS guest SET request_id=NULL
            WHERE guest.user_id=:from AND guest.request_id IS NOT NULL
              AND EXISTS (SELECT 1 FROM upload_intents AS member
                          WHERE member.user_id=:to AND member.request_id=guest.request_id)
            """, nativeQuery = true)
    void clearDuplicateRequests(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE upload_intents SET user_id=:to WHERE user_id=:from", nativeQuery = true)
    void moveIntents(UUID from, UUID to);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update VideoEntity v set v.userId = :to where v.userId = :from")
    void moveVideos(UUID from, UUID to);
}
