package com.acttub.actingapi.account.profile.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.account.auth.app.PushTokenRevocation;
import com.acttub.actingapi.account.profile.app.AccountCleanupLedger;
import com.acttub.actingapi.account.profile.app.ProfileRepository;
import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.account.profile.domain.Account;
import com.acttub.actingapi.account.profile.domain.NotificationSettings;
import com.acttub.actingapi.account.profile.domain.Profile;
import com.acttub.actingapi.integration.storage.StoredPhotos;
import com.acttub.actingapi.platform.schema.ActingDirection;
import com.acttub.actingapi.platform.schema.ActingExperience;
import com.acttub.actingapi.platform.schema.ActingGoal;
import com.acttub.actingapi.platform.schema.PgEnum;
import com.acttub.actingapi.platform.schema.ProfileGender;
import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class PostgresProfileRepository implements ProfileRepository, StoredPhotos {

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final AccountCleanupLedger cleanups;

    /** 알림을 모두 끌 때 푸시 토큰을 지우는 주인. */
    private final PushTokenRevocation pushTokens;

    private final AccountRowLock accountRows;

    PostgresProfileRepository(
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            AccountCleanupLedger cleanups,
            PushTokenRevocation pushTokens,
            AccountRowLock accountRows) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.cleanups = cleanups;
        this.pushTokens = pushTokens;
        this.accountRows = accountRows;
    }

    /**
     * 회원 자료를 쓰는 트랜잭션의 첫 문장. 탈퇴({@link PostgresAccountClosure#withdraw})가 잡는 것과 <b>같은 {@code users} 행</b>을
     * 잡고 활성인지 본다.
     *
     * <p>게이트의 계정 상태 확인은 요청의 앞머리에서 끝난다. 그 뒤에 다른 기기의 탈퇴가 커밋되면, 이 확인이
     * 없는 쓰기는 파기한 이름·생년월일·사진 키를 다시 채운다 — 탈퇴는 {@code users} 행을 남기므로 FK 도 막지
     * 못한다. 행을 잡으면 둘은 줄을 선다: 쓰기가 먼저면 탈퇴가 그 뒤에 파기하고, 탈퇴가 먼저면 여기서 거짓이다.
     *
     * @return 없거나 활성이 아니면 {@code false} — 아무것도 쓰지 않는다
     */
    private boolean lockActive(UUID userId) {
        return accountRows.lockActive(userId);
    }

    /**
     * 계정 뼈대와 프로필을 한 번에 읽는다.
     *
     * <p>게스트 여부는 신원으로 판정한다 — 신원이 있고 전부 {@code guest} 면 게스트다. 프로필 행이
     * 없으면(LEFT JOIN 이 비면) 프로필은 {@code null} 이다.
     */
    @Override
    public Account find(UUID userId) {
        return findAll(List.of(userId)).stream().findFirst().orElse(null);
    }

    @Override
    public List<Account> findAll(Collection<UUID> userIds) {
        List<Tuple> rows = list(entityManager.createNativeQuery("""
                SELECT users.id,users.email,users.status,
                       (EXISTS (SELECT 1 FROM user_identities
                                WHERE user_identities.user_id=users.id)
                        AND NOT EXISTS (SELECT 1 FROM user_identities
                                        WHERE user_identities.user_id=users.id
                                          AND user_identities.provider<>'guest')) AS guest,
                       user_profiles.user_id AS profile_user_id,
                       user_profiles.name,user_profiles.gender,user_profiles.birth_date,
                       user_profiles.experience,user_profiles.goal,
                       user_profiles.photo_key,user_profiles.bio,
                       (SELECT string_agg(direction, ',' ORDER BY CASE direction
                                                                    WHEN 'media' THEN 1
                                                                    WHEN 'stage' THEN 2
                                                                  END)
                        FROM user_profile_directions
                        WHERE user_profile_directions.user_id=users.id) AS directions
                FROM users
                LEFT JOIN user_profiles ON user_profiles.user_id=users.id
                WHERE users.id IN (:userIds)
                """, Tuple.class)
                .setParameter("userIds", userIds));
        return rows.stream().map(row -> account(row)).toList();
    }

    /** 게이트가 요청마다 부르므로 판정에 드는 칸만 읽는다. 무엇이 필수인지는 {@link Profile#complete} 가 정한다. */
    @Override
    public boolean profileComplete(UUID userId) {
        List<Tuple> rows = entityManager.createQuery("""
                        select p.name as name, p.gender as gender, p.birthDate as birthDate, p.experience as experience,
                               p.goal as goal, d.direction as direction
                        from UserProfileEntity p
                        left join UserProfileDirectionEntity d on d.userId = p.userId
                        where p.userId = :userId
                        """, Tuple.class)
                .setParameter("userId", userId)
                .getResultList();
        if (rows.isEmpty()) {
            return false;
        }
        Tuple row = rows.getFirst();
        return new Profile(
                row.get("name", String.class),
                dbValue(row.get("gender", ProfileGender.class)),
                row.get("birthDate", LocalDate.class),
                rows.stream()
                        .map(each -> dbValue(each.get("direction", ActingDirection.class)))
                        .filter(Objects::nonNull)
                        .toList(),
                dbValue(row.get("experience", ActingExperience.class)),
                dbValue(row.get("goal", ActingGoal.class)),
                null,
                null).complete();
    }

    private static String dbValue(PgEnum value) {
        return value == null ? null : value.dbValue();
    }

    /**
     * 아는 어휘인지 확인하고 DB 값을 그대로 돌려준다.
     *
     * <p><b>Domain Model 이 문자열을 들되 느슨해지지는 않게 하는 자리다.</b> 열거형은
     * {@code jakarta.persistence} 를 끌고 있어 {@code domain} 으로 들일 수 없지만, 그렇다고
     * 어휘 밖 값을 통과시키면 재편이 실패 경로를 넓힌다 — 스키마를 먼저 넓히고 코드를 나중에
     * 좁히는 배포 순서에서 <b>DB 에 값이 먼저, 자바가 나중</b>은 실제로 일어난다. 종전처럼
     * 여기서 터지고 500 이 난다. ({@code practice} 가 검증 없이 문자열을 쓰는 것은 그쪽이
     * 재편 전부터 그랬기 때문이고, 이 넷은 열거형이었다.)
     */
    private static String status(String raw) {
        return UserStatus.valueOf(raw.toUpperCase(Locale.ROOT)).dbValue();
    }

    /** 위와 같은 판단이다 — 아는 어휘인지 확인하고 DB 값을 그대로 돌려준다. 비어 있으면 {@code null}. */
    private static <E extends Enum<E> & PgEnum> String known(Class<E> vocabulary, String raw) {
        return raw == null ? null : Enum.valueOf(vocabulary, raw.toUpperCase(Locale.ROOT)).dbValue();
    }

    /**
     * 프로필 행은 처음 저장할 때 생기므로 upsert 다. 이름은 {@code user_profiles.name} 에만 쓴다 —
     * {@code users.nickname} 은 보지 않는다 (V9, apps/api/CONTRACT.md §5-1).
     *
     * <p>{@code INSERT … SELECT FROM users} 인 것은 없는 사용자를 FK 위반이 아니라 <b>0행</b>으로
     * 돌려받기 위해서다. 그래야 "없으면 {@code null}" 이 그대로 성립한다. 방향은 같은 트랜잭션에서
     * 통째로 갈아 끼운다 — 부분 저장은 없다.
     */
    @Override
    public Account saveProfile(UUID userId, Profile profile, String signupClient) {
        return transaction.execute(status -> {
            if (!lockActive(userId)) {
                return null;
            }
            int saved = entityManager.createNativeQuery("""
                    INSERT INTO user_profiles(user_id,name,gender,birth_date,experience,goal,bio,signup_client)
                    SELECT id,:name,:gender,:birthDate,:experience,:goal,CAST(:bio AS text),CAST(:signupClient AS text)
                    FROM users
                    WHERE id=:userId
                    ON CONFLICT (user_id) DO UPDATE
                    SET name=EXCLUDED.name,gender=EXCLUDED.gender,birth_date=EXCLUDED.birth_date,
                        experience=EXCLUDED.experience,goal=EXCLUDED.goal,bio=EXCLUDED.bio,
                        signup_client=COALESCE(user_profiles.signup_client,EXCLUDED.signup_client),
                        updated_at=now()
                    """)
                    .setParameter("name", profile.name())
                    .setParameter("gender", profile.gender())
                    .setParameter("birthDate", Date.valueOf(profile.birthDate()))
                    .setParameter("experience", profile.experience())
                    .setParameter("goal", profile.goal())
                    // 소개는 비어 있을 수 있다. SELECT 목록의 NULL 파라미터는 타입을 추론하지 못해 CAST 한다.
                    .setParameter("bio", profile.bio())
                    // 가입한 판은 처음 한 번만 남는다(COALESCE). 같은 이유로 NULL 파라미터는 CAST 한다.
                    .setParameter("signupClient", signupClient)
                    .setParameter("userId", userId)
                    .executeUpdate();
            if (saved == 0) {
                return null;
            }
            entityManager.createQuery("delete from UserProfileDirectionEntity d where d.userId = :userId")
                    .setParameter("userId", userId)
                    .executeUpdate();
            for (String direction : profile.directions()) {
                entityManager.createQuery("""
                                insert into UserProfileDirectionEntity (id, userId, direction)
                                values (:id, :userId, :direction)
                                """)
                        .setParameter("id", UUID.randomUUID())
                        .setParameter("userId", userId)
                        .setParameter("direction", ActingDirection.valueOf(direction.toUpperCase(Locale.ROOT)))
                        .executeUpdate();
            }
            return find(userId);
        });
    }

    @Override
    public NotificationSettings notificationSettings(UUID userId) {
        List<Tuple> rows = entityManager.createQuery("""
                        select p.notifyAnalysisDone as notify_analysis_done, p.notifyChallenge as notify_challenge,
                               p.notifyEveningReminder as notify_evening_reminder
                        from UserProfileEntity p
                        where p.userId = :userId
                        """, Tuple.class)
                .setParameter("userId", userId)
                .getResultList();
        return rows.isEmpty() ? null : settings(rows.getFirst());
    }

    /**
     * "셋 다 꺼짐"과 "토큰 없음"이 한 트랜잭션이어야 한다 — 나누면 꺼 놓고도 알림이 오는 틈이 생긴다. 토큰은 주인({@code push})이
     * 이 트랜잭션 안에서 지운다.
     */
    @Override
    public NotificationSettings updateNotificationSettings(
            UUID userId, Boolean analysisDone, Boolean challenge, Boolean eveningReminder) {
        return transaction.execute(status -> {
            if (!lockActive(userId)) {
                return null;
            }
            List<Tuple> rows = list(entityManager.createNativeQuery("""
                    WITH changed AS (
                        UPDATE user_profiles
                        SET notify_analysis_done=COALESCE(CAST(:analysisDone AS boolean),notify_analysis_done),
                            notify_challenge=COALESCE(CAST(:challenge AS boolean),notify_challenge),
                            notify_evening_reminder=
                                COALESCE(CAST(:eveningReminder AS boolean),notify_evening_reminder),
                            updated_at=now()
                        WHERE user_id=:userId
                        RETURNING notify_analysis_done,notify_challenge,notify_evening_reminder
                    )
                    SELECT notify_analysis_done,notify_challenge,notify_evening_reminder FROM changed
                    """, Tuple.class)
                    .setParameter("analysisDone", analysisDone)
                    .setParameter("challenge", challenge)
                    .setParameter("eveningReminder", eveningReminder)
                    .setParameter("userId", userId));
            if (rows.isEmpty()) {
                return null;
            }
            NotificationSettings settings = settings(rows.getFirst());
            if (settings.pushesTurnedOff()) {
                pushTokens.revokeAllOf(userId);
            }
            return settings;
        });
    }

    private static NotificationSettings settings(Tuple row) {
        return new NotificationSettings(
                row.get("notify_analysis_done", Boolean.class),
                row.get("notify_challenge", Boolean.class),
                row.get("notify_evening_reminder", Boolean.class));
    }

    /**
     * 앞의 올리기가 남긴 키를 <b>같은 문장에서</b> 돌려받아 장부에 올린다. 그냥 덮으면 올리다 만 객체의 키를
     * 아는 곳이 없어져 탈퇴도 그 객체를 지우지 못한다. 그 주소는 시한까지 살아 있으므로 삭제는 시한 뒤로
     * 미룬다 — 먼저 지우면 그 뒤에 올라온 객체가 다시 남는다.
     */
    @Override
    public boolean beginPhotoUpload(UUID userId, PhotoUpload upload, Instant now) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!lockActive(userId)) {
                return false;
            }
            List<Tuple> rows = list(entityManager.createNativeQuery("""
                    WITH before AS (
                        SELECT user_id,photo_upload_key,photo_upload_expires_at
                        FROM user_profiles
                        WHERE user_id=:userId
                        FOR UPDATE
                    ), changed AS (
                        UPDATE user_profiles
                        SET photo_upload_key=:objectKey,photo_upload_mime_type=:mimeType,
                            photo_upload_size_bytes=:sizeBytes,photo_upload_expires_at=:expiresAt,
                            updated_at=now()
                        FROM before
                        WHERE user_profiles.user_id=before.user_id
                        RETURNING before.photo_upload_key AS abandoned,
                                  before.photo_upload_expires_at AS abandoned_expires_at
                    )
                    SELECT abandoned,abandoned_expires_at FROM changed
                    """, Tuple.class)
                    .setParameter("objectKey", upload.objectKey())
                    .setParameter("mimeType", upload.mimeType())
                    .setParameter("sizeBytes", upload.sizeBytes())
                    .setParameter("expiresAt", upload.expiresAt().atOffset(ZoneOffset.UTC))
                    .setParameter("userId", userId));
            if (rows.isEmpty()) {
                return false;
            }
            String abandoned = rows.getFirst().get("abandoned", String.class);
            if (abandoned != null) {
                Instant abandonedExpiresAt = rows.getFirst().get("abandoned_expires_at", Instant.class);
                cleanups.schedule(userId, List.of(abandoned), now, abandonedExpiresAt == null ? now : abandonedExpiresAt);
            }
            return true;
        }));
    }

    @Override
    public List<String> photoKeys() {
        return entityManager.createQuery(
                "select p.photoKey from UserProfileEntity p where p.photoKey is not null order by p.userId", String.class)
                .getResultList();
    }

    @Override
    public PhotoUpload pendingPhotoUpload(UUID userId) {
        List<Tuple> rows = entityManager.createQuery("""
                        select p.photoUploadKey as photo_upload_key, p.photoUploadMimeType as photo_upload_mime_type,
                               p.photoUploadSizeBytes as photo_upload_size_bytes,
                               p.photoUploadExpiresAt as photo_upload_expires_at
                        from UserProfileEntity p
                        where p.userId = :userId
                          and p.photoUploadKey is not null
                        """, Tuple.class)
                .setParameter("userId", userId)
                .getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Tuple row = rows.getFirst();
        return new PhotoUpload(
                row.get("photo_upload_key", String.class),
                row.get("photo_upload_mime_type", String.class),
                row.get("photo_upload_size_bytes", Long.class),
                row.get("photo_upload_expires_at", Instant.class));
    }

    /**
     * 옛 키를 <b>같은 문장에서</b> 돌려받는다 — 조회 후 쓰기로 나누면 두 완료가 겹쳤을 때 같은 옛
     * 사진을 두 번 지우려 한다 (apps/api/CONTRACT.md §5-2). 옛 객체의 삭제는 같은 트랜잭션에서 장부에 올린다 —
     * 커밋 뒤에 저장소가 실패해도 키를 잃지 않는다.
     */
    @Override
    public List<UUID> completePhotoUpload(UUID userId, String objectKey, Instant now) {
        return transaction.execute(status -> lockActive(userId)
                ? scheduleReplaced(userId, now, entityManager.createNativeQuery("""
                        WITH before AS (
                            SELECT user_id,photo_key
                            FROM user_profiles
                            WHERE user_id=:userId
                              AND photo_upload_key=:objectKey
                            FOR UPDATE
                        ), changed AS (
                            UPDATE user_profiles
                            SET photo_key=:objectKey,photo_upload_key=NULL,photo_upload_mime_type=NULL,
                                photo_upload_size_bytes=NULL,photo_upload_expires_at=NULL,updated_at=now()
                            FROM before
                            WHERE user_profiles.user_id=before.user_id
                            RETURNING before.photo_key AS replaced
                        )
                        SELECT replaced FROM changed
                        """, Tuple.class)
                        .setParameter("userId", userId)
                        .setParameter("objectKey", objectKey))
                : null);
    }

    @Override
    public List<UUID> clearPhoto(UUID userId, Instant now) {
        return transaction.execute(status -> lockActive(userId)
                ? scheduleReplaced(userId, now, entityManager.createNativeQuery("""
                        WITH before AS (
                            SELECT user_id,photo_key
                            FROM user_profiles
                            WHERE user_id=:userId
                              AND photo_key IS NOT NULL
                            FOR UPDATE
                        ), changed AS (
                            UPDATE user_profiles
                            SET photo_key=NULL,updated_at=now()
                            FROM before
                            WHERE user_profiles.user_id=before.user_id
                            RETURNING before.photo_key AS replaced
                        )
                        SELECT replaced FROM changed
                        """, Tuple.class)
                        .setParameter("userId", userId))
                : null);
    }

    @Override
    public void discardAbandonedPhotoUploads(Instant expiredBefore, Instant now) {
        List<UUID> owners = entityManager.createQuery("""
                        select p.userId from UserProfileEntity p
                        where p.photoUploadKey is not null and p.photoUploadExpiresAt <= :before
                        """, UUID.class)
                .setParameter("before", expiredBefore)
                .getResultList();
        for (UUID owner : owners) {
            transaction.executeWithoutResult(status -> discardAbandonedPhotoUpload(owner, expiredBefore, now));
        }
    }

    /** 올리기 시작·끝·탈퇴가 모두 같은 {@code users} 행을 먼저 잡으므로, 잡은 뒤에 읽은 키는 비울 때까지 바뀌지 않는다. */
    private void discardAbandonedPhotoUpload(UUID userId, Instant expiredBefore, Instant now) {
        if (!lockActive(userId)) {
            return;
        }
        List<String> abandoned = entityManager.createQuery("""
                        select p.photoUploadKey from UserProfileEntity p
                        where p.userId = :userId and p.photoUploadKey is not null and p.photoUploadExpiresAt <= :before
                        """, String.class)
                .setParameter("userId", userId)
                .setParameter("before", expiredBefore)
                .getResultList();
        if (abandoned.isEmpty()) {
            return;
        }
        entityManager.createQuery("""
                        update UserProfileEntity p
                        set p.photoUploadKey = null, p.photoUploadMimeType = null, p.photoUploadSizeBytes = null,
                            p.photoUploadExpiresAt = null
                        where p.userId = :userId
                        """)
                .setParameter("userId", userId)
                .executeUpdate();
        cleanups.schedule(userId, abandoned, now, now);
    }

    /** 확정할 때 주소의 시한을 비우므로, 방금 받은 주소로 보고 그 수명만큼 뒤에 한 번 더 지운다. */
    private List<UUID> scheduleReplaced(UUID userId, Instant now, jakarta.persistence.Query query) {
        List<Tuple> rows = list(query);
        String replaced = rows.isEmpty() ? null : rows.getFirst().get("replaced", String.class);
        return replaced == null
                ? List.of()
                : cleanups.scheduleTwice(userId, List.of(replaced), now, now.plus(ProfileService.PHOTO_UPLOAD_TTL));
    }

    private static Account account(Tuple row) {
        return new Account(
                row.get("id", UUID.class),
                row.get("email", String.class),
                status(row.get("status", String.class)),
                row.get("guest", Boolean.class) ? "guest" : "member",
                row.get("profile_user_id", UUID.class) == null ? null : profile(row));
    }

    private static Profile profile(Tuple row) {
        String directions = row.get("directions", String.class);
        Date birthDate = row.get("birth_date", Date.class);
        return new Profile(
                row.get("name", String.class),
                known(ProfileGender.class, row.get("gender", String.class)),
                birthDate == null ? null : birthDate.toLocalDate(),
                directions == null
                        ? List.of()
                        : Arrays.stream(directions.split(","))
                                .map(direction -> known(ActingDirection.class, direction))
                                .toList(),
                known(ActingExperience.class, row.get("experience", String.class)),
                known(ActingGoal.class, row.get("goal", String.class)),
                row.get("photo_key", String.class),
                row.get("bio", String.class));
    }
}
