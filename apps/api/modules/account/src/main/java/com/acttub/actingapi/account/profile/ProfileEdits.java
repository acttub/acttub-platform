package com.acttub.actingapi.account.profile;

import java.sql.Date;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.auth.PushTokenRevocation;
import com.acttub.actingapi.account.portfolio.PortfolioPhotoStorage;
import com.acttub.actingapi.account.profile.ProfileRepository.PhotoUpload;
import com.acttub.actingapi.platform.schema.ActingDirection;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Service;

/** 계정 행을 잡은 채 프로필과 관련 표를 함께 바꾼다. 실제 파일 삭제는 커밋 뒤에 한다. */
@Service
class ProfileEdits {
    private final ProfileRepository profiles;
    private final ActiveAccountWrites active;
    private final AccountCleanupLedger cleanups;
    private final PushTokenRevocation pushTokens;

    ProfileEdits(ProfileRepository profiles, ActiveAccountWrites active, AccountCleanupLedger cleanups,
            PushTokenRevocation pushTokens) {
        this.profiles = profiles;
        this.active = active;
        this.cleanups = cleanups;
        this.pushTokens = pushTokens;
    }

    /** 프로필과 방향 목록을 한 번에 저장한다. */
    Account saveProfile(UUID userId, Profile profile, String signupClient) {
        return active.execute(userId, () -> {
            int saved = profiles.saveProfile(userId, profile.name(), profile.gender(), Date.valueOf(profile.birthDate()),
                    profile.experience(), profile.goal(), profile.bio(), signupClient);
            if (saved == 0) {
                return null;
            }
            profiles.deleteDirections(userId);
            for (String direction : profile.directions()) {
                profiles.addDirection(UUID.randomUUID(), userId, ActingDirection.valueOf(direction.toUpperCase(Locale.ROOT)));
            }
            return profiles.find(userId);
        });
    }

    NotificationSettings updateNotificationSettings(
            UUID userId, Boolean analysisDone, Boolean challenge, Boolean eveningReminder) {
        return active.execute(userId, () -> {
            NotificationSettings settings =
                    profiles.updateNotificationSettings(userId, analysisDone, challenge, eveningReminder);
            if (settings != null && settings.pushesTurnedOff()) {
                pushTokens.revokeAllOf(userId);
            }
            return settings;
        });
    }

    /** 이전 주소의 시한이 지난 뒤에만 올리다 만 파일을 지운다. */
    boolean beginPhotoUpload(UUID userId, PhotoUpload upload, Instant now) {
        return Boolean.TRUE.equals(active.execute(userId, () -> {
            List<Tuple> rows = profiles.beginPhotoUpload(userId, upload.objectKey(), upload.mimeType(),
                    upload.sizeBytes(), upload.expiresAt().atOffset(ZoneOffset.UTC));
            if (rows.isEmpty()) {
                return false;
            }
            Tuple previous = rows.getFirst();
            String abandoned = previous.get("abandoned", String.class);
            if (abandoned != null) {
                Instant expiresAt = previous.get("abandoned_expires_at", Instant.class);
                cleanups.schedule(userId, List.of(abandoned), now, expiresAt == null ? now : expiresAt);
            }
            return true;
        }));
    }

    List<UUID> completePhotoUpload(UUID userId, String objectKey, Instant now) {
        return active.execute(userId, () -> scheduleReplaced(userId, now, profiles.completePhotoUpload(userId, objectKey)));
    }

    List<UUID> clearPhoto(UUID userId, Instant now) {
        return active.execute(userId, () -> scheduleReplaced(userId, now, profiles.clearPhoto(userId)));
    }

    /** 확정할 때 주소의 시한을 비우므로 방금 받은 주소로 보고 그 수명만큼 뒤에 한 번 더 지운다. */
    private List<UUID> scheduleReplaced(UUID userId, Instant now, String replaced) {
        return replaced == null
                ? List.of()
                : cleanups.scheduleTwice(userId, List.of(replaced), now, now.plus(PortfolioPhotoStorage.UPLOAD_TTL));
    }

    /** 회원마다 따로 커밋한다. 계정 행을 잡은 뒤에도 시한이 지난 파일만 치운다. */
    void discardAbandonedPhotoUploads(Instant expiredBefore, Instant now) {
        for (UUID owner : profiles.expiredUploadOwners(expiredBefore)) {
            active.run(owner, () -> {
                List<String> abandoned = profiles.expiredKeys(owner, expiredBefore);
                if (!abandoned.isEmpty()) {
                    profiles.discardUpload(owner);
                    cleanups.schedule(owner, abandoned, now, now);
                }
            });
        }
    }
}
