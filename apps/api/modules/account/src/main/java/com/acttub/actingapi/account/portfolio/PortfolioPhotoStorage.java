package com.acttub.actingapi.account.portfolio;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.math.BigInteger;
import java.time.Duration;

import com.acttub.actingapi.integration.storage.PhotoUploadType;

/** 프로필과 포트폴리오 사진을 같은 방식으로 검사하고 저장한다. */
public interface PortfolioPhotoStorage {

    Duration UPLOAD_TTL = Duration.ofMinutes(30);
    int VIEW_SECONDS = 60 * 60;

    /** 형식과 크기를 모두 어겼으면 형식을 먼저 거절한다. */
    default String requireUpload(String rawContentType, BigInteger sizeBytes) {
        String contentType = PhotoUploadType.accepted(rawContentType);
        refuseIf(contentType == null, 415, "unsupported_media_type");
        refuseIf(sizeBytes.compareTo(BigInteger.valueOf(PhotoUploadType.MAX_BYTES)) > 0, 413, "upload_too_large");
        requireConfigured();
        return contentType;
    }

    /** 실제 크기가 맞는 사진만 위치 정보 등을 지우고 확정한다. */
    default void verifyUpload(String objectKey, String mimeType, long sizeBytes) {
        Long stored = sizeOf(objectKey);
        refuseIf(stored == null, 409, "upload_not_found");
        refuseIf(stored != sizeBytes, 409, "upload_size_mismatch");
        refuseIf(!removeMetadata(objectKey, mimeType, stored), 415, "unsupported_media_type");
    }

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

    /** 사진을 볼 주소. 스토리지가 설정돼 있지 않으면 {@code null} — 조회가 그것 때문에 막히면 안 된다. */
    String viewUrl(String objectKey, int expiresInSeconds);
}
