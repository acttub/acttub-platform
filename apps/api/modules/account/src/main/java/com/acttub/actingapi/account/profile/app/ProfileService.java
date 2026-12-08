package com.acttub.actingapi.account.profile.app;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.PendingConsentDocuments;
import com.acttub.actingapi.account.profile.domain.Account;
import com.acttub.actingapi.account.profile.domain.AirbridgeDevice;
import com.acttub.actingapi.account.profile.domain.DiscoveryAnswer;
import com.acttub.actingapi.account.profile.domain.KoreanAge;
import com.acttub.actingapi.account.profile.domain.NotificationSettings;
import com.acttub.actingapi.account.profile.domain.Profile;
import com.acttub.actingapi.account.profile.domain.ProfileLabels;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;
import com.acttub.actingapi.integration.airbridge.AirbridgeAttributionClient;
import com.acttub.actingapi.integration.storage.PhotoUploadType;
import com.acttub.actingapi.platform.security.ProfileGate;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 내 계정 조회, 프로필 저장, 프로필 사진, 탈퇴의 규칙.
 *
 * <p>값의 형태를 따지는 일(이름 길이, 값 목록, 날짜 모양)은 요청을 받는 자리(web)가 하고 422 배열로
 * 답한다. 여기서 거절하는 것은 <b>규칙</b>이고 422 의 본문은 사유 코드 하나다.
 */
@Service
public class ProfileService implements ProfileGate {

    /** 만 나이와 "미래 날짜"를 세는 날짜 기준. 폰의 시간대와 무관하다. */
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 서명 주소와 대기 중인 올리기의 수명. 둘이 같은 값이어야 주소가 살아 있는 동안만 확정된다. */
    static final Duration PHOTO_UPLOAD_TTL = Duration.ofMinutes(30);

    private static final int PHOTO_VIEW_SECONDS = 60 * 60;

    private final ProfileRepository profiles;
    private final ProfilePhotoStorage photos;
    private final AccountCleanupLedger cleanup;
    private final Clock clock;
    private final AirbridgeAttributionClient airbridge;
    private final PendingConsentDocuments consents;
    private final String airbridgeDeviceMinPrivacyVersion;

    public ProfileService(
            ProfileRepository profiles,
            ProfilePhotoStorage photos,
            AccountCleanupLedger cleanup,
            Clock clock,
            AirbridgeAttributionClient airbridge,
            PendingConsentDocuments consents,
            @Value("${AIRBRIDGE_DEVICE_MIN_PRIVACY_VERSION:v9}") String airbridgeDeviceMinPrivacyVersion) {
        this.airbridge = airbridge;
        this.consents = consents;
        this.airbridgeDeviceMinPrivacyVersion = airbridgeDeviceMinPrivacyVersion;
        this.profiles = profiles;
        this.photos = photos;
        this.cleanup = cleanup;
        this.clock = clock;
    }

    public AccountView find(UUID userId) {
        return view(require(profiles.find(userId)));
    }

    /**
     * 남의 공개 정보. 1:1 메시지가 읽는다. 공개하는 것은 이름과 사진뿐이고, 계정 상태(활성·회원)는 보낼 수 있는지 가르는 데만
     * 쓴다. 계정이 없으면 {@code null} 이다.
     */
    public PublicPerson publicPersonOf(UUID userId) {
        Account account = profiles.find(userId);
        if (account == null) {
            return null;
        }
        return new PublicPerson(
                account.profile() == null ? null : account.profile().name(),
                view(account).photoUrl(),
                "active".equals(account.status()),
                "member".equals(account.accountType()));
    }

    @Override
    public boolean completeFor(UUID userId) {
        Account account = profiles.find(userId);
        return account != null && account.profileComplete();
    }

    /**
     * 코치와 노트가 읽는 것 — 필수 여섯 항목을 다 채운 프로필과 <b>지금의</b> 만 나이. 프로필이 없거나
     * (게스트) 하나라도 비어 있으면 {@code null} 이다. 만 나이는 읽을 때마다 한국 시간의 오늘로 센다.
     */
    public CompleteProfile completeProfileOf(UUID userId) {
        Account account = profiles.find(userId);
        if (account == null || !account.profileComplete()) {
            return null;
        }
        return new CompleteProfile(
                account.profile(), KoreanAge.on(account.profile().birthDate(), today()));
    }

