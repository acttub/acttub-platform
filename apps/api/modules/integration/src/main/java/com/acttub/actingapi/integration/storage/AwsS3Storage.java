package com.acttub.actingapi.integration.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import com.acttub.actingapi.platform.web.NoCredentialsError;

import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * 실제 S3 경계. endpoint 가 비면 AWS 이고, presign endpoint는 global이 아니라 설정된 region에 고정한다(global 은 새 버킷에 307 을 낸다).
 * endpoint 가 있으면 그 주소의 S3 호환 저장소(Cloudflare R2 등)에 경로 방식(주소/버킷/키)으로 붙는다.
 */
public final class AwsS3Storage implements ObjectStorage, AutoCloseable {
    /** 고치며 복사할 때의 조각 크기. 저장소가 받는 가장 작은 값이라 고친 조각을 옮기는 양이 가장 적다. */
    static final int PART_BYTES = 5 * 1024 * 1024;

    /** 한 파일의 조각을 함께 옮기는 수. 여러 파일이 겹쳐도 다른 저장소 호출이 쓸 연결이 남는다. */
    private static final int COPIES = 8;

    private final String bucket;
    private final AwsCredentialsProvider credentials;
    private final S3Client client;
    private final S3Presigner presigner;
    private final PlaybackUrlSigner playbackUrls;

