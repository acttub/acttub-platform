package com.acttub.actingapi.library.video.app;

import java.nio.file.Path;

/**
 * video 가 오브젝트 스토리지에 요구하는 것 (ADR-017). 기기가 직접 올리고 직접 받아 간다 — 서버는 주소만
 * 내주고 무엇이 올라왔는지 확인한다. 서버가 직접 받고 올리는 것은 포스터 하나다(영상을 받아 한 장면을 뽑아 올린다).
 */
public interface VideoStorage {

    /** 설정이 없으면 503 {@code storage_not_configured} 를 던진다. */
    void requireConfigured();

    /** 기기가 PUT 할 주소. */
    String presignUpload(String objectKey, String contentType, long byteSize, int expiresInSeconds);

    /** 재생용 GET 주소. 스토리지가 없으면 {@code null}. */
    String presignPlayback(String objectKey, int expiresInSeconds);

    /** 올라온 객체. 크기·검증값과 앞부분을 한 번에 읽는다. 없으면 {@code null}. */
    Uploaded open(String objectKey);

    /**
     * 저장소 안에서 새 키로 복사하며 촬영 위치와 기기 정보를 뺀다. 원본이 {@code source} 를 본 때 그대로가 아니거나 영상으로 읽히지 않으면
     * {@code null} 이다.
     */
    Stored copy(String sourceKey, Uploaded source, String targetKey);

    /** 스토리지가 있는가. 없는 기동(로컬·일부 테스트)에서 포스터 워커는 아무것도 집지 않는다. */
    boolean configured();

    /** 객체를 {@code destination} 에 받는다. 이미 있는 파일은 덮어쓴다. */
    void download(String objectKey, Path destination);

    /** 서버가 만든 파일을 올린다. 같은 키에 다시 올리면 덮어쓴다. */
    void upload(String objectKey, String contentType, Path source);

    record Stored(long byteSize, String etag) {
    }

    /** @param start 앞부분. 영상인지 보고, 복사할 때 촬영 정보를 찾는 데 다시 쓴다 */
    record Uploaded(Stored stored, String contentType, byte[] start) {
    }
}
