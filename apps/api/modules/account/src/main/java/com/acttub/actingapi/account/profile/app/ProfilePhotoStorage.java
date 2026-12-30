package com.acttub.actingapi.account.profile.app;

/**
 * profile 이 오브젝트 스토리지에 요구하는 것. 사진 객체는 영상과 같은 저장소에 두되 별개다.
 *
 * <p>스토리지의 전체 표면이 아니라 이 도메인이 실제로 쓰는 것만 선언한다({@code video} 의
 * {@code VideoStorage} 와 같은 형태).
 */
public interface ProfilePhotoStorage {

    /**
     * 스토리지가 설정돼 있지 않으면 즉시 던진다.
     *
     * @throws com.acttub.actingapi.platform.web.NoCredentialsError 설정돼 있지 않을 때
     */
    void requireConfigured();

    String presignUpload(String objectKey, String mimeType, long sizeBytes, int expiresInSeconds);

    /** 올라온 것의 크기. 아직 없으면 {@code null}. */
    Long sizeOf(String objectKey);

    /** 올라온 사진에서 촬영 위치 같은 정보를 지운다. 받는 형식의 사진으로 읽히지 않으면 {@code false}. */
    boolean removeMetadata(String objectKey, String mimeType, long sizeBytes);

    /** 사진을 볼 주소. 스토리지가 설정돼 있지 않으면 {@code null} — 내 계정 조회가 그것 때문에 막히면 안 된다. */
    String viewUrl(String objectKey, int expiresInSeconds);
}