    public AwsS3Storage(
            String bucket,
            String regionName,
            String endpoint,
            AwsCredentialsProvider credentials) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("S3 bucket must not be empty");
        }
        Region region = Region.of(regionName);
        boolean compatible = endpoint != null && !endpoint.isBlank();
        URI endpointUri = URI.create(compatible
                ? endpoint.strip()
                : "https://s3." + region.id() + ".amazonaws.com");
        this.bucket = bucket;
        this.credentials = credentials;
        S3ClientBuilder clientBuilder = S3Client.builder()
                .region(region)
                .endpointOverride(endpointUri)
                .credentialsProvider(credentials);
        S3Presigner.Builder presignerBuilder = S3Presigner.builder()
                .region(region)
                .endpointOverride(endpointUri)
                .credentialsProvider(credentials);
        if (compatible) {
            // 버킷 이름이 호스트에 들어가지 않게 한다 — S3 호환 저장소가 모두 받는 방식이고 호스트가 하나로 고정된다.
            S3Configuration pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build();
            clientBuilder.serviceConfiguration(pathStyle);
            presignerBuilder.serviceConfiguration(pathStyle);
        }
        this.client = clientBuilder.build();
        this.presigner = presignerBuilder.build();
        this.playbackUrls = new PlaybackUrlSigner(endpointUri, bucket, region.id(), compatible);
    }

    @Override
    public String presignUpload(
            String objectKey,
            String mimeType,
            long sizeBytes,
            int expiresInSeconds) {
        resolveCredentials();
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(mimeType)
                .contentLength(sizeBytes)
                .build();
        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(expiresInSeconds))
                .putObjectRequest(request)
                .build();
        return presigner.presignPutObject(presignRequest).url().toString();
    }

    @Override
    public StoredObjectMetadata head(String objectKey) {
        resolveCredentials();
        try {
            var response = client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .build());
            return new StoredObjectMetadata(
                    response.contentLength(),
                    response.contentType(),
                    response.eTag());
        } catch (NoSuchKeyException exception) {
            return null;
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) {
                return null;
            }
            throw exception;
        }
    }

    @Override
    public String presignPlayback(String objectKey, int expiresInSeconds) {
        AwsCredentials account = resolveCredentials();
        // 잠깐 쓰는 권한(세션 토큰)은 AWS 도구에 맡긴다. 운영과 dev 는 고정 열쇠를 쓴다.
        if (!(account instanceof AwsSessionCredentials)) return playbackUrls.sign(account, objectKey, expiresInSeconds, Instant.now());
        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(Duration.ofSeconds(expiresInSeconds))
                .getObjectRequest(GetObjectRequest.builder()
                        .bucket(bucket)
                        .key(objectKey)
                        .build())
                .build();
        return presigner.presignGetObject(presignRequest).url().toString();
    }

    /** 정보와 앞부분을 나란히 묻는다. 두 답의 지문이 다르거나(그 사이 바뀌었다) 앞부분을 못 받았으면 정보를 본 뒤에 다시 읽는다. */
    @Override
    public Opened open(String objectKey, int length) {
        resolveCredentials();
        var early = CompletableFuture.supplyAsync(() -> client.getObjectAsBytes(
                request -> request.bucket(bucket).key(objectKey).range(range(0, length))), Thread::startVirtualThread);
        StoredObjectMetadata metadata = head(objectKey);
        if (metadata == null || metadata.sizeBytes() == 0) {
            return null;
        }
        ResponseBytes<GetObjectResponse> start = early.exceptionally(failure -> null).join();
        return new Opened(metadata, start != null && metadata.etag().equals(start.response().eTag())
                ? start.asByteArrayUnsafe() : read(objectKey, 0, length));
    }

    @Override
    public byte[] read(String objectKey, long offset, int length) {
        resolveCredentials();
        return client.getObjectAsBytes(GetObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .range(range(offset, offset + length))
                .build()).asByteArray();
    }

    @Override
    public StoredObjectMetadata downloadToPath(String objectKey, Path destination) {
        resolveCredentials();
        // 부르는 쪽이 createTempFile 로 자리를 잡아 두고 그 경로를 넘긴다. Path 를 받는
        // getObject 오버로드는 대상이 **이미 있으면** FileAlreadyExistsException 으로
        // 죽으므로 쓸 수 없다(동기 클라이언트에는 덮어쓰기 설정이 없다). 스트림으로 받아
        // REPLACE_EXISTING 으로 옮긴다 — boto3 의 download_file 과 같은 의미다.
        try (ResponseInputStream<GetObjectResponse> stream = client.getObject(
                GetObjectRequest.builder().bucket(bucket).key(objectKey).build())) {
            GetObjectResponse response = stream.response();
            Files.copy(stream, destination, StandardCopyOption.REPLACE_EXISTING);
            return new StoredObjectMetadata(
                    response.contentLength(), response.contentType(), response.eTag());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Override
    public void upload(String objectKey, String mimeType, Path source) {
        resolveCredentials();
        client.putObject(PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(mimeType)
                .build(), RequestBody.fromFile(source));
    }

    @Override
    public void upload(String objectKey, String mimeType, byte[] content) {
        resolveCredentials();
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(objectKey).contentType(mimeType).build(),
                RequestBody.fromBytes(content));
    }

    @Override
    public StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata source, String targetKey) {
        resolveCredentials();
        return unlessChanged(targetKey, () -> {
            client.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(bucket)
                    .sourceKey(sourceKey)
                    .copySourceIfMatch(source.etag())
                    .destinationBucket(bucket)
                    .destinationKey(targetKey)
                    .build());
            return true;
        });
    }

    @Override
    public StoredObjectMetadata copy(String sourceKey, StoredObjectMetadata source, String targetKey, Edit edit) {
        resolveCredentials();
        return unlessChanged(targetKey, () -> source.sizeBytes() > PART_BYTES
                ? copyLarge(sourceKey, source, targetKey, edit) : copySmall(sourceKey, source, targetKey, edit));
    }

    /** @param copy 사본을 만든다. 원본이 바뀌었으면 {@code false} 이고, 원본이 없거나 조건에 맞지 않으면 404·412 로 실패한다 */
    private StoredObjectMetadata unlessChanged(String targetKey, BooleanSupplier copy) {
        try {
            if (!copy.getAsBoolean()) {
                return null;
            }
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404 || exception.statusCode() == 412) {
                return null;
            }
            throw exception;
        }
        return head(targetKey);
    }

    private boolean copySmall(String sourceKey, StoredObjectMetadata source, String targetKey, Edit edit) {
        byte[] bytes = read(sourceKey, 0, (int) source.sizeBytes());
        edit.apply(bytes, 0);
        if (!unchanged(sourceKey, source.etag())) {
            return false;
        }
        upload(targetKey, source.contentType(), bytes);
        return true;
    }

    private boolean copyLarge(String sourceKey, StoredObjectMetadata source, String targetKey, Edit edit) {
        String uploadId = client.createMultipartUpload(request -> request
                .bucket(bucket).key(targetKey).contentType(source.contentType())).uploadId();
        boolean completed = false;
        try {
            List<CompletedPart> parts = copyParts(sourceKey, source.sizeBytes(), targetKey, uploadId, edit);
            // 조각 복사는 원본 조건을 받지 않는 저장소(R2)가 있어 다 옮긴 뒤에 본다.
            if (!unchanged(sourceKey, source.etag())) {
                return false;
            }
            client.completeMultipartUpload(request -> request.bucket(bucket).key(targetKey).uploadId(uploadId)
                    .multipartUpload(upload -> upload.parts(parts)));
            completed = true;
            return true;
        } finally {
            if (!completed) {
                abort(targetKey, uploadId);
            }
        }
    }

    /** 고칠 것이 없는 조각은 저장소 안에서 나란히 옮기고, 고칠 조각만 하나씩 받아 고쳐 올린다(메모리에 한 조각만 둔다). */
    private List<CompletedPart> copyParts(String sourceKey, long size, String targetKey, String uploadId, Edit edit) {
        List<CompletableFuture<CompletedPart>> parts = new ArrayList<>();
        try (ExecutorService copies = Executors.newFixedThreadPool(COPIES, Thread.ofVirtual().factory())) {
            for (long offset = 0; offset < size; offset += PART_BYTES) {
                long from = offset;
                long to = Math.min(size, from + PART_BYTES);
                int number = parts.size() + 1;
                if (edit.touches(from, to)) {
                    parts.add(new CompletableFuture<>());
                } else {
                    parts.add(CompletableFuture.supplyAsync(() -> part(number, client.uploadPartCopy(request -> request
                            .sourceBucket(bucket).sourceKey(sourceKey).copySourceRange(range(from, to))
                            .destinationBucket(bucket).destinationKey(targetKey).uploadId(uploadId).partNumber(number))
                            .copyPartResult().eTag()), copies));
                }
            }
            for (int i = 0; i < parts.size(); i++) {
                long from = i * (long) PART_BYTES;
                long to = Math.min(size, from + PART_BYTES);
                int number = i + 1;
                if (edit.touches(from, to)) {
                    byte[] bytes = read(sourceKey, from, (int) (to - from));
                    edit.apply(bytes, from);
                    parts.get(i).complete(part(number, client.uploadPart(request -> request
                            .bucket(bucket).key(targetKey).uploadId(uploadId).partNumber(number),
                            RequestBody.fromBytes(bytes)).eTag()));
                }
            }
            return parts.stream().map(CompletableFuture::join).toList();
        } catch (CompletionException failure) {
            throw failure.getCause() instanceof RuntimeException cause ? cause : failure;
        }
    }

    private static CompletedPart part(int number, String etag) {
        return CompletedPart.builder().partNumber(number).eTag(etag).build();
    }

    private boolean unchanged(String objectKey, String etag) {
        StoredObjectMetadata now = head(objectKey);
        return now != null && now.etag().equals(etag);
    }

    /** 만들다 만 조각을 치운다. 못 치워도 원래 실패를 가리지 않는다 — R2 는 7일 뒤 스스로 치운다. */
    private void abort(String objectKey, String uploadId) {
        try {
            client.abortMultipartUpload(request -> request.bucket(bucket).key(objectKey).uploadId(uploadId));
        } catch (RuntimeException ignored) {
            // 위 설명과 같다.
        }
    }

    /** {@code from} 부터 {@code to} 앞까지. */
    private static String range(long from, long to) {
        return "bytes=" + from + "-" + (to - 1);
    }

    @Override
    public void delete(String objectKey) {
        resolveCredentials();
        client.deleteObject(DeleteObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .build());
    }

    private AwsCredentials resolveCredentials() {
        try {
            return credentials.resolveCredentials();
        } catch (RuntimeException exception) {
            throw new NoCredentialsError(exception.getMessage());
        }
    }

    @Override
    public void close() {
        presigner.close();
        client.close();
    }
}
