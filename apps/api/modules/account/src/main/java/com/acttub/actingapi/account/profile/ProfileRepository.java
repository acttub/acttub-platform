package com.acttub.actingapi.account.profile;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.integration.storage.StoredPhotos;
import com.acttub.actingapi.platform.schema.ActingDirection;
import com.acttub.actingapi.platform.schema.ActingExperience;
import com.acttub.actingapi.platform.schema.ActingGoal;
import com.acttub.actingapi.platform.schema.PgEnum;
import com.acttub.actingapi.platform.schema.ProfileGender;
import com.acttub.actingapi.platform.schema.UserStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 조회는 계정과 프로필을 함께 읽는다. 잠금을 잡고 여러 문장을 쓰는 일은 {@link ProfileEdits}가 맡는다. */
interface ProfileRepository extends Repository<UserProfileEntity, UUID>, StoredPhotos {

    /** 신원이 하나 이상이고 모두 guest일 때만 게스트다. 프로필을 만들기 전에도 계정은 읽는다. */
    @NativeQuery("""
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
            """)
    List<Tuple> accountRows(Collection<UUID> userIds);

    default Account find(UUID userId) {
        return findAll(List.of(userId)).stream().findFirst().orElse(null);
    }

    default List<Account> findAll(Collection<UUID> userIds) {
        return accountRows(userIds).stream().map(ProfileRepository::account).toList();
    }

    @Query("""
            select p.name as name, p.gender as gender, p.birthDate as birthDate, p.experience as experience,
                   p.goal as goal, d.direction as direction
            from UserProfileEntity p
            left join UserProfileDirectionEntity d on d.userId = p.userId
            where p.userId = :userId
            """)
    List<Tuple> requiredFields(UUID userId);

    /** 요청마다 필요한 칸만 읽고 필수 여부는 {@link Profile#complete}가 판정한다. */
    default boolean profileComplete(UUID userId) {
        List<Tuple> rows = requiredFields(userId);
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

    /** 계정이 없으면 0행이다. 가입을 끝낸 클라이언트 버전은 처음 한 번만 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO user_profiles(user_id,name,gender,birth_date,experience,goal,bio,signup_client)
            SELECT id,:name,:gender,:birthDate,:experience,:goal,CAST(:bio AS text),CAST(:signupClient AS text)
            FROM users
            WHERE id=:userId
            ON CONFLICT (user_id) DO UPDATE
            SET name=EXCLUDED.name,gender=EXCLUDED.gender,birth_date=EXCLUDED.birth_date,
                experience=EXCLUDED.experience,goal=EXCLUDED.goal,bio=EXCLUDED.bio,
                signup_client=COALESCE(user_profiles.signup_client,EXCLUDED.signup_client),
                updated_at=now()
            """, nativeQuery = true)
    int saveProfile(UUID userId, String name, String gender, Date birthDate, String experience, String goal,
            String bio, String signupClient);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from UserProfileDirectionEntity d where d.userId = :userId")
    void deleteDirections(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into UserProfileDirectionEntity (id, userId, direction)
            values (:id, :userId, :direction)
            """)
    void addDirection(UUID id, UUID userId, ActingDirection direction);

    @Query("""
            select new com.acttub.actingapi.account.profile.NotificationSettings(
                    p.notifyAnalysisDone, p.notifyChallenge, p.notifyEveningReminder)
            from UserProfileEntity p where p.userId = :userId
            """)
    NotificationSettings notificationSettings(UUID userId);

    /** 변경 결과를 같은 문장에서 읽어야 푸시 토큰을 지울지 판정할 때 틈이 없다. */
    @NativeQuery("""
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
            """)
    NotificationSettings updateNotificationSettings(
            UUID userId, Boolean analysisDone, Boolean challenge, Boolean eveningReminder);

    record PhotoUpload(String objectKey, String mimeType, long sizeBytes, Instant expiresAt) {
    }

    @Query("""
            select new com.acttub.actingapi.account.profile.ProfileRepository$PhotoUpload(
                    p.photoUploadKey, p.photoUploadMimeType, p.photoUploadSizeBytes, p.photoUploadExpiresAt)
            from UserProfileEntity p
            where p.userId = :userId and p.photoUploadKey is not null
            """)
    PhotoUpload pendingPhotoUpload(UUID userId);

    @Override
    @Query("select p.photoKey from UserProfileEntity p where p.photoKey is not null order by p.userId")
    List<String> photoKeys();

    /** 업로드 자리를 바꾸면서 이전 파일 키와 시한까지 받아야 지울 파일을 잃지 않는다. */
    @NativeQuery("""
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
            """)
    List<Tuple> beginPhotoUpload(UUID userId, String objectKey, String mimeType, long sizeBytes, OffsetDateTime expiresAt);

    /** 두 완료가 겹쳐도 같은 옛 키를 두 번 받지 않도록 잠금과 변경을 한 문장에서 한다. */
    @NativeQuery("""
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
            """)
    String completePhotoUpload(UUID userId, String objectKey);

    @NativeQuery("""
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
            """)
    String clearPhoto(UUID userId);

    @Query("""
            select p.userId from UserProfileEntity p
            where p.photoUploadKey is not null and p.photoUploadExpiresAt <= :before
            """)
    List<UUID> expiredUploadOwners(Instant before);

    @Query("""
            select p.photoUploadKey from UserProfileEntity p
            where p.userId = :userId and p.photoUploadKey is not null and p.photoUploadExpiresAt <= :before
            """)
    List<String> expiredKeys(UUID userId, Instant before);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserProfileEntity p
            set p.photoUploadKey = null, p.photoUploadMimeType = null, p.photoUploadSizeBytes = null,
                p.photoUploadExpiresAt = null
            where p.userId = :userId
            """)
    void discardUpload(UUID userId);

    record BeforeErasure(LocalDate birthDate, String photoKey, String photoUploadKey) {
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select new com.acttub.actingapi.account.profile.ProfileRepository$BeforeErasure(
                    p.birthDate, p.photoKey, p.photoUploadKey)
            from UserProfileEntity p where p.userId = :userId
            """)
    BeforeErasure lockForErasure(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserProfileEntity p
            set p.name = null, p.photoKey = null, p.bio = null, p.birthDate = null,
                p.ageBand = coalesce(cast(:ageBand as Integer), p.ageBand),
                p.photoUploadKey = null, p.photoUploadMimeType = null,
                p.photoUploadSizeBytes = null, p.photoUploadExpiresAt = null,
                p.notifyAnalysisDone = false, p.notifyChallenge = false, p.notifyEveningReminder = false,
                p.updatedAt = instant
            where p.userId = :userId
            """)
    void blur(UUID userId, Integer ageBand);

    /** DB에 먼저 새 어휘가 들어와도 모르는 값은 응답에 그대로 내보내지 않는다. */
    private static <E extends Enum<E> & PgEnum> String known(Class<E> vocabulary, String raw) {
        return raw == null ? null : Enum.valueOf(vocabulary, raw.toUpperCase(Locale.ROOT)).dbValue();
    }

    private static Account account(Tuple row) {
        return new Account(
                row.get("id", UUID.class),
                row.get("email", String.class),
                UserStatus.valueOf(row.get("status", String.class).toUpperCase(Locale.ROOT)).dbValue(),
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