    /**
     * 코치와 노트가 모델에 넘기는 프로필. {@link #completeProfileOf} 와 같은 것을 표시말로 바꾸고 생년월일 대신 만 나이만 낸다.
     * 프로필이 없거나 하나라도 비어 있으면 {@code null} 이다.
     */
    public LabeledProfile labeledProfileOf(UUID userId) {
        CompleteProfile complete = completeProfileOf(userId);
        if (complete == null) {
            return null;
        }
        Profile profile = complete.profile();
        return new LabeledProfile(
                profile.name(),
                ProfileLabels.gender(profile.gender()),
                complete.age(),
                ProfileLabels.directions(profile.directions()),
                ProfileLabels.experience(profile.experience()),
                ProfileLabels.goal(profile.goal()));
    }

    /** 한국 시간의 오늘. 만 나이와 생년월일 검사가 같은 날짜를 본다. */
    public LocalDate today() {
        return LocalDate.now(clock.withZone(SEOUL));
    }

    /**
     * 여섯 항목을 한 번에 저장한다. 가입 게이트의 입력 화면과 설정의 수정이 같은 길을 쓴다.
     *
     * <p>만 14세 미만이면 저장하지 않는다. 어느 자리에서 왔는지는 경로가 아니라 <b>저장 전에
     * 프로필이 완성돼 있었는가</b>로 가른다 — 완성돼 있었으면 설정에서 고치던 것이라 거절만 하고
     * ({@code under_14}), 아니면 가입 중이라 계정을 닫는다({@code under_14_account_closed}).
     *
     * <p>{@code signupClient} 는 가입을 끝낸 클라이언트 판이다. 프로필이 이미 완성돼 있었으면(설정의 수정) 남기지 않는다.
     */
    public AccountView saveProfile(UUID userId, Profile submitted, String signupClient) {
        InputCharset.require(submitted.name(), submitted.bio(), submitted.goal());
        Account before = require(profiles.find(userId));
        if (KoreanAge.underMinimum(submitted.birthDate(), today())) {
            if (before.profileComplete()) {
                throw new ApiException(422, "under_14");
            }
            // 탈퇴와 같은 순서로 닫아 제공자 해제(애플 토큰 폐기)와 객체 삭제를 정리 장부에 올리고, 끝에 계정 행을
            // 지운다(SOMA-1166). 장부의 일은 탈퇴와 같이 트랜잭션 밖에서 시도한다.
            List<UUID> cleanups = profiles.closeUnderage(userId, clock.instant(), today());
            if (cleanups != null) {
                cleanup.attempt(cleanups);
            }
            throw new ApiException(422, "under_14_account_closed");
        }
        Profile kept = before.profile();
        String client = before.profileComplete() ? null : signupClient;
        Account saved = profiles.saveProfile(userId, new Profile(
                submitted.name(),
                submitted.gender(),
                submitted.birthDate(),
                submitted.directions(),
                submitted.experience(),
                submitted.goal(),
                kept == null ? null : kept.photoKey(),
                submitted.bio()), client);
        if (saved == null) {
            throw refused(userId);
        }
        return view(saved);
    }

    public NotificationSettings notificationSettings(UUID userId) {
        NotificationSettings settings = profiles.notificationSettings(userId);
        if (settings == null) {
            throw userNotFound();
        }
        return settings;
    }

    /**
     * 보낸 토글만 바꾸고 <b>셋 전체</b>를 돌려준다 — 앱이 응답으로 화면과 캐시를 덮는다. 서버 푸시 둘이 다
     * 꺼지면 그 회원의 푸시 토큰을 전부 지운다. 하나를 다시 켜면 앱이 이 폰의 토큰을 다시 등록한다.
     */
    public NotificationSettings updateNotificationSettings(
            UUID userId, Boolean analysisDone, Boolean challenge, Boolean eveningReminder) {
        NotificationSettings settings =
                profiles.updateNotificationSettings(userId, analysisDone, challenge, eveningReminder);
        if (settings == null) {
            throw refused(userId);
        }
        return settings;
    }

    /**
     * 가입 계정의 유입 광고를 적는다(SOMA-588). 처음 온 값만 남고 다시 와도 204 다 — 앱이 재시도해도 안전하다.
     * 적을 수 없는 계정(없음·탈퇴)은 다른 회원 자료 쓰기와 같이 거절한다.
     */
    public void recordSignupAttribution(UUID userId, SignupAttribution attribution, String recordedVia) {
        if (!profiles.recordSignupAttribution(userId, attribution, recordedVia)) {
            throw refused(userId);
        }
    }

