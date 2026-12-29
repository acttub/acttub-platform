package com.acttub.actingapi.account.profile.app;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.profile.domain.Account;
import com.acttub.actingapi.account.profile.domain.NotificationSettings;
import com.acttub.actingapi.account.profile.domain.Profile;

/**
 * profile 이 저장소에 요구하는 것.
 *
 * <p>없음을 {@code null} 로 알린다(ADR-018). 없음을 404 로 옮기는 일은 서비스가 한다.
 *
 * <p><b>회원 자료를 쓰는 연산은 활성 계정에만 쓴다.</b> 쓰는 트랜잭션이 탈퇴와 같은 {@code users} 행을 잡고
 * 상태를 다시 본다 — 게이트를 지난 뒤에 다른 기기의 탈퇴가 끝났으면 쓰지 않고 "없음"과 같은 값을 돌려준다.
 * 어느 쪽인지(없음 404 · 닫힘 403)는 서비스가 그때 다시 읽어 가른다.
 *
 * <p>계정을 닫고 파기하는 일은 {@link AccountClosure}, 가입 유입 기록은 {@link SignupAttributionRepository} 가 맡는다.
 */
public interface ProfileRepository {

    Account find(UUID userId);

    /** 필수 여섯 항목이 다 찼는가({@link Profile#complete}). 회원 게이트가 요청마다 묻는다. 프로필이 없으면 거짓이다. */
    boolean profileComplete(UUID userId);

    /** 여러 계정을 한 번에. 없는 계정은 빠지고 순서는 정해져 있지 않다. */
    List<Account> findAll(Collection<UUID> userIds);

    /**
     * 여섯 항목과 소개를 <b>한 번에</b> 저장한다. 부분 저장은 없다 — 방향도 같은 트랜잭션에서 통째로
     * 갈아 끼운다. 사진과 알림 토글은 건드리지 않는다. 없거나 계정이 활성이 아니면 {@code null}.
     * {@code signupClient} 는 프로필을 처음 완성한 클라이언트 판(V44)이고 이미 값이 있으면 바꾸지 않는다.
     * 가입 중이 아니면 {@code null} 을 넘긴다.
     */
    Account saveProfile(UUID userId, Profile profile, String signupClient);

    /** 알림 토글 셋. 프로필 행이 없으면 {@code null}. */
    NotificationSettings notificationSettings(UUID userId);

    /**
     * 보낸 토글만 바꾼다({@code null} 은 그대로 둔다). 토글 <b>셋이 다</b> 꺼지면 같은
     * 트랜잭션에서 그 회원의 푸시 토큰을 전부 지운다 — 토글은 회원 단위라 기기마다가 아니다.
     *
     * @return 바꾼 뒤의 토글 셋. 프로필 행이 없거나 계정이 활성이 아니면 {@code null}
     */
    NotificationSettings updateNotificationSettings(
            UUID userId, Boolean analysisDone, Boolean challenge, Boolean eveningReminder);

    /**
     * 새로 받은 올리기 자리를 적는다. 앞의 대기 중인 올리기는 덮어쓰되, 그 객체의 삭제를 같은 트랜잭션에서
     * 정리 장부에 올린다(그 주소의 시한 뒤에 지운다) — 덮기만 하면 올리다 만 객체의 키를 아는 곳이 없어진다.
     * 프로필 행이 없거나 계정이 활성이 아니면 {@code false}.
     */
    boolean beginPhotoUpload(UUID userId, PhotoUpload upload, Instant now);

    /** 대기 중인 올리기. 없으면 {@code null}. */
    PhotoUpload pendingPhotoUpload(UUID userId);

    /**
     * 대기 중인 올리기를 프로필 사진으로 바꾼다. 바뀌기 전 사진의 객체 삭제는 같은 트랜잭션에서 정리 장부에
     * 올린다 — 커밋 뒤에 저장소가 실패해도 키를 잃지 않는다.
     *
     * @return 장부에 올린 객체 삭제들(없었으면 빈 목록). 부르는 쪽이 트랜잭션 밖에서 시도한다. 계정이 활성이
     *         아니면 {@code null}
     */
    List<UUID> completePhotoUpload(UUID userId, String objectKey, Instant now);

    /** 사진을 뗀다. 돌려주는 값은 {@link #completePhotoUpload} 와 같다. */
    List<UUID> clearPhoto(UUID userId, Instant now);

    /**
     * 시한이 {@code expiredBefore} 이전인 올리기의 자리를 비우고 객체 삭제를 같은 트랜잭션에서 정리 장부에 올린다. 회원마다 따로
     * 커밋한다.
     */
    void discardAbandonedPhotoUploads(Instant expiredBefore, Instant now);

    record PhotoUpload(String objectKey, String mimeType, long sizeBytes, Instant expiresAt) {
    }
}
