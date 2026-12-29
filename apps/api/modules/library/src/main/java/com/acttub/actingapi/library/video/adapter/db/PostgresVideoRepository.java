package com.acttub.actingapi.library.video.adapter.db;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.library.video.app.VideoObjectCleanup;
import com.acttub.actingapi.library.video.app.VideoRepository;
import com.acttub.actingapi.library.video.app.VideoRepository.PosterJob;
import com.acttub.actingapi.library.video.app.VideoViews.VideoPage;
import com.acttub.actingapi.library.video.app.VideoViews.VideoView;
import com.acttub.actingapi.library.video.domain.VideoRules;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관함의 저장소. 예약은 옛 {@code upload_intents} 에 그대로 쓰고(새 쓰기가 이어지는 유일한 옛 테이블),
 * 확정이 {@code videos} 행을 만든다.
 *
 * <p><b>총량 검사와 확정은 {@code users} 행을 잠근 채 한 트랜잭션에서 한다</b>(practice.record) — 한도 직전에
 * 겹쳐 온 확정 둘 가운데 하나만 통과한다. 삭제·파기는 <b>영상 행</b>을 잠근다: 회차 시작(PA2)이 같은 행을 잡고
 * 참조를 만들므로 겹쳐도 하나만 성공한다.
 *
 * <p>객체 키를 잃는 자리(확정 실패·시한 만료·삭제·파기)는 <b>같은 트랜잭션에서</b> 장부에 남긴다 — 따로
 * 커밋되면 "키는 사라졌는데 장부에는 없는" 객체가 생긴다(CONTRACT §6-8).
 *
 * <p>{@code videos}·{@code video_transcripts} 만 쓰는 문장은 Spring Data·JPQL·HQL 이다. 은퇴한 예약 장부({@code upload_intents},
 * 매핑을 내렸다)와 다른 기능의 표({@code users} 잠금, 목록·상세의 {@code practices}·{@code challenge_entries}
 * 세기, 포스터 고르기)를 쓰는 문장은 native SQL 로 둔다(apps/api/CONTRACT.md §5-9).
 */
@Repository
class PostgresVideoRepository implements VideoRepository {
    private final EntityManager entityManager;
    private final VideoJpaRepository videos;
    /** 아직 확정되지도 닫히지도 않은 예약의 상태 값. */
    private static final String PENDING = "pending";

    private final VideoTranscriptJpaRepository transcripts;
    private final TransactionTemplate transaction;
    private final VideoObjectCleanup cleanup;

    private final AccountRowLock accountRows;

    PostgresVideoRepository(
            EntityManager entityManager,
            VideoJpaRepository videos,
            VideoTranscriptJpaRepository transcripts,
            PlatformTransactionManager transactionManager,
            VideoObjectCleanup cleanup,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.entityManager = entityManager;
        this.videos = videos;
        this.transcripts = transcripts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.cleanup = cleanup;
    }