    /**
     * 앱이 SDK 콜백으로 귀속을 못 보낼 때를 대비해 Airbridge 기기 ID 를 잠깐 둔다(SOMA-643). 서버가 Airbridge 에서 귀속을
     * 가져오는 기능이 꺼져 있으면(API 토큰 없음) 기기 ID 를 받아 두지 않고 204 로 끝낸다. 적을 수 없는 계정은 거절한다.
     */
    public void recordAirbridgeDevice(UUID userId, String platform, String deviceUuid) {
        if (!airbridge.enabled() || !deviceConsentPublished()) {
            return;
        }
        if (!profiles.recordAirbridgeDevice(userId, platform, deviceUuid)) {
            throw refused(userId);
        }
    }

    /**
     * 기기 ID 를 받는다는 내용이 담긴 개인정보 수집·이용 동의 판이 현재 판인가. 현재 판은 동의 기능이 정한 것(종류별 가장 최근
     * 공개)을 그대로 쓴다. 이 판이 공개되기 전에는 게이트를 통과한 회원도 그 내용에 동의한 적이 없다.
     */
    private boolean deviceConsentPublished() {
        return consents.currentDocuments().stream()
                .filter(document -> "privacy".equals(document.type()))
                .anyMatch(document -> AirbridgeDevice.privacyVersionAtLeast(
                        document.version(), airbridgeDeviceMinPrivacyVersion));
    }

    /**
     * 가입 직후 답한 "처음 어디서 알게 됐어요?"를 적는다(SOMA-649). 처음 답만 남고 다시 와도 204 다.
     * 적을 수 없는 계정(없음·탈퇴)은 유입 광고 기록과 같이 거절한다.
     */
    public void recordDiscoveryAnswer(UUID userId, DiscoveryAnswer answer) {
        InputCharset.require(answer.otherText());
        if (!profiles.recordDiscoveryAnswer(userId, answer)) {
            throw refused(userId);
        }
    }

    /**
     * 탈퇴. 파기와 상태 전환은 한 트랜잭션이고, 객체 삭제와 제공자 해제는 그 <b>뒤에</b> 시도한다 —
     * 바깥 호출이 실패해도 탈퇴는 끝났고, 실패한 것은 장부가 다시 시도한다 — 제공자 해제는 7일까지, 객체 삭제는 성공할 때까지 ({@link AccountCleanupLedger}).
     *
     * <p>이미 탈퇴한 계정이 다시 와도 같은 결과다. 최초 탈퇴 시각을 돌려주고 파기만 다시 돈다 —
     * 탈퇴 도중 앱이 죽어 다시 누른 경우를 위해서다.
     *
     * @return 최초 탈퇴 시각
     */
    public Instant withdraw(UUID userId) {
        ProfileRepository.Withdrawn withdrawn = profiles.withdraw(userId, clock.instant(), today());
        if (withdrawn == null) {
            throw userNotFound();
        }
        cleanup.attempt(withdrawn.cleanupOperationIds());
        return withdrawn.deactivatedAt();
    }

    /**
     * 사진을 올릴 자리를 내준다. 거르는 순서가 응답을 가른다 — 이미지가 아니면 415 가 크기 검사보다
     * 먼저 나온다(영상 올리기와 같다).
     */
    public NewPhotoUpload beginPhotoUpload(UUID userId, String rawContentType, BigInteger sizeBytes) {
        String contentType = PhotoUploadType.accepted(rawContentType);
        if (contentType == null) {
            throw new ApiException(415, "unsupported_media_type");
        }
        if (sizeBytes.compareTo(BigInteger.valueOf(PhotoUploadType.MAX_BYTES)) > 0) {
            throw new ApiException(413, "upload_too_large");
        }
        photos.requireConfigured();
        long size = sizeBytes.longValueExact();
        Instant expiresAt = clock.instant().plus(PHOTO_UPLOAD_TTL);
        String objectKey = "users/" + userId + "/profile/"
                + UUID.randomUUID().toString().replace("-", "")
                + PhotoUploadType.objectSuffix(contentType);
        String uploadUrl = photos.presignUpload(
                objectKey, contentType, size, Math.toIntExact(PHOTO_UPLOAD_TTL.toSeconds()));
        if (!profiles.beginPhotoUpload(
                userId, new ProfileRepository.PhotoUpload(objectKey, contentType, size, expiresAt), clock.instant())) {
            throw refused(userId);
        }
        return new NewPhotoUpload(uploadUrl, expiresAt);
    }

