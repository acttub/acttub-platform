package com.acttub.actingapi.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 메모리 객체 저장소. 객체는 키와 크기만 남고, 내용은 {@link #put(String, byte[])} 으로 넣었을 때만 남는다. 기기가 서명 주소로 올린 객체는
 * 테스트가 {@code put} 으로 만든다.
 *
 * <p>컨텍스트에 하나라 설정이 같은 테스트 클래스끼리 같이 쓴다. {@code @BeforeEach} 에서 {@link #clear()} 한다.
 */
public final class FakeObjectStorage implements ObjectStorage {
    /** 기기가 올렸다고 칠 때 {@link #put(String...)} 이 적는 크기. */
    public static final long PUT_SIZE = 100L;

    /** 객체 키 → 크기. */
    public final Map<String, Long> objects = new ConcurrentHashMap<>();
    /** 서버가 직접 올린 객체의 형식. */
    public final Map<String, String> contentTypes = new ConcurrentHashMap<>();
    /** 객체 키 → 검증값. 없으면 키에서 만든다. 같은 키에 다른 파일이 올라온 것을 흉내 낼 때 넣는다. */
    public final Map<String, String> etags = new ConcurrentHashMap<>();
    /** 그림 자료가 비었지만 JPEG 로 읽히는 가장 짧은 사진. */
    private static final byte[] EMPTY_JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xDA, 0, 2, (byte) 0xFF, (byte) 0xD9};

    /** 트랙이 없지만 MP4 로 읽히는 가장 짧은 영상. 뒤는 모두 그림 자료다. */
    private static final byte[] EMPTY_MP4 =
            "\0\0\0\u0010ftypisom\0\0\0\0\0\0\0\u0008moov\0\0\0\0mdat".getBytes(StandardCharsets.ISO_8859_1);

    /** 객체 키 → 파일의 앞부분. 없으면 사진 이름에는 빈 JPEG, 나머지에는 빈 MP4 다. */
    public final Map<String, byte[]> heads = new ConcurrentHashMap<>();
    /** 지우기를 거절할 키. */
    public final Set<String> failing = ConcurrentHashMap.newKeySet();
    /** 내려받기를 거절할 키. */
    public final Set<String> unreadable = ConcurrentHashMap.newKeySet();
    /** 내려받은 키. 받은 차례대로 쌓인다. */
    public final List<String> downloaded = new CopyOnWriteArrayList<>();
    /** 올리기 주소를 받은 키. */
    public final List<String> presigned = new CopyOnWriteArrayList<>();
    /** 저장소 안 복사가 끝난 직후에 새 키로 부른다. 겹친 마무리의 순서를 맞추거나 응답을 잃은 것을 흉내 낸다. */
    public volatile Consumer<String> afterCopy;
    /** 마지막으로 내준 올리기 주소가 묶은 조건. */
    public volatile UploadTerms lastTerms;
    /** 올리기 직전에 부른다. 겹친 올리기의 순서를 맞출 때만 쓴다. */
    public volatile Consumer<String> beforeUpload;
    private final Map<String, byte[]> contents = new ConcurrentHashMap<>();

    public record UploadTerms(String mimeType, long sizeBytes, int expiresInSeconds) {
    }

    public void clear() {
        objects.clear();
        contentTypes.clear();
        etags.clear();
        heads.clear();
        contents.clear();
        failing.clear();
        unreadable.clear();
        downloaded.clear();
        presigned.clear();
        lastTerms = null;
        beforeUpload = null;
        afterCopy = null;
    }

    public void put(String objectKey, long sizeBytes) {
        objects.put(objectKey, sizeBytes);
    }

    /** 내려받으면 이 내용이 온다. */
    public void put(String objectKey, byte[] content) {
        objects.put(objectKey, (long) content.length);
        contents.put(objectKey, content);
    }

    public void put(String... objectKeys) {
        for (String objectKey : objectKeys) {
            objects.put(objectKey, PUT_SIZE);
        }
    }

    @Override
    public String presignUpload(String objectKey, String mimeType, long sizeBytes, int expiresInSeconds) {
        presigned.add(objectKey);
        lastTerms = new UploadTerms(mimeType, sizeBytes, expiresInSeconds);
        return "https://storage.test/put/" + objectKey;
    }

    @Override
    public String presignPlayback(String objectKey, int expiresInSeconds) {
        return "https://storage.test/get/" + objectKey;
    }

    @Override
    public StoredObjectMetadata head(String objectKey) {
        Long size = objects.get(objectKey);
        return size == null ? null : metadata(objectKey, size);
    }

    @Override
    public byte[] read(String objectKey, long offset, int length) {
        byte[] unset = objectKey.matches(".*\\.(jpg|png|webp|heic)") ? EMPTY_JPEG : EMPTY_MP4;
        byte[] content = contents.getOrDefault(objectKey, heads.getOrDefault(objectKey, unset));
        int from = (int) Math.min(offset, content.length);
        return Arrays.copyOfRange(content, from, (int) Math.min(content.length, (long) from + length));
    }

    @Override
    public void upload(String objectKey, String mimeType, byte[] content) {
        objects.put(objectKey, (long) content.length);
        heads.put(objectKey, content);
        contentTypes.put(objectKey, mimeType);
    }

    @Override
    public StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata seen, String targetKey) {
        StoredObjectMetadata source = head(sourceKey);
        if (source == null || !source.etag().equals(seen.etag())) {
            return null;
        }
        objects.put(targetKey, source.sizeBytes());
        etags.put(targetKey, source.etag());
        contentTypes.put(targetKey, source.contentType());
        byte[] content = contents.get(sourceKey);
        if (content != null) {
            contents.put(targetKey, content);
        }
        heads.put(targetKey, readHead(sourceKey, Integer.MAX_VALUE));
        Consumer<String> hook = afterCopy;
        if (hook != null) {
            hook.accept(targetKey);
        }
        return head(targetKey);
    }

    @Override
    public StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata seen, String targetKey, Edit edit) {
        byte[] content = read(sourceKey, 0, Integer.MAX_VALUE);
        edit.apply(content, 0);
        if (copy(sourceKey, seen, targetKey) == null) {
            return null;
        }
        contents.put(targetKey, content);
        etags.put(targetKey, "edited-" + Arrays.hashCode(content));
        return head(targetKey);
    }

    /** 촬영 위치가 적힌 진짜 영상을 기기가 올렸다고 친다. */
    public byte[] putVideo(String objectKey) {
        try (var file = FakeObjectStorage.class.getResourceAsStream("/video/phone.mov")) {
            byte[] video = file.readAllBytes();
            put(objectKey, video);
            return video;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** 촬영 위치와 기기가 적힌 진짜 사진을 기기가 올렸다고 친다. */
    public byte[] putPhoto(String objectKey, String format) {
        try (var file = FakeObjectStorage.class.getResourceAsStream("/photo/photo." + format)) {
            byte[] photo = file.readAllBytes();
            objects.put(objectKey, (long) photo.length);
            heads.put(objectKey, photo);
            return photo;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** 내용을 넣지 않은 객체는 받은 파일에 키만 적는다. */
    @Override
    public StoredObjectMetadata downloadToPath(String objectKey, Path destination) {
        if (unreadable.contains(objectKey)) {
            throw new IllegalStateException("storage refused the download");
        }
        Long size = objects.get(objectKey);
        if (size == null) {
            throw new IllegalStateException("no such object");
        }
        downloaded.add(objectKey);
        try {
            Files.write(destination, contents.getOrDefault(objectKey, objectKey.getBytes(StandardCharsets.UTF_8)));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return metadata(objectKey, size);
    }

    @Override
    public void upload(String objectKey, String mimeType, Path source) {
        Consumer<String> hook = beforeUpload;
        if (hook != null) {
            hook.accept(objectKey);
        }
        try {
            objects.put(objectKey, Files.size(source));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        contentTypes.put(objectKey, mimeType);
    }

    @Override
    public void delete(String objectKey) {
        if (failing.contains(objectKey)) {
            throw new IllegalStateException("storage refused the delete");
        }
        objects.remove(objectKey);
        contents.remove(objectKey);
        contentTypes.remove(objectKey);
        etags.remove(objectKey);
    }

    private StoredObjectMetadata metadata(String objectKey, long size) {
        return new StoredObjectMetadata(
                size,
                contentTypes.getOrDefault(objectKey, "application/octet-stream"),
                etags.getOrDefault(objectKey, "etag-" + objectKey.hashCode()));
    }

    /** {@code @Import(FakeObjectStorage.Fixture.class)} 로 객체 저장소를 이 가짜로 바꾼다. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Fixture {
        @Bean
        @Primary
        FakeObjectStorage fakeObjectStorage() {
            return new FakeObjectStorage();
        }

        /** 정리 장부의 첫 시도를 그 자리에서 한다. 응답을 받자마자 객체가 지워졌는지 볼 수 있다. */
        @Bean
        @Primary
        @Qualifier("cleanupBackground")
        Executor inlineCleanup() {
            return Runnable::run;
        }
    }
}