    @Override
    public Reserved reserve(UUID userId, NewIntent intent, long quotaBytes, Instant now) {
        return transaction.execute(tx -> {
            List<Tuple> existing = NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT id,object_key,expires_at,request_fingerprint,status
                    FROM upload_intents
                    WHERE user_id=:userId
                      AND request_id=:requestId
                    """, Tuple.class)
                    .setParameter("userId", userId)
                    .setParameter("requestId", intent.requestId()));
            if (!existing.isEmpty()) {
                Tuple row = existing.getFirst();
                if (!intent.fingerprint().equals(trimmed(row.get("request_fingerprint", String.class)))) {
                    return new Reserved(ReserveOutcome.MISMATCH, null, null, null, null);
                }
                Instant expiresAt = row.get("expires_at", Instant.class);
                if (PENDING.equals(row.get("status", String.class)) && now.isBefore(expiresAt)) {
                    return new Reserved(ReserveOutcome.REPLAYED, row.get("id", UUID.class),
                            row.get("object_key", String.class), expiresAt, expiresAt);
                }
                // 끝난 예약의 자리는 이미 지웠거나 지울 참이고, 예전에 확정한 영상은 그 자리를 그대로 쓴다. 새 자리를 준다.
                String spare = VideoRules.slotKey(userId, UUID.randomUUID(), intent.contentType());
                Instant spareExpiresAt = now.plus(VideoRules.INTENT_TTL);
                cleanup.scheduleObjectDelete(userId, List.of(spare), now, spareExpiresAt);
                return new Reserved(ReserveOutcome.REPLAYED, row.get("id", UUID.class), spare, expiresAt, spareExpiresAt);
            }
            if (storedBytes(userId) + intent.byteSize() > quotaBytes) {
                return new Reserved(ReserveOutcome.QUOTA, null, null, null, null);
            }
            UUID id = UUID.randomUUID();
            entityManager.createNativeQuery("""
                    INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,
                                               duration_ms,created_at,expires_at,request_id,request_fingerprint)
                    VALUES (:id,:userId,'pending','s3',:objectKey,:contentType,:byteSize,:durationMs,:now,:expiresAt,
                            :requestId,:fingerprint)
                    """)
                    .setParameter("id", id)
                    .setParameter("userId", userId)
                    .setParameter("objectKey", intent.objectKey())
                    .setParameter("contentType", intent.contentType())
                    .setParameter("byteSize", intent.byteSize())
                    .setParameter("durationMs", intent.durationMs())
                    .setParameter("now", now.atOffset(ZoneOffset.UTC))
                    .setParameter("expiresAt", intent.expiresAt().atOffset(ZoneOffset.UTC))
                    .setParameter("requestId", intent.requestId())
                    .setParameter("fingerprint", intent.fingerprint())
                    .executeUpdate();
            return new Reserved(ReserveOutcome.CREATED, id, intent.objectKey(), intent.expiresAt(), intent.expiresAt());
        });
    }

    @Override
    public IntentView findIntent(UUID userId, UUID intentId) {
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT object_key,mime_type,size_bytes,expires_at,status,video_id
                FROM upload_intents
                WHERE id=:intentId
                  AND user_id=:userId
                """, Tuple.class)
                .setParameter("intentId", intentId)
                .setParameter("userId", userId));
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        return new IntentView(
                row.get("object_key", String.class),
                row.get("mime_type", String.class),
                row.get("size_bytes", Long.class),
                row.get("expires_at", Instant.class),
                PENDING.equals(row.get("status", String.class)),
                row.get("video_id", UUID.class));
    }

    @Override
    public UUID scheduleCopyCleanup(UUID userId, String objectKey, Instant now) {
        return transaction.execute(tx -> cleanup.scheduleObjectDelete(
                userId, List.of(objectKey), now, now.plus(VideoRules.INTENT_TTL)));
    }

    @Override
    public Completed complete(UUID userId, UUID intentId, Copy copy, long quotaBytes, Instant now) {
        return transaction.execute(tx -> {
            // 사용자 행을 잡는다 — 겹쳐 온 확정 둘이 여기서 줄을 서므로 총량이 정확하다. 복사하는 사이에 탈퇴했으면 만들지 않는다.
            if (!accountRows.lockActive(userId)) {
                return new Completed(CompleteOutcome.NOT_FOUND, null, discard(userId, copy, now));
            }
            List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT status,object_key,mime_type,duration_ms,expires_at,video_id
                    FROM upload_intents
                    WHERE id=:intentId
                      AND user_id=:userId
                    FOR UPDATE
                    """, Tuple.class)
                    .setParameter("intentId", intentId)
                    .setParameter("userId", userId));
            if (rows.isEmpty()) {
                return new Completed(CompleteOutcome.NOT_FOUND, null, discard(userId, copy, now));
            }
            Tuple intent = rows.getFirst();
            UUID already = intent.get("video_id", UUID.class);
            if (already != null) {
                return new Completed(CompleteOutcome.REPLAYED, find(userId, already), discard(userId, copy, now));
            }
            if (!PENDING.equals(intent.get("status", String.class))) {
                // 끝 상태다(practice.record). 자리의 객체는 닫을 때 이미 삭제 장부에 올랐으므로 다시 올리지 않는다.
                return new Completed(CompleteOutcome.EXPIRED, null, discard(userId, copy, now));
            }
            if (storedBytes(userId) + copy.stored().byteSize() > quotaBytes) {
                // 확정하지 않은 객체는 남지 않는다 — 기기가 올린 것과 복사본을 장부가 지운다.
                expire(userId, intentId, intent, now);
                return new Completed(CompleteOutcome.QUOTA, null, discard(userId, copy, now));
            }
            if (!cleanup.cancelObjectDelete(copy.cleanupOperationId())) {
                // 복사가 자리의 수명보다 오래 걸려 장부가 복사본을 이미 지우기 시작했다. 자리도 시한이 지났다.
                return new Completed(CompleteOutcome.EXPIRED, null, expire(userId, intentId, intent, now));
            }
            Integer durationMs = intent.get("duration_ms", Integer.class);
            videos.insert(copy.videoId(), userId, copy.objectKey(), intent.get("mime_type", String.class),
                    copy.stored().byteSize(), durationMs == null ? 0 : durationMs, now);
            cleanup.scheduleObjectDelete(userId, List.of(intent.get("object_key", String.class)), now,
                    intent.get("expires_at", Instant.class));
            entityManager.createNativeQuery("""
                    UPDATE upload_intents
                    SET status='finalized',etag=:etag,finalized_at=:now,video_id=:videoId
                    WHERE id=:intentId
                    """)
                    .setParameter("etag", copy.stored().etag())
                    .setParameter("now", now.atOffset(ZoneOffset.UTC))
                    .setParameter("videoId", copy.videoId())
                    .setParameter("intentId", intentId)
                    .executeUpdate();
            return new Completed(CompleteOutcome.CREATED, find(userId, copy.videoId()), List.of());
        });
    }

    @Override
    public List<UUID> expireIntent(UUID userId, UUID intentId, Instant now) {
        return transaction.execute(tx -> {
            List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT object_key,expires_at,status
                    FROM upload_intents
                    WHERE id=:intentId
                      AND user_id=:userId
                    FOR UPDATE
                    """, Tuple.class)
                    .setParameter("intentId", intentId)
                    .setParameter("userId", userId));
            if (rows.isEmpty()) {
                return List.of();
            }
            Tuple row = rows.getFirst();
            if (!PENDING.equals(row.get("status", String.class))) {
                return List.of();
            }
            return expire(userId, intentId, row, now);
        });
    }

    @Override
    public List<UUID> sweepExpiredIntents(Instant now) {
        return transaction.execute(tx -> {
            List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT id,user_id,object_key,expires_at
                    FROM upload_intents
                    WHERE status='pending'
                      AND expires_at<=:now
                    ORDER BY expires_at
                    LIMIT 200
                    FOR UPDATE SKIP LOCKED
                    """, Tuple.class)
                    .setParameter("now", now.atOffset(ZoneOffset.UTC)));
            List<UUID> scheduled = new ArrayList<>();
            for (Tuple row : rows) {
                scheduled.addAll(expire(
                        row.get("user_id", UUID.class), row.get("id", UUID.class), row, now));
            }
            return List.copyOf(scheduled);
        });
    }

    @Override
    public VideoPage list(UUID userId, String filter, String cursor, int limit, Instant now) {
        StringBuilder sql = new StringBuilder("""
                SELECT v.id,v.object_key,v.content_type,v.byte_size,v.duration_ms,v.favorite,v.purged_at,v.created_at,
                       v.poster_key,
                       (SELECT count(*) FROM practices p WHERE p.video_id=v.id) AS practice_count,
                       (SELECT count(*) FROM challenge_entries ce WHERE ce.video_id=v.id) AS entry_count
                FROM videos v
                WHERE v.user_id=:userId
                """);
        if ("favorite".equals(filter)) {
            sql.append("  AND v.favorite=true\n");
        }
        if ("recent7".equals(filter)) {
            sql.append("  AND v.created_at>=:since\n");
        }
        Cursor after = Cursor.decode(cursor);
        if (after != null) {
            sql.append("  AND (v.created_at,v.id) < (:cursorAt,:cursorId)\n");
        }
        sql.append("ORDER BY v.created_at DESC,v.id DESC\nLIMIT :limit\n");
        var query = entityManager.createNativeQuery(sql.toString(), Tuple.class)
                .setParameter("userId", userId)
                .setParameter("limit", limit + 1);
        if ("recent7".equals(filter)) {
            query.setParameter("since", now.minus(VideoRules.RECENT_WINDOW).atOffset(ZoneOffset.UTC));
        }
        if (after != null) {
            query.setParameter("cursorAt", after.createdAt().atOffset(ZoneOffset.UTC));
            query.setParameter("cursorId", after.id());
        }
        List<VideoView> rows = new ArrayList<>(NativeTuples.list(query).stream().map(PostgresVideoRepository::view).toList());
        String nextCursor = null;
        if (rows.size() > limit) {
            VideoView last = rows.get(limit - 1);
            rows = rows.subList(0, limit);
            nextCursor = new Cursor(last.createdAt(), last.id()).encode();
        }
        return new VideoPage(List.copyOf(rows), nextCursor);
    }

    @Override
    public VideoView find(UUID userId, UUID videoId) {
        List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT v.id,v.object_key,v.content_type,v.byte_size,v.duration_ms,v.favorite,v.purged_at,v.created_at,
                       v.poster_key,
                       (SELECT count(*) FROM practices p WHERE p.video_id=v.id) AS practice_count,
                       (SELECT count(*) FROM challenge_entries ce WHERE ce.video_id=v.id) AS entry_count
                FROM videos v
                WHERE v.id=:videoId
                  AND v.user_id=:userId
                """, Tuple.class)
                .setParameter("videoId", videoId)
                .setParameter("userId", userId));
        return rows.isEmpty() ? null : view(rows.getFirst());
    }

    @Override
    public VideoView setFavorite(UUID userId, UUID videoId, boolean favorite, Instant now) {
        return transaction.execute(tx -> {
            int changed = videos.setFavorite(userId, videoId, favorite, now);
            return changed == 0 ? null : find(userId, videoId);
        });
    }

    @Override
    public Removed delete(UUID userId, UUID videoId, Instant now) {
        return transaction.execute(tx -> {
            // 회차 시작과 같은 순서다: 사용자 행 → 영상 행(apps/api/CONTRACT.md §5-2).
            accountRows.lockRow(userId);
            VideoJpaRepository.LockedVideo locked = lock(userId, videoId);
            if (locked == null) {
                return new Removed(RemoveOutcome.NOT_FOUND, null, List.of());
            }
            if (referenced(videoId)) {
                return new Removed(RemoveOutcome.IN_USE, null, List.of());
            }
            boolean purged = locked.purgedAt() != null;
            transcripts.deleteByVideo(videoId);
            entityManager.createNativeQuery("UPDATE upload_intents SET video_id=NULL WHERE video_id=:videoId")
                    .setParameter("videoId", videoId)
                    .executeUpdate();
            videos.delete(videoId);
            // 이미 파기된 영상에는 지울 객체가 없다(포스터도 파기 때 함께 갔다).
            List<UUID> scheduled = purged
                    ? List.of()
                    : List.of(cleanup.scheduleObjectDelete(userId, objectKeys(locked), now, now));
            return new Removed(RemoveOutcome.DELETED, null, scheduled);
        });
    }

    @Override
    public Removed purgeFile(UUID userId, UUID videoId, Instant now) {
        return transaction.execute(tx -> {
            accountRows.lockRow(userId);
            VideoJpaRepository.LockedVideo locked = lock(userId, videoId);
            if (locked == null) {
                return new Removed(RemoveOutcome.NOT_FOUND, null, List.of());
            }
            if (locked.purgedAt() != null) {
                return new Removed(RemoveOutcome.PURGED, find(userId, videoId), List.of());
            }
            // 영상 행을 잡은 뒤에 본다 — 공개 전환·참여작 올리기도 이 행을 FOR UPDATE 로 잡고 파기 여부를 보므로, 먼저 잡은 쪽만
            // 성공한다(이쪽이 먼저면 공개는 422 video_not_ready, 공개가 먼저면 여기서 그 참여작이 보인다).
            if (inPublicEntry(videoId)) {
                return new Removed(RemoveOutcome.IN_PUBLIC_ENTRY, null, List.of());
            }
            transcripts.deleteByVideo(videoId);
            videos.markPurged(videoId, now);
            // 이 영상으로 낸 챌린지 참여작의 얼굴 모자이크본도 영상에서 나온 것이라 함께 지운다. 참여작 행은 잠그지 않는다
            // (참여작 수정은 참여작 → 영상 순서로 잡는다). 파일이 파기된 참여작은 재생 주소가 없으므로 남은 키는 쓰이지 않고,
            // 이 뒤에 붙으려는 모자이크본은 영상 행을 잡아 파기를 보고 스스로 지운다. 공유 프레임 영상·미리보기(SOMA-1156)도
            // 같다 — 목록은 비우지 않는다(파기된 참여작에는 프레임을 내주지 않는다).
            List<String> keys = new java.util.ArrayList<>(objectKeys(locked));
            keys.addAll(NativeTuples.list(entityManager.createNativeQuery("""
                    SELECT mosaic_key FROM challenge_entries WHERE video_id=:videoId AND mosaic_key IS NOT NULL
                    UNION
                    SELECT unnest(share_frame_keys) FROM challenge_entries WHERE video_id=:videoId
                    """, Tuple.class)
                    .setParameter("videoId", videoId)).stream()
                    .map(row -> row.get("mosaic_key", String.class))
                    .toList());
            UUID scheduled = cleanup.scheduleObjectDelete(userId, keys, now, now);
            return new Removed(RemoveOutcome.PURGED, find(userId, videoId), List.of(scheduled));
        });
    }

    @Override
    public PosterJob claimPoster(int maxAttempts) {
        return transaction.execute(tx -> {
            // 집으면서 시도 횟수를 올린다 — 도중에 죽은 시도도 세고, 다른 프로세스는 잠긴 행을 건너뛴다.
            List<Tuple> rows = NativeTuples.list(entityManager.createNativeQuery("""
                    WITH next AS (
                        SELECT v.id
                        FROM videos v
                        JOIN users u ON u.id=v.user_id
                        WHERE v.poster_key IS NULL
                          AND v.purged_at IS NULL
                          AND v.poster_attempts<:maxAttempts
                          AND u.status='active'
                        ORDER BY v.created_at DESC,v.id DESC
                        LIMIT 1
                        FOR UPDATE OF v SKIP LOCKED
                    ), claimed AS (
                        UPDATE videos
                        SET poster_attempts=poster_attempts+1
                        FROM next
                        WHERE videos.id=next.id
                        RETURNING videos.id,videos.user_id,videos.object_key,videos.duration_ms
                    )
                    SELECT id,user_id,object_key,duration_ms FROM claimed
                    """, Tuple.class)
                    .setParameter("maxAttempts", maxAttempts));
            if (rows.isEmpty()) {
                return null;
            }
            Tuple row = rows.getFirst();
            return new PosterJob(
                    row.get("id", UUID.class),
                    row.get("user_id", UUID.class),
                    row.get("object_key", String.class),
                    row.get("duration_ms", Integer.class));
        });
    }

    @Override
    public List<UUID> attachPoster(PosterJob job, String posterKey, Instant now) {
        return transaction.execute(tx -> {
            // 탈퇴·3년 파기와 같은 순서로 사람 행을 먼저 잡는다 — 탈퇴가 영상 키를 모으기 전에 붙였거나, 탈퇴가 끝난
            // 뒤라 붙이지 않거나 둘 중 하나다.
            boolean ownerActive = accountRows.lockActive(job.userId());
            VideoJpaRepository.LockedVideo video = lock(job.userId(), job.videoId());
            boolean attachable = ownerActive
                    && video != null
                    && video.purgedAt() == null;
            if (!attachable) {
                // 지워졌거나 파기됐거나 주인이 바뀌었거나 탈퇴했다 — 늦게 만든 포스터를 남기지 않는다. 주인이 바뀐
                // 영상은 포스터가 비어 있으니 다음 주기에 다시 만든다.
                return List.of(cleanup.scheduleObjectDelete(job.userId(), List.of(posterKey), now, now));
            }
            videos.attachPoster(job.videoId(), posterKey);
            return List.of();
        });
    }

    /** 영상 행을 잡는다 — 회차 시작(PA2)·삭제·파기·포스터 붙이기가 같은 행에서 줄을 선다. 없거나 남의 것이면 {@code null}. */
    private VideoJpaRepository.LockedVideo lock(UUID userId, UUID videoId) {
        List<VideoJpaRepository.LockedVideo> rows = videos.lockOwned(videoId, userId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /**
     * 영상이 가진 객체 — 영상과, 있으면 포스터다. 포스터 키는 파기 뒤에도 행에 남지만({@code object_key} 와 같다)
     * 객체는 여기서 함께 장부로 간다.
     */
    private static List<String> objectKeys(VideoJpaRepository.LockedVideo locked) {
        String poster = locked.posterKey();
        String video = locked.objectKey();
        return poster == null ? List.of(video) : List.of(video, poster);
    }

    /** 회차나 참여작이 이 영상을 쓰는가. 지운 참여작은 영상 참조를 풀어 두므로 세지 않는다. */
    private boolean referenced(UUID videoId) {
        return !NativeTuples.list(entityManager.createNativeQuery("""
                SELECT 1 AS used WHERE EXISTS(SELECT 1 FROM practices WHERE video_id=:videoId)
                   OR EXISTS(SELECT 1 FROM challenge_entries WHERE video_id=:videoId)
                """, Tuple.class)
                .setParameter("videoId", videoId)).isEmpty();
    }

    private boolean inPublicEntry(UUID videoId) {
        return !NativeTuples.list(entityManager.createNativeQuery("""
                SELECT 1 AS used WHERE EXISTS(SELECT 1 FROM challenge_entries WHERE video_id=:videoId AND visibility='public')
                """, Tuple.class)
                .setParameter("videoId", videoId)).isEmpty();
    }

    /** 파기되지 않은 영상의 바이트 합 — 총량은 이것으로 센다(practice.record). */
    private long storedBytes(UUID userId) {
        return videos.storedBytes(userId);
    }

    /** 확정하지 않은 복사본을 지금 지운다. 먼저 올려 둔 삭제는 거둔다. */
    private List<UUID> discard(UUID userId, Copy copy, Instant now) {
        cleanup.cancelObjectDelete(copy.cleanupOperationId());
        return List.of(cleanup.scheduleObjectDelete(userId, List.of(copy.objectKey()), now, now));
    }

    /** 예약을 시한 지남으로 닫고 미확정 객체의 삭제를 <b>같은 트랜잭션에서</b> 장부에 올린다. 주소가 살아 있으면 그 시한 뒤에 지운다. */
    private List<UUID> expire(UUID userId, UUID intentId, Tuple intent, Instant now) {
        entityManager.createNativeQuery("UPDATE upload_intents SET status='expired' WHERE id=:intentId")
                .setParameter("intentId", intentId)
                .executeUpdate();
        return List.of(cleanup.scheduleObjectDelete(
                userId, List.of(intent.get("object_key", String.class)), now, intent.get("expires_at", Instant.class)));
    }

    private static VideoView view(Tuple row) {
        return new VideoView(
                row.get("id", UUID.class),
                row.get("object_key", String.class),
                row.get("content_type", String.class),
                row.get("byte_size", Long.class),
                row.get("duration_ms", Integer.class),
                row.get("favorite", Boolean.class),
                row.get("purged_at", Instant.class),
                row.get("created_at", Instant.class),
                ((Number) row.get("practice_count")).intValue(),
                ((Number) row.get("entry_count")).intValue(),
                null,
                null,
                row.get("poster_key", String.class),
                null);
    }

    private static String trimmed(String fingerprint) {
        return fingerprint == null ? null : fingerprint.strip();
    }

    /** 보관함 쪽 넘기기의 자리 — 저장 시각과 id 다(같은 시각의 영상 둘이 섞이지 않는다). */
    private record Cursor(Instant createdAt, UUID id) {
        String encode() {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((createdAt + "|" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        static Cursor decode(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            try {
                String decoded = new String(
                        Base64.getUrlDecoder().decode(raw), java.nio.charset.StandardCharsets.UTF_8);
                int separator = decoded.lastIndexOf('|');
                return new Cursor(
                        Instant.parse(decoded.substring(0, separator)),
                        UUID.fromString(decoded.substring(separator + 1)));
            } catch (RuntimeException unreadable) {
                // 못 읽는 커서는 처음부터다 — 기기의 낡은 값이 목록을 막지 않는다.
                return null;
            }
        }
    }
}