    /** 올라온 것을 확인하고 프로필 사진으로 바꾼다. 옛 사진 객체는 지운다. */
    public AccountView completePhotoUpload(UUID userId) {
        photos.requireConfigured();
        ProfileRepository.PhotoUpload pending = profiles.pendingPhotoUpload(userId);
        if (pending == null || !clock.instant().isBefore(pending.expiresAt())) {
            throw new ApiException(409, "upload_intent_expired");
        }
        Long stored = photos.sizeOf(pending.objectKey());
        if (stored == null) {
            throw new ApiException(409, "upload_not_found");
        }
        if (stored != pending.sizeBytes()) {
            throw new ApiException(409, "upload_size_mismatch");
        }
        List<UUID> replaced = profiles.completePhotoUpload(userId, pending.objectKey(), clock.instant());
        if (replaced == null) {
            throw refused(userId);
        }
        // 옛 객체의 삭제는 이미 장부에 있다. 여기서 실패해도 요청은 끝나고 장부가 다시 시도한다.
        cleanup.attempt(replaced);
        return find(userId);
    }

    /** 사진이 없어도 같은 결과다. */
    public void deletePhoto(UUID userId) {
        List<UUID> removed = profiles.clearPhoto(userId, clock.instant());
        if (removed == null) {
            throw refused(userId);
        }
        cleanup.attempt(removed);
    }

    private AccountView view(Account account) {
        Profile profile = account.profile();
        if (profile == null) {
            return new AccountView(account, null, null);
        }
        return new AccountView(
                account,
                profile.birthDate() == null ? null : KoreanAge.on(profile.birthDate(), today()),
                profile.photoKey() == null ? null : photos.viewUrl(profile.photoKey(), PHOTO_VIEW_SECONDS));
    }

    private static Account require(Account account) {
        if (account == null) {
            throw userNotFound();
        }
        return account;
    }

    private static ApiException userNotFound() {
        return new ApiException(404, "user_not_found");
    }

    /**
     * 저장소가 쓰지 않은 까닭을 가른다. 게이트를 지난 뒤에 다른 기기의 탈퇴가 끝났으면 게이트가 했을 답
     * (403 {@code account_deactivated})을 그대로 준다 — 앱은 그 사유로 기기의 자료를 지운다. 쓰지 않는다는
     * 판정은 저장 트랜잭션이 이미 내렸고, 여기서는 사유만 고른다.
     */
    private ApiException refused(UUID userId) {
        Account account = profiles.find(userId);
        return account != null && "deactivated".equals(account.status())
                ? new ApiException(403, "account_deactivated")
                : userNotFound();
    }

    /**
     * 응답에 실을 모양. 만 나이와 사진 주소는 저장하지 않고 조회할 때마다 계산한다.
     *
     * @param age 생년월일이 없으면 {@code null}
     * @param photoUrl 사진이 없거나 스토리지가 설정돼 있지 않으면 {@code null}
     */
    public record AccountView(Account account, Integer age, String photoUrl) {
    }

    public record NewPhotoUpload(String uploadUrl, Instant expiresAt) {
    }

    /** 완성된 프로필과 그것을 읽은 날의 만 나이. */
    public record CompleteProfile(Profile profile, int age) {
    }

    /** 다른 도메인이 읽는 완성된 프로필. 값은 전부 표시말이다. */
    public record LabeledProfile(
            String name, String gender, int age, List<String> directions, String experience, String goal) {
    }

    /**
     * @param name 공개 이름(없으면 {@code null}). 탈퇴했으면 파기돼 {@code null} 이다
     * @param photoUrl 프로필 사진을 볼 짧은 주소. 사진이 없거나 스토리지가 없으면 {@code null}
     * @param active 계정이 활성인가(탈퇴하면 거짓)
     * @param member 게스트가 아닌 회원인가
     */
    public record PublicPerson(String name, String photoUrl, boolean active, boolean member) {
    }
}
