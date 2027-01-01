package com.acttub.actingapi.library.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.account.transfer.VideoOwnership;
import com.acttub.actingapi.coaching.practice.PracticeGroupErasure;
import com.acttub.actingapi.library.video.VideoShelf.CompleteOutcome;
import com.acttub.actingapi.library.video.VideoShelf.Completed;
import com.acttub.actingapi.library.video.VideoShelf.Copy;
import com.acttub.actingapi.library.video.VideoShelf.NewIntent;
import com.acttub.actingapi.library.video.VideoShelf.PosterJob;
import com.acttub.actingapi.library.video.VideoShelf.RemoveOutcome;
import com.acttub.actingapi.library.video.VideoShelf.Removed;
import com.acttub.actingapi.library.video.VideoShelf.ReserveOutcome;
import com.acttub.actingapi.support.PostgresContainerSupport;
import com.acttub.actingapi.support.SqlRecorder;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관함 저장소({@code VideoShelf}·{@code VideoAccountDuties})가 내는 결과·잠금·경합·문장 수를 실제
 * PostgreSQL 에서 고정한다. 자기 표({@code videos}·{@code video_transcripts})만 쓰는 문장을 네이티브 SQL 에서 JPA 로 옮길 때
 * 네이티브 구현에서 먼저 통과시킨 이 테스트가 그대로 통과했다(apps/api/CONTRACT.md §5-9). 문장 테스트만 달라졌다 — 영상 행 잠금이
 * {@code for update} 에서 {@code for update of ve1_0} 로 나간다(문장 수·세기는 같다). 은퇴한 예약 장부
 * ({@code upload_intents})와 다른 기능의 표를 쓰는 문장은 네이티브로 남겨 문장 테스트에서만 본다.
 *
 * <p>HTTP 를 거친 올리기·마무리·총량 경합·목록·삭제·파기·포스터·이관은 {@link VideoLibraryIT}, 시한 지난 예약 치우기는
 * {@link UploadIntentSweepIT} 가 본다. 여기서는 그 테스트가 밟지 않는 영상 행의 모든 칸과 시각의 정밀도, 총량의 경계(같으면
 * 통과, 파기한 영상과 남의 영상은 세지 않음), 장부에 올리는 객체 키, 받아쓰기는 그 영상의 것만 지움, 포스터를 붙여도
 * {@code updated_at} 은 그대로, 영상 행 잠금의 세기, 삭제와 회차 시작의 경합, 보관함 동작마다 나가는 문장을 본다. 장부는
 * 부른 값을 적어 두는 가짜로 바꿔 어떤 키가 올랐는지 본다(트랜잭션은 같다).
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    SqlRecorder.PROPERTY
})
@Import(VideoRepositoryIT.Fixture.class)
// 이 클래스만 쓰는 설정(장부 가짜)이라 끝나면 닫는다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class VideoRepositoryIT {

    /** 장부에 올린 요청을 적어 둔다. */
    static final class RecordingCleanup implements VideoObjectCleanup {
        record Scheduled(UUID userId, List<String> keys, Instant notBefore) {
        }

        final List<Scheduled> scheduled = new CopyOnWriteArrayList<>();
        final List<UUID> cancelled = new CopyOnWriteArrayList<>();
        boolean refusesCancel;

        @Override
        public UUID scheduleObjectDelete(UUID userId, List<String> objectKeys, Instant now, Instant notBefore) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("장부에 올리기는 표 변경과 함께 한다").isTrue();
            scheduled.add(new Scheduled(userId, List.copyOf(objectKeys), notBefore));
            return UUID.randomUUID();
        }

        @Override
        public boolean cancelObjectDelete(UUID operationId) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("삭제 예약도 같은 트랜잭션에서 거둔다").isTrue();
            cancelled.add(operationId);
            return !refusesCancel;
        }

        @Override
        public void attemptObjectDelete(List<UUID> operationIds) {
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {
        @Bean
        @Primary
        RecordingCleanup recordingCleanup() {
            return new RecordingCleanup();
        }
    }

    private static final long QUOTA = 10_000L;

    @Value("${spring.datasource.url}")
    private String databaseUrl;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    VideoShelf videos;

    @Autowired
    VideoRepository queries;

    @Autowired
    VideoService service;

    @Autowired
    VideoOwnership ownership;

    @Autowired
    RecordingCleanup cleanup;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final Instant now = Instant.parse("2026-11-25T03:00:00Z");

    @BeforeEach
    void setUp() {
        jdbc.execute("DROP TRIGGER IF EXISTS hold_video_insert ON videos");
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
        cleanup.scheduled.clear();
        cleanup.cancelled.clear();
        cleanup.refusesCancel = false;
        SqlRecorder.STATEMENTS.get().clear();
    }

    // ---- 확정과 총량 ----

    @Test
    @DisplayName("complete 는 영상 행의 모든 칸을 적는다. 두 시각은 넘긴 시각을 마이크로초로 반올림한 값이고 돌려준 영상은 저장된 행과 같다")
    void completeWritesEveryVideoColumn() {
        UUID owner = member();
        NewIntent asked = intent(1_000, 5_000);
        UUID intent = videos.reserve(owner, asked, QUOTA, now).intentId();
        Instant at = now.plusNanos(123_456_789);

        Copy copy = copy(1_000, "etag-1");
        Completed completed = videos.complete(owner, intent, copy, QUOTA, at);

        Instant rounded = now.plus(123_457, ChronoUnit.MICROS);
        assertThat(completed.outcome()).isEqualTo(CompleteOutcome.CREATED);
        VideoView view = completed.video();
        assertThat(view).isEqualTo(queries.find(owner, view.id()));
        assertThat(view).isEqualTo(new VideoView(copy.videoId(), copy.objectKey(), "video/mp4", 1_000, 5_000, false,
                null, rounded, 0, 0, null, null, null, null, null));
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM videos WHERE id=?", view.id());
        assertThat(row).containsEntry("user_id", owner).containsEntry("favorite", false)
                .containsEntry("purged_at", null).containsEntry("poster_key", null);
        assertThat(jdbc.queryForObject("SELECT poster_attempts FROM videos WHERE id=?", Integer.class, view.id())).isZero();
        assertThat(instant("SELECT updated_at FROM videos WHERE id=?", view.id())).isEqualTo(rounded);
        assertThat(jdbc.queryForMap("SELECT status, etag, video_id FROM upload_intents WHERE id=?", intent))
                .containsEntry("status", "finalized").containsEntry("etag", "etag-1").containsEntry("video_id", view.id());
    }

    @Test
    @DisplayName("complete 는 예약의 길이가 비어 있으면(옛 예약) 0 으로 적는다")
    void completeWritesZeroForAMissingDuration() {
        UUID owner = member();
        UUID intent = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,expires_at)
                VALUES (?,?,'pending','s3',?,'video/mp4',700,?)
                """, intent, owner, "videos/legacy-" + intent + ".mp4", OffsetDateTime.ofInstant(now.plusSeconds(600), ZoneOffset.UTC));

        VideoView view = videos.complete(owner, intent, copy(700, "etag-2"), QUOTA, now).video();

        assertThat(view.durationMs()).isZero();
        assertThat(jdbc.queryForObject("SELECT duration_ms FROM videos WHERE id=?", Integer.class, view.id())).isZero();
    }

    @Test
    @DisplayName("complete 는 복사한 키를 영상 행에 적고 복사본의 삭제를 거두며, 올린 자리는 주소의 시한 뒤에 지우도록 장부에 올린다. "
            + "확정하지 못하면 복사본을 지금 지운다 — 이미 확정된 예약, 닫힌 예약, 없는 예약, 탈퇴한 계정, 이미 지우기 시작한 복사본")
    void completeKeepsTheCopyOnlyWhenItCreatesTheVideo() {
        UUID owner = member();
        NewIntent asked = intent(1_000, 5_000);
        UUID intent = videos.reserve(owner, asked, QUOTA, now).intentId();
        Copy copy = copy(1_000, "e");

        assertThat(videos.complete(owner, intent, copy, QUOTA, now).video().objectKey()).isEqualTo(copy.objectKey());
        assertThat(cleanup.cancelled).containsExactly(copy.cleanupOperationId());
        assertThat(cleanup.scheduled).containsExactly(
                new RecordingCleanup.Scheduled(owner, List.of(asked.objectKey()), asked.expiresAt()));

        cleanup.scheduled.clear();
        Copy late = copy(1_000, "e2");
        Completed replayed = videos.complete(owner, intent, late, QUOTA, now);
        assertThat(replayed.outcome()).isEqualTo(CompleteOutcome.REPLAYED);
        assertThat(replayed.video().objectKey()).isEqualTo(copy.objectKey());
        assertThat(replayed.cleanupOperationIds()).hasSize(1);

        videos.delete(owner, copy.videoId(), now);
        cleanup.scheduled.clear();
        assertThat(videos.complete(owner, intent, late, QUOTA, now).outcome())
                .as("영상을 지운 예약으로 다시 만들지 않는다").isEqualTo(CompleteOutcome.EXPIRED);
        assertThat(videos.complete(owner, UUID.randomUUID(), late, QUOTA, now).outcome()).isEqualTo(CompleteOutcome.NOT_FOUND);
        UUID pending = videos.reserve(owner, intent(1_000, 1), QUOTA, now).intentId();
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", owner);
        assertThat(videos.complete(owner, pending, late, QUOTA, now).outcome()).isEqualTo(CompleteOutcome.NOT_FOUND);
        assertThat(cleanup.scheduled).hasSize(3)
                .containsOnly(new RecordingCleanup.Scheduled(owner, List.of(late.objectKey()), now));

        jdbc.update("UPDATE users SET status='active' WHERE id=?", owner);
        cleanup.refusesCancel = true;
        assertThat(videos.complete(owner, pending, late, QUOTA, now).outcome()).isEqualTo(CompleteOutcome.EXPIRED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos", Integer.class)).isZero();
    }

    @Test
    @DisplayName("scheduleCopyCleanup 은 복사할 키의 삭제를 자리의 수명 뒤로 올린다. 끝난 예약을 다시 받으면 어떤 영상도 쓰지 않는 새 자리이고 그 삭제도 올린다")
    void copiesAndSpareSlotsAreScheduledBeforeTheyExist() {
        UUID owner = member();
        videos.scheduleCopyCleanup(owner, "videos/new.mp4", now);
        assertThat(cleanup.scheduled).containsExactly(new RecordingCleanup.Scheduled(
                owner, List.of("videos/new.mp4"), now.plus(VideoRules.INTENT_TTL)));

        NewIntent asked = intent(1_000, 5_000);
        UUID intent = videos.reserve(owner, asked, QUOTA, now).intentId();
        var open = videos.reserve(owner, asked, QUOTA, now.plusSeconds(599));
        assertThat(open.objectKey()).as("열려 있으면 먼저 예약한 키").isEqualTo(asked.objectKey());
        assertThat(open.addressExpiresAt()).as("주소는 예약의 시한을 넘지 않는다").isEqualTo(asked.expiresAt());

        Copy copy = copy(1_000, "e");
        videos.complete(owner, intent, copy, QUOTA, now);
        cleanup.scheduled.clear();
        var closed = videos.reserve(owner, asked, QUOTA, now);
        assertThat(closed.outcome()).isEqualTo(ReserveOutcome.REPLAYED);
        assertThat(closed.intentId()).isEqualTo(intent);
        assertThat(closed.objectKey()).isNotIn(asked.objectKey(), copy.objectKey());
        assertThat(cleanup.scheduled).containsExactly(new RecordingCleanup.Scheduled(
                owner, List.of(closed.objectKey()), closed.addressExpiresAt()));
    }

    @Test
    @DisplayName("총량은 파기하지 않은 자기 영상의 바이트 합이다. 합이 상한과 같아지는 예약·확정은 통과하고 넘으면 QUOTA 다")
    void quotaCountsOnlyUnpurgedOwnBytesAndAllowsReachingTheLimit() {
        UUID owner = member();
        UUID other = member();
        video(owner, 4_000, now.minusSeconds(60), false);
        video(owner, 9_000, now.minusSeconds(50), true);
        video(other, 9_000, now.minusSeconds(40), false);

        assertThat(videos.reserve(owner, intent(6_001, 1), QUOTA, now).outcome()).isEqualTo(ReserveOutcome.QUOTA);
        UUID exact = videos.reserve(owner, intent(6_000, 1), QUOTA, now).intentId();
        assertThat(exact).isNotNull();
        NewIntent overAsked = intent(6_001, 1);
        UUID over = videos.reserve(owner, overAsked, QUOTA + 1, now).intentId();

        assertThat(videos.complete(owner, exact, copy(6_000, "e"), QUOTA, now).outcome())
                .isEqualTo(CompleteOutcome.CREATED);
        cleanup.scheduled.clear();
        Copy tooMuch = copy(6_001, "e");
        assertThat(videos.complete(owner, over, tooMuch, QUOTA + 6_000, now).outcome())
                .as("상한을 1 바이트 넘는다").isEqualTo(CompleteOutcome.QUOTA);
        assertThat(cleanup.scheduled).as("올린 자리는 주소의 시한 뒤에, 복사본은 지금").containsExactly(
                new RecordingCleanup.Scheduled(owner, List.of(overAsked.objectKey()), overAsked.expiresAt()),
                new RecordingCleanup.Scheduled(owner, List.of(tooMuch.objectKey()), now));
    }

    // ---- 즐겨찾기 ----

    @Test
    @DisplayName("setFavorite 는 즐겨찾기와 updated_at 을 바꾸고 바뀐 영상을 낸다. 남의 영상·없는 영상은 null 이고 바꾸지 않는다")
    void setFavoriteChangesOnlyOwnVideos() {
        UUID owner = member();
        UUID other = member();
        UUID id = video(owner, 100, now.minusSeconds(60), false);
        Instant at = now.plusNanos(1_500);

        VideoView changed = videos.setFavorite(owner, id, true, at);

        assertThat(changed).isEqualTo(queries.find(owner, id));
        assertThat(changed.favorite()).isTrue();
        assertThat(instant("SELECT updated_at FROM videos WHERE id=?", id)).isEqualTo(now.plus(2, ChronoUnit.MICROS));
        assertThat(videos.setFavorite(other, id, false, now)).isNull();
        assertThat(videos.setFavorite(owner, UUID.randomUUID(), false, now)).isNull();
        assertThat(jdbc.queryForObject("SELECT favorite FROM videos WHERE id=?", Boolean.class, id)).isTrue();
        assertThat(videos.setFavorite(owner, id, false, now).favorite()).isFalse();
    }

    // ---- 삭제와 파기 ----

    @Test
    @DisplayName("delete 는 그 영상의 받아쓰기(영상당 하나)만 지우고 예약의 영상 참조를 비운 뒤 행을 지우며, 영상과 포스터 키를 장부에 올린다")
    void deleteRemovesOnlyThisVideosRowsAndSchedulesBothKeys() {
        UUID owner = member();
        UUID id = videos.complete(owner, videos.reserve(owner, intent(100, 1), QUOTA, now).intentId(),
                copy(100, "e"), QUOTA, now).video().id();
        jdbc.update("UPDATE videos SET poster_key=? WHERE id=?", "posters/" + id + ".jpg", id);
        UUID kept = video(owner, 100, now, false);
        transcript(id);
        transcript(kept);
        cleanup.scheduled.clear();

        Removed removed = videos.delete(owner, id, now);

        assertThat(removed.outcome()).isEqualTo(RemoveOutcome.DELETED);
        assertThat(removed.video()).isNull();
        assertThat(removed.cleanupOperationIds()).hasSize(1);
        assertThat(cleanup.scheduled).containsExactly(new RecordingCleanup.Scheduled(owner,
                List.of("videos/" + id + ".mp4", "posters/" + id + ".jpg"), now));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM videos WHERE id=?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForList("SELECT video_id FROM video_transcripts", UUID.class)).containsExactly(kept);
        assertThat(jdbc.queryForObject("SELECT video_id FROM upload_intents WHERE user_id=?", UUID.class, owner)).isNull();
    }

    @Test
    @DisplayName("delete 는 파기한 영상이면 장부에 올리지 않고, 참조가 있으면 IN_USE, 남의 영상·없는 영상은 NOT_FOUND 이고 아무것도 바꾸지 않는다")
    void deleteOutcomes() {
        UUID owner = member();
        UUID purged = video(owner, 100, now, true);
        UUID used = video(owner, 100, now, false);
        practice(owner, used);
        transcript(used);

        assertThat(videos.delete(owner, purged, now)).isEqualTo(new Removed(RemoveOutcome.DELETED, null, List.of()));
        assertThat(cleanup.scheduled).isEmpty();
        assertThat(videos.delete(owner, used, now)).isEqualTo(new Removed(RemoveOutcome.IN_USE, null, List.of()));
        assertThat(videos.delete(member(), used, now)).isEqualTo(new Removed(RemoveOutcome.NOT_FOUND, null, List.of()));
        assertThat(videos.delete(owner, UUID.randomUUID(), now)).isEqualTo(new Removed(RemoveOutcome.NOT_FOUND, null, List.of()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM video_transcripts WHERE video_id=?", Integer.class, used)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT id FROM videos", UUID.class)).containsExactly(used);
    }

    @Test
    @DisplayName("purgeFile 은 그 영상의 받아쓰기를 지우고 purged_at·updated_at 을 적으며, 영상·포스터·참여작 모자이크본 키를 장부에 올린다. 다시 부르면 같은 답이고 장부에 다시 올리지 않는다")
    void purgeFileMarksTheVideoAndSchedulesEveryDerivedKey() {
        UUID owner = member();
        UUID id = video(owner, 100, now.minusSeconds(60), false);
        jdbc.update("UPDATE videos SET poster_key=? WHERE id=?", "posters/" + id + ".jpg", id);
        UUID kept = video(owner, 100, now, false);
        transcript(id);
        transcript(kept);
        entry(challenge(), owner, id, "mosaics/" + id + ".mp4");
        entry(challenge(), owner, id, null);
        Instant at = now.plusNanos(999);

        Removed purged = videos.purgeFile(owner, id, at);

        Instant rounded = now.plus(1, ChronoUnit.MICROS);
        assertThat(purged.outcome()).isEqualTo(RemoveOutcome.PURGED);
        assertThat(purged.video()).isEqualTo(queries.find(owner, id));
        assertThat(purged.video().purgedAt()).isEqualTo(rounded);
        assertThat(purged.video().entryCount()).isEqualTo(2);
        assertThat(instant("SELECT updated_at FROM videos WHERE id=?", id)).isEqualTo(rounded);
        assertThat(cleanup.scheduled).extracting(RecordingCleanup.Scheduled::keys).containsExactly(
                List.of("videos/" + id + ".mp4", "posters/" + id + ".jpg", "mosaics/" + id + ".mp4"));
        assertThat(jdbc.queryForList("SELECT video_id FROM video_transcripts", UUID.class)).containsExactly(kept);

        Removed again = videos.purgeFile(owner, id, now.plusSeconds(60));
        assertThat(again).isEqualTo(new Removed(RemoveOutcome.PURGED, purged.video(), List.of()));
        assertThat(cleanup.scheduled).hasSize(1);
        assertThat(videos.purgeFile(member(), kept, now).outcome()).isEqualTo(RemoveOutcome.NOT_FOUND);
    }

    @Test
    @DisplayName("영상과 포스터 키가 같아도 보관함 삭제·파기는 두 칸을, 연습 삭제는 중복을 뺀 한 키를 장부에 올린다")
    void duplicateKeysKeepTheirOriginalCleanupShape(@Autowired PracticeGroupErasure erasure) {
        UUID owner = member();
        UUID deleted = video(owner, 100, now, false);
        UUID purged = video(owner, 100, now, false);
        UUID grouped = video(owner, 100, now, false);
        UUID root = practice(owner, grouped);
        // 실제 생성하는 두 키는 확장자가 다르다. 여기서는 같은 값을 직접 심는다.
        jdbc.update("UPDATE videos SET poster_key=object_key WHERE user_id=?", owner);

        assertThat(videos.delete(owner, deleted, now).outcome()).isEqualTo(RemoveOutcome.DELETED);
        assertThat(videos.purgeFile(owner, purged, now).outcome()).isEqualTo(RemoveOutcome.PURGED);
        assertThat(erasure.erase(owner, root, now)).hasSize(1);

        String deleteKey = "videos/" + deleted + ".mp4";
        String purgeKey = "videos/" + purged + ".mp4";
        assertThat(cleanup.scheduled).extracting(RecordingCleanup.Scheduled::keys).containsExactly(
                List.of(deleteKey, deleteKey), List.of(purgeKey, purgeKey), List.of("videos/" + grouped + ".mp4"));
    }

    // ---- 포스터 ----

    @Test
    @DisplayName("attachPoster 는 활성 주인의 파기 안 된 영상에 키만 적고 updated_at 은 두며 장부에 올리지 않는다")
    void attachPosterWritesOnlyTheKey() {
        UUID owner = member();
        UUID id = video(owner, 100, now.minusSeconds(60), false);
        Instant before = instant("SELECT updated_at FROM videos WHERE id=?", id);

        assertThat(videos.attachPoster(new PosterJob(id, owner, "videos/" + id + ".mp4", 1), "posters/a.jpg", now)).isEmpty();

        assertThat(jdbc.queryForObject("SELECT poster_key FROM videos WHERE id=?", String.class, id)).isEqualTo("posters/a.jpg");
        assertThat(instant("SELECT updated_at FROM videos WHERE id=?", id)).isEqualTo(before);
        assertThat(cleanup.scheduled).isEmpty();
    }

    @Test
    @DisplayName("attachPoster 는 영상이 파기·삭제됐거나 주인이 바뀌었거나 계정이 활성이 아니면 붙이지 않고 포스터 키를 장부에 올린다")
    void attachPosterRefusesAndSchedulesThePoster() {
        UUID owner = member();
        UUID purged = video(owner, 100, now, true);
        UUID moved = video(member(), 100, now, false);
        UUID inactiveOwner = member();
        UUID inactive = video(inactiveOwner, 100, now, false);
        jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", inactiveOwner);

        for (PosterJob job : List.of(new PosterJob(purged, owner, "k", 1), new PosterJob(UUID.randomUUID(), owner, "k", 1),
                new PosterJob(moved, owner, "k", 1), new PosterJob(inactive, inactiveOwner, "k", 1))) {
            assertThat(videos.attachPoster(job, "posters/" + job.videoId() + ".jpg", now)).hasSize(1);
        }

        assertThat(cleanup.scheduled).extracting(RecordingCleanup.Scheduled::keys).hasSize(4)
                .allSatisfy(keys -> assertThat(keys).hasSize(1).allMatch(key -> key.startsWith("posters/")));
        assertThat(jdbc.queryForList("SELECT poster_key FROM videos WHERE poster_key IS NOT NULL", String.class)).isEmpty();
    }

    // ---- 잠금과 경합 ----

    @Test
    @DisplayName("delete·purgeFile·attachPoster 는 영상 행을 FOR UPDATE 로 잡는다: 바깥이 그 행을 FOR KEY SHARE 로 잡으면 그 뒤에서 기다린다")
    void removalsAndPosterLockTheVideoRowForUpdate() throws Exception {
        UUID owner = member();
        List<Supplier<Object>> calls = new ArrayList<>();
        UUID deleted = video(owner, 100, now, false);
        UUID purged = video(owner, 100, now, false);
        UUID postered = video(owner, 100, now, false);
        calls.add(() -> videos.delete(owner, deleted, now));
        calls.add(() -> videos.purgeFile(owner, purged, now));
        calls.add(() -> videos.attachPoster(new PosterJob(postered, owner, "k", 1), "posters/p.jpg", now));
        List<UUID> rows = List.of(deleted, purged, postered);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            for (int i = 0; i < calls.size(); i++) {
                lockVideo(probe, rows.get(i), "FOR KEY SHARE");
                Supplier<Object> call = calls.get(i);
                Future<Object> blocked = pool.submit(call::get);
                String waiting = awaitStatementWaitingOn("videos");
                probe.rollback();
                assertThat(waiting).startsWith("select").contains("from videos").contains("for update");
                blocked.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT id FROM videos ORDER BY purged_at NULLS FIRST", UUID.class))
                .containsExactly(postered, purged);
    }

    @Test
    @DisplayName("회차 시작이 그 영상을 가리키는 행을 넣는 중이면 delete 는 주인의 사용자 행 잠금에서 기다렸다가, 커밋되면 IN_USE, 되돌려지면 지운다")
    void deleteWaitsForAPracticeThatStartsOnTheSameVideo() throws Exception {
        UUID owner = member();
        UUID committed = video(owner, 100, now, false);
        UUID rolledBack = video(owner, 100, now, false);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            insertPractice(probe, owner, committed);
            Future<Removed> blocked = pool.submit(() -> videos.delete(owner, committed, now));
            assertThat(awaitStatementWaitingOn("users")).contains("for update");
            probe.commit();
            assertThat(blocked.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(RemoveOutcome.IN_USE);

            insertPractice(probe, owner, rolledBack);
            Future<Removed> later = pool.submit(() -> videos.delete(owner, rolledBack, now));
            awaitStatementWaitingOn("users");
            probe.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(RemoveOutcome.DELETED);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT id FROM videos", UUID.class)).containsExactly(committed);
    }

    @Test
    @DisplayName("공개 참여작이 쓰는 영상의 purgeFile 은 IN_PUBLIC_ENTRY 이고 영상·받아쓰기·장부가 그대로다. 비공개로 돌리면 파기한다")
    void purgeFileRefusesAVideoThatAPublicEntryUses() {
        UUID owner = member();
        UUID id = video(owner, 100, now, false);
        transcript(id);
        UUID entry = entry(challenge(), owner, id, null);
        jdbc.update("UPDATE challenge_entries SET visibility='public', published_at=? WHERE id=?",
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC), entry);

        assertThat(videos.purgeFile(owner, id, now)).isEqualTo(new Removed(RemoveOutcome.IN_PUBLIC_ENTRY, null, List.of()));
        assertThat(queries.find(owner, id).purgedAt()).isNull();
        assertThat(jdbc.queryForList("SELECT video_id FROM video_transcripts", UUID.class)).containsExactly(id);
        assertThat(cleanup.scheduled).isEmpty();

        jdbc.update("UPDATE challenge_entries SET visibility='private' WHERE id=?", entry);
        assertThat(videos.purgeFile(owner, id, now).outcome()).isEqualTo(RemoveOutcome.PURGED);
    }

    @Test
    @DisplayName("공개 전환이 그 영상 행을 잡고 참여작을 공개로 바꾸는 중이면 purgeFile 은 영상 행 잠금에서 기다렸다가, 커밋되면 "
            + "IN_PUBLIC_ENTRY, 되돌려지면 파기한다")
    void purgeFileWaitsForAnEntryThatIsBeingPublished() throws Exception {
        UUID owner = member();
        UUID committed = video(owner, 100, now, false);
        UUID rolledBack = video(owner, 100, now, false);
        UUID first = entry(challenge(), owner, committed, null);
        UUID second = entry(challenge(), owner, rolledBack, null);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection probe = probe()) {
            publish(probe, committed, first);
            Future<Removed> blocked = pool.submit(() -> videos.purgeFile(owner, committed, now));
            assertThat(awaitStatementWaitingOn("videos")).contains("for update");
            probe.commit();
            assertThat(blocked.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(RemoveOutcome.IN_PUBLIC_ENTRY);

            publish(probe, rolledBack, second);
            Future<Removed> later = pool.submit(() -> videos.purgeFile(owner, rolledBack, now));
            awaitStatementWaitingOn("videos");
            probe.rollback();
            assertThat(later.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(RemoveOutcome.PURGED);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT id FROM videos WHERE purged_at IS NOT NULL", UUID.class)).containsExactly(rolledBack);
    }

    // ---- 문장 ----

    @Test
    @DisplayName("보관함 동작마다 나가는 문장의 수와 종류")
    void eachOperationSendsTheseStatements() {
        SoftAssertions soft = new SoftAssertions();
        UUID owner = member();
        NewIntent first = intent(100, 1);
        UUID[] intent = new UUID[1];
        soft.assertThat(statementsOf(() -> intent[0] = videos.reserve(owner, first, QUOTA, now).intentId()))
                .as("새 예약").containsExactly("select upload_intents", "select videos", "insert upload_intents");
        soft.assertThat(statementsOf(() -> videos.reserve(owner, first, QUOTA, now)))
                .as("같은 요청의 재전송").containsExactly("select upload_intents");
        soft.assertThat(statementsOf(() -> queries.findIntent(owner, intent[0]))).containsExactly("select upload_intents");
        UUID[] video = new UUID[1];
        soft.assertThat(statementsOf(() -> video[0] = videos.complete(owner, intent[0], copy(100, "e"),
                QUOTA, now).video().id()))
                .as("확정")
                .containsExactly("select users for update of ue1_0", "select upload_intents for update", "select videos",
                        "insert videos", "update upload_intents", "select videos");
        soft.assertThat(statementsOf(() -> videos.complete(owner, intent[0], copy(100, "e"), QUOTA, now)))
                .as("확정된 예약의 재전송")
                .containsExactly("select users for update of ue1_0", "select upload_intents for update", "select videos");
        UUID late = videos.reserve(owner, intent(100, 1), QUOTA, now).intentId();
        soft.assertThat(statementsOf(() -> videos.expireIntent(owner, late, now)))
                .containsExactly("select upload_intents for update", "update upload_intents");
        soft.assertThat(statementsOf(() -> videos.sweepExpiredIntents(now)))
                .containsExactly("select upload_intents for update skip locked");
        soft.assertThat(statementsOf(() -> service.list(owner, "all", null))).containsExactly("select videos");
        soft.assertThat(statementsOf(() -> queries.find(owner, video[0]))).containsExactly("select videos");
        soft.assertThat(statementsOf(() -> videos.setFavorite(owner, video[0], true, now)))
                .containsExactly("update videos", "select videos");
        soft.assertThat(statementsOf(() -> videos.setFavorite(owner, UUID.randomUUID(), true, now)))
                .as("없는 영상이면 다시 읽지 않는다").containsExactly("update videos");
        soft.assertThat(statementsOf(() -> videos.attachPoster(new PosterJob(video[0], owner, "k", 1), "posters/p.jpg", now)))
                .containsExactly("select users for update of ue1_0", "select videos for update of ve1_0", "update videos");
        soft.assertThat(statementsOf(() -> videos.purgeFile(owner, video[0], now)))
                .as("공개 참여작은 영상 행을 잡은 뒤에 본다")
                .containsExactly("select users for update of ue1_0", "select videos for update of ve1_0", "select (none)",
                        "delete video_transcripts", "update videos",
                        "select challenge_entries", "select videos");
        soft.assertThat(statementsOf(() -> videos.delete(owner, video[0], now)))
                .containsExactly("select users for update of ue1_0", "select videos for update of ve1_0", "select (none)", "delete video_transcripts",
                        "update upload_intents", "delete videos");
        soft.assertThat(statementsOf(() -> videos.delete(owner, video[0], now)))
                .as("없으면 잠금 조회 둘").containsExactly("select users for update of ue1_0", "select videos for update of ve1_0");
        UUID used = video(owner, 100, now, false);
        practice(owner, used);
        soft.assertThat(statementsOf(() -> videos.delete(owner, used, now)))
                .as("참조가 있으면 지우지 않는다")
                .containsExactly("select users for update of ue1_0", "select videos for update of ve1_0", "select (none)");
        soft.assertThat(statementsOf(() -> videos.claimPoster(3))).containsExactly("with select for update of v skip locked");
        UUID guest = member();
        soft.assertThat(statementsOf(() -> {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> ownership.reassign(owner, guest));
            return null;
        })).containsExactly("update upload_intents", "update upload_intents", "update videos");
        soft.assertAll();
    }

    // ---- 도움 ----

    private static final Pattern WITH_CHANGE = Pattern.compile("^with \\w+ as \\( ?(insert into|update|delete from) (\\w+)\\b.*");
    private static final Pattern INSERT = Pattern.compile("^insert into (\\w+)\\b.*");
    private static final Pattern UPDATE = Pattern.compile("^update (\\w+)\\b.*");
    private static final Pattern DELETE = Pattern.compile("^delete from (\\w+)\\b.*");
    private static final Pattern TABLE = Pattern.compile("^(\\w+)\\b.*");
    private static final Pattern LOCK = Pattern.compile(" for update( of \\w+)?( skip locked)?");

    /**
     * 문장을 "<종류> <표>[ 덧붙임]" 으로 줄인다. 별칭·열 목록·매개변수 표기는 두 구현이 달라 견주지 않는다. SELECT 의 표는 바깥
     * FROM 의 첫 표이고 바깥 FROM 이 없으면 "(none)" 이다. 잠금은 {@code for update [of 별칭] [skip locked]} 를 그대로 붙인다 —
     * 표 하나를 잠그는 조회에서 네이티브 {@code FOR UPDATE} 와 JPQL 의 {@code for update of <별칭>} 은 같은 세기다
     * ({@code PessimisticWriteLockIT}, 위 잠금 테스트).
     */
    static String label(String sql) {
        String text = sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String returning = text.contains(" returning ") ? " returning" : "";
        Matcher locked = LOCK.matcher(text);
        String lock = locked.find() ? locked.group() : "";
        Matcher matcher;
        if ((matcher = WITH_CHANGE.matcher(text)).matches()) {
            return matcher.group(1).split(" ")[0] + " " + matcher.group(2) + returning;
        }
        if (text.startsWith("with ")) {
            return "with select" + lock;
        }
        if (text.startsWith("select ")) {
            return "select " + outerTable(text) + lock;
        }
        if ((matcher = INSERT.matcher(text)).matches()) {
            return "insert " + matcher.group(1) + returning;
        }
        if ((matcher = UPDATE.matcher(text)).matches()) {
            return "update " + matcher.group(1) + returning;
        }
        if ((matcher = DELETE.matcher(text)).matches()) {
            return "delete " + matcher.group(1) + returning;
        }
        return text;
    }

    /** 괄호 밖에 있는 첫 " from " 뒤의 표 이름. */
    private static String outerTable(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && text.startsWith(" from ", i)) {
                Matcher matcher = TABLE.matcher(text.substring(i + " from ".length()));
                return matcher.matches() ? matcher.group(1) : "(subquery)";
            }
        }
        return "(none)";
    }

    private List<String> statementsOf(Supplier<?> call) {
        SqlRecorder.STATEMENTS.get().clear();
        call.get();
        List<String> sent = SqlRecorder.STATEMENTS.get().stream().map(VideoRepositoryIT::label).toList();
        SqlRecorder.STATEMENTS.get().clear();
        return sent;
    }

    private NewIntent intent(long byteSize, int durationMs) {
        UUID request = UUID.randomUUID();
        return new NewIntent(request, "f-" + byteSize + "-" + durationMs, "videos/" + request + ".mp4", "video/mp4",
                byteSize, durationMs, now.plusSeconds(600));
    }

    private static Copy copy(long byteSize, String etag) {
        UUID id = UUID.randomUUID();
        return new Copy(id, "videos/" + id + ".mp4", new VideoStorage.Stored(byteSize, etag), UUID.randomUUID());
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        return id;
    }

    private UUID video(UUID owner, long byteSize, Instant createdAt, boolean purged) {
        UUID id = UUID.randomUUID();
        OffsetDateTime at = OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms,purged_at,created_at,updated_at)
                VALUES (?,?,?,'video/mp4',?,1,?,?,?)
                """, id, owner, "videos/" + id + ".mp4", byteSize, purged ? at : null, at, at);
        return id;
    }

    private void transcript(UUID videoId) {
        jdbc.update("INSERT INTO video_transcripts(id,video_id,status) VALUES (?,?,'ready')", UUID.randomUUID(), videoId);
    }

    private UUID practice(UUID owner, UUID videoId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'closed','legacy','그 외','그 외')
                """, id, owner, videoId, id);
        return id;
    }

    private UUID challenge() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenges(id,line,work,duration_days,origin,request_id,request_fingerprint,starts_at,ends_at)
                VALUES (?,?,'창작',7,'team',?,?,?,?)
                """, id, "대사 " + id, UUID.randomUUID(), "0".repeat(64),
                OffsetDateTime.ofInstant(now.minus(Duration.ofDays(1)), ZoneOffset.UTC),
                OffsetDateTime.ofInstant(now.plus(Duration.ofDays(6)), ZoneOffset.UTC));
        return id;
    }

    private UUID entry(UUID challenge, UUID owner, UUID videoId, String mosaicKey) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO challenge_entries (id,challenge_id,user_id,video_id,visibility,request_id,request_fingerprint,created_at)
                VALUES (?,?,?,?,'private',?,?,?)
                """, id, challenge, owner, videoId, UUID.randomUUID(), "0".repeat(64), OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        if (mosaicKey != null) {
            jdbc.update("UPDATE challenge_entries SET mosaic_key=? WHERE id=?", mosaicKey, id);
        }
        return id;
    }

    private Instant instant(String sql, Object... args) {
        return jdbc.queryForObject(sql, OffsetDateTime.class, args).toInstant();
    }

    private Connection probe() throws SQLException {
        Connection probe = DriverManager.getConnection(databaseUrl,
                PostgresContainerSupport.POSTGRES.getUsername(), PostgresContainerSupport.POSTGRES.getPassword());
        probe.setAutoCommit(false);
        return probe;
    }

    private static void lockVideo(Connection probe, UUID id, String strength) throws SQLException {
        try (PreparedStatement statement = probe.prepareStatement("SELECT 1 FROM videos WHERE id=? " + strength)) {
            statement.setObject(1, id);
            statement.execute();
        }
    }

    /** 공개 전환처럼 영상 행을 FOR UPDATE 로 잡고 참여작을 공개로 바꾼다. 커밋하지 않는다. */
    private static void publish(Connection probe, UUID videoId, UUID entryId) throws SQLException {
        lockVideo(probe, videoId, "FOR UPDATE");
        try (PreparedStatement statement = probe.prepareStatement(
                "UPDATE challenge_entries SET visibility='public', published_at=now() WHERE id=?")) {
            statement.setObject(1, entryId);
            statement.execute();
        }
    }

    private static void insertPractice(Connection probe, UUID owner, UUID videoId) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement statement = probe.prepareStatement("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'closed','legacy','그 외','그 외')
                """)) {
            statement.setObject(1, id);
            statement.setObject(2, owner);
            statement.setObject(3, videoId);
            statement.setObject(4, id);
            statement.execute();
        }
    }

    /** 그 표를 쓰는 문장이 잠금을 기다리면 그 문장을 소문자로 낸다. */
    private String awaitStatementWaitingOn(String table) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            List<String> waiting = jdbc.queryForList("""
                    SELECT query FROM pg_stat_activity
                    WHERE datname=current_database() AND wait_event_type='Lock'
                      AND query ILIKE ?
                    """, String.class, "%" + table + "%");
            if (!waiting.isEmpty()) {
                return waiting.getFirst().strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            }
            Thread.sleep(10);
        }
        throw new AssertionError("잠금 뒤에서 기다리는 문장이 없다");
    }
}
