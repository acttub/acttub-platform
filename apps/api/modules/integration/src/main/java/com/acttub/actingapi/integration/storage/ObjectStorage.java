package com.acttub.actingapi.integration.storage;

import java.nio.file.Path;

public interface ObjectStorage {
    String presignUpload(
            String objectKey,
            String mimeType,
            long sizeBytes,
            int expiresInSeconds);

    String presignPlayback(String objectKey, int expiresInSeconds);

    StoredObjectMetadata head(String objectKey);

    /** 객체의 크기·종류·지문과 앞 {@code length} 바이트. 객체가 더 짧으면 있는 만큼이고, 없거나 비었으면 {@code null} 이다. */
    default Opened open(String objectKey, int length) {
        StoredObjectMetadata metadata = head(objectKey);
        return metadata == null ? null : new Opened(metadata, read(objectKey, 0, length));
    }

    /** 함께 읽은 객체의 정보와 앞부분. */
    record Opened(StoredObjectMetadata metadata, byte[] start) {
    }

    /** 객체의 앞 {@code length} 바이트. 객체가 더 짧으면 있는 만큼이다. */
    default byte[] readHead(String objectKey, int length) {
        return read(objectKey, 0, length);
    }

    /** 객체의 {@code offset} 부터 {@code length} 바이트. 객체가 더 짧으면 있는 만큼이다. */
    default byte[] read(String objectKey, long offset, int length) {
        throw new UnsupportedOperationException("partial read is not implemented");
    }

    StoredObjectMetadata downloadToPath(String objectKey, Path destination);

    /**
     * 서버가 직접 객체를 올린다 — 리딩 녹음처럼 작아서 올릴 자리를 따로 받지 않는 파일(reading.recording).
     * 같은 키에 다시 올리면 덮어쓴다.
     */
    void upload(String objectKey, String mimeType, Path source);

    /** 작고 이미 메모리에 있는 생성 음성 객체를 직접 올린다. */
    default void upload(String objectKey, String mimeType, byte[] content) {
        throw new UnsupportedOperationException("byte array upload is not implemented");
    }

    /**
     * 저장소 안에서 새 키로 복사한다. 원본이 {@code source} 를 본 때 그대로일 때만 하고, 그 사이 바뀌었거나 없으면 {@code null} 이다.
     *
     * @return 복사된 객체
     */
    default StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata source, String targetKey) {
        throw new UnsupportedOperationException("copy is not implemented");
    }

    /**
     * 크기를 바꾸지 않고 {@code edit} 이 고치는 곳만 바꿔 복사한다. 원본이 {@code source} 를 본 때 그대로가 아니면 {@code null} 이다. 같은
     * 키를 주면 그 자리에서 고친다.
     *
     * @return 복사된 객체
     */
    default StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata source, String targetKey, Edit edit) {
        throw new UnsupportedOperationException("editing copy is not implemented");
    }

    /** 복사하면서 고칠 곳. */
    interface Edit {
        /** 객체의 {@code from} 부터 {@code to} 앞까지에 고칠 것이 있는가. */
        boolean touches(long from, long to);

        /** 객체의 {@code from} 에서 읽은 {@code bytes} 를 그 자리에서 고친다. */
        void apply(byte[] bytes, long from);
    }

    void delete(String objectKey);
}
