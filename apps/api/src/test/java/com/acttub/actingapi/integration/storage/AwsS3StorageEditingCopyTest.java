package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 고치며 복사하기 — 큰 파일은 고친 조각만 오가고, 원본이 바뀌었거나 실패하면 새 객체를 남기지 않는다. 진짜 저장소가 이 호출을 받는지는
 * {@link S3CompatibleStorageProbeTest} 가 본다.
 */
class AwsS3StorageEditingCopyTest {
    private static final int PART = AwsS3Storage.PART_BYTES;

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final Map<Integer, byte[]> parts = new ConcurrentHashMap<>();
    /** 바이트가 오간 요청. */
    private final List<String> moved = new CopyOnWriteArrayList<>();
    private final List<String> closed = new CopyOnWriteArrayList<>();
    private volatile Runnable beforePart = () -> { };
    private volatile int refusedPart;
    /** 처음 읽을 때만 보이는 다른 파일. */
    private volatile byte[] early;
    private HttpServer server;
    private AwsS3Storage storage;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::answer);
        server.start();
        storage = new AwsS3Storage("bucket", "ap-northeast-2", "http://127.0.0.1:" + server.getAddress().getPort(),
                StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "secret")));
    }

    @AfterEach
    void stop() {
        storage.close();
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, PART, PART + 1, 3 * PART + 7})
    void theCopyDiffersOnlyWhereItIsEdited(int size) {
        byte[] source = source(size);
        byte[] expected = source.clone();
        expected[size / 2] ^= 1;

        StoredObjectMetadata copied = storage.copy("slot", seen(source), "video", flip(size / 2));

        assertThat(objects.get("video")).isEqualTo(expected);
        assertThat(copied).isEqualTo(seen(expected));
        assertThat(objects.get("slot")).isEqualTo(source);
    }

    @Test
    void onlyTheEditedPartOfALargeFileTravels() {
        byte[] source = source(3 * PART + 7);

        storage.copy("slot", seen(source), "video", flip(PART + 5));

        assertThat(moved).containsExactly("GET bytes=" + PART + "-" + (2 * PART - 1), "PUT part 2");
        assertThat(closed).containsExactly("complete");
    }

    @Test
    void openingAsksForTheWholeSizeAndTheStartTogether() {
        byte[] source = source(3000);

        ObjectStorage.Opened opened = storage.open("slot", 1024);

        assertThat(opened.metadata()).isEqualTo(seen(source));
        assertThat(opened.start()).isEqualTo(Arrays.copyOf(source, 1024));
        assertThat(moved).as("앞부분은 한 번만 읽는다").containsExactly("GET bytes=0-1023");
        assertThat(storage.open("slot", 5000).start()).as("더 짧으면 있는 만큼이다").isEqualTo(source);
        assertThat(storage.open("missing", 1024)).isNull();
        objects.put("empty", new byte[0]);
        assertThat(storage.open("empty", 1024)).isNull();
    }

    @Test
    void theStartIsReadAgainWhenItWasOfAnotherFile() {
        byte[] source = source(3000);
        early = new byte[3000];

        ObjectStorage.Opened opened = storage.open("slot", 1024);

        assertThat(opened.metadata()).isEqualTo(seen(source));
        assertThat(opened.start()).isEqualTo(Arrays.copyOf(source, 1024));
        assertThat(moved).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 2 * PART})
    void nothingIsMadeWhenTheSourceIsAnotherFileOrIsGone(int size) {
        source(size);
        var another = new StoredObjectMetadata(size, "video/mp4", "\"another\"");

        assertThat(storage.copy("slot", another, "video", flip(3))).isNull();
        assertThat(storage.copy("missing", another, "video", flip(3))).isNull();

        assertThat(objects).doesNotContainKey("video");
        assertThat(closed).as("만들다 만 조각은 치운다").isEqualTo(size > PART ? List.of("abort", "abort") : List.of());
    }

    @Test
    void nothingIsMadeWhenTheSourceChangesWhileThePartsAreCopied() {
        byte[] source = source(2 * PART);
        beforePart = () -> objects.put("slot", new byte[2 * PART]);

        assertThat(storage.copy("slot", seen(source), "video", flip(3))).isNull();

        assertThat(objects).doesNotContainKey("video");
        assertThat(closed).containsExactly("abort");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aRefusedPartIsAFailureAndLeavesNothing(int refused) {
        byte[] source = source(2 * PART);
        refusedPart = refused;

        assertThatThrownBy(() -> storage.copy("slot", seen(source), "video", flip(3))).isInstanceOf(S3Exception.class);

        assertThat(objects).doesNotContainKey("video");
        assertThat(closed).containsExactly("abort");
    }

    @Test
    void theSameKeyIsEditedInPlace() {
        byte[] source = source(2 * PART);
        byte[] expected = source.clone();
        expected[3] ^= 1;

        storage.copy("slot", seen(source), "slot", flip(3));

        assertThat(objects.get("slot")).isEqualTo(expected);
    }

    private byte[] source(int size) {
        byte[] source = new byte[size];
        new Random(size).nextBytes(source);
        objects.put("slot", source);
        return source;
    }

    /** {@code place} 의 한 비트만 뒤집는다. */
    private static ObjectStorage.Edit flip(long place) {
        return new ObjectStorage.Edit() {
            @Override
            public boolean touches(long from, long to) {
                return from <= place && place < to;
            }

            @Override
            public void apply(byte[] bytes, long from) {
                if (touches(from, from + bytes.length)) {
                    bytes[(int) (place - from)] ^= 1;
                }
            }
        };
    }

    private static StoredObjectMetadata seen(byte[] bytes) {
        return new StoredObjectMetadata(bytes.length, "video/mp4", etag(bytes));
    }

    private static String etag(byte[] bytes) {
        return "\"" + Arrays.hashCode(bytes) + "\"";
    }

    private void answer(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestURI().getPath().substring("/bucket/".length());
        String query = String.valueOf(exchange.getRequestURI().getQuery());
        String range = exchange.getRequestHeaders().getFirst("Range");
        String copied = exchange.getRequestHeaders().getFirst("x-amz-copy-source-range");
        byte[] body = exchange.getRequestBody().readAllBytes();
        int number = query.startsWith("partNumber=") ? Integer.parseInt(query.replaceAll("partNumber=(\\d+).*", "$1")) : 0;
        if (number > 0) {
            beforePart.run();
        }
        if (number > 0 && number == refusedPart) {
            reply(exchange, 403, "<Error><Code>Refused</Code></Error>".getBytes(StandardCharsets.UTF_8), null);
        } else if (number > 0 && copied != null) {
            byte[] whole = objects.get(exchange.getRequestHeaders().getFirst("x-amz-copy-source").substring("bucket/".length()));
            if (whole == null) {
                reply(exchange, 404, new byte[0], null);
                return;
            }
            parts.put(number, slice(whole, copied));
            reply(exchange, 200, "<CopyPartResult><ETag>\"part\"</ETag></CopyPartResult>".getBytes(StandardCharsets.UTF_8), null);
        } else if (number > 0) {
            moved.add("PUT part " + number);
            parts.put(number, unchunked(exchange, body));
            reply(exchange, 200, new byte[0], "\"part\"");
        } else if (query.startsWith("uploads")) {
            reply(exchange, 200, "<InitiateMultipartUploadResult><UploadId>one</UploadId></InitiateMultipartUploadResult>"
                    .getBytes(StandardCharsets.UTF_8), null);
        } else if (query.startsWith("uploadId")) {
            boolean abort = exchange.getRequestMethod().equals("DELETE");
            closed.add(abort ? "abort" : "complete");
            if (!abort) {
                var whole = new java.io.ByteArrayOutputStream();
                new TreeMap<>(parts).values().forEach(whole::writeBytes);
                objects.put(key, whole.toByteArray());
            }
            reply(exchange, abort ? 204 : 200, abort ? new byte[0] : "<CompleteMultipartUploadResult/>".getBytes(StandardCharsets.UTF_8), null);
        } else if (exchange.getRequestMethod().equals("PUT")) {
            objects.put(key, unchunked(exchange, body));
            reply(exchange, 200, new byte[0], "\"put\"");
        } else if (!objects.containsKey(key)) {
            reply(exchange, 404, new byte[0], null);
        } else if (exchange.getRequestMethod().equals("HEAD")) {
            byte[] object = objects.get(key);
            exchange.getResponseHeaders().add("ETag", etag(object));
            exchange.getResponseHeaders().add("Content-Length", String.valueOf(object.length));
            exchange.getResponseHeaders().add("Content-Type", "video/mp4");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        } else if (objects.get(key).length == 0) {
            reply(exchange, 416, new byte[0], null);
        } else {
            moved.add("GET " + range);
            byte[] read = early == null ? objects.get(key) : early;
            early = null;
            reply(exchange, 206, slice(read, range), etag(read));
        }
    }

    private static void reply(HttpExchange exchange, int status, byte[] body, String etag) throws IOException {
        if (etag != null) {
            exchange.getResponseHeaders().add("ETag", etag);
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static byte[] slice(byte[] bytes, String range) {
        String[] ends = range.replace("bytes=", "").split("-");
        return Arrays.copyOfRange(bytes, Integer.parseInt(ends[0]), Math.min(bytes.length, Integer.parseInt(ends[1]) + 1));
    }

    /** SDK 가 {@code aws-chunked} 로 보낸 본문이면 실제 길이만큼만 모은다. */
    private static byte[] unchunked(HttpExchange exchange, byte[] body) {
        String length = exchange.getRequestHeaders().getFirst("x-amz-decoded-content-length");
        if (length == null) {
            return body;
        }
        var whole = new java.io.ByteArrayOutputStream();
        for (int at = 0; whole.size() < Integer.parseInt(length);) {
            int line = at;
            while (body[line] != '\r') {
                line++;
            }
            int size = Integer.parseInt(new String(body, at, line - at, StandardCharsets.ISO_8859_1).split(";")[0], 16);
            whole.write(body, line + 2, size);
            at = line + 2 + size + 2;
        }
        return whole.toByteArray();
    }
}
