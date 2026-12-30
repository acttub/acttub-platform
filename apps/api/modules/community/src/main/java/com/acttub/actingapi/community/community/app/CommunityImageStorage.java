package com.acttub.actingapi.community.community.app;

/**
 * 게시판 사진이 오브젝트 스토리지에 요구하는 것. 포트폴리오 사진({@code PortfolioPhotoStorage})과 같은 모양이다.
 */
public interface CommunityImageStorage {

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

    /**
     * 객체를 새 키로 복사하고 복사본에서 촬영 정보를 지운다. 복사할 객체가 없으면 아무것도 하지 않는다.
     *
     * @return 새 키를 써도 되는가. 그사이 원본이 바뀌었으면 {@code false} — 처음부터 다시 하면 된다
     */
    boolean copyWithoutMetadata(String fromKey, String toKey);

    /** 사진을 볼 주소. 스토리지가 설정돼 있지 않으면 {@code null} — 글 조회가 그것 때문에 막히면 안 된다. */
    String viewUrl(String objectKey, int expiresInSeconds);
}
