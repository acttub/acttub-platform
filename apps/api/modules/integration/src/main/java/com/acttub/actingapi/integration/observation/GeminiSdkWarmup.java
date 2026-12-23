package com.acttub.actingapi.integration.observation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

import javax.net.SocketFactory;

import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.google.genai.Client;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Gemini SDK 클래스를 요청을 받기 전에 불러온다. 첫 코칭 요청이 가상 스레드에서 jar 의 클래스 수백 개를 한꺼번에 읽으면
 * 다른 요청과 서로 기다리다 API 전체가 멈출 수 있다(SOMA-1312).
 *
 * <p>코칭이 쓰는 {@link GeminiDirectVideoModel} 을 그대로 부르되, 연결은 메모리 안에서 정해진 답을 주는 {@link CannedSocket}
 * 이다. 바깥으로 나가는 요청이 없고 API 키도 쓰지 않는다. 실패하면 알리고 서버는 뜬다. 그때는 첫 요청이 클래스를 읽는다.
 */
final class GeminiSdkWarmup implements SmartInitializingSingleton {

    private static final String MODEL = "gemini-3-flash-preview";

    private final Callable<?> calls;
    private final FailureReporter failures;

    GeminiSdkWarmup(FailureReporter failures) {
        this(GeminiSdkWarmup::runCoachingCalls, failures);
    }

    GeminiSdkWarmup(Callable<?> calls, FailureReporter failures) {
        this.calls = calls;
        this.failures = failures;
    }

    @Override
    public void afterSingletonsInstantiated() {
        try {
            calls.call();
        } catch (Exception | LinkageError failure) {
            // 클래스를 불러오다 난 오류(LinkageError)는 Exception 이 아니다. 놓치면 서버가 뜨지 않는다.
            failures.report(failure, new FailureContext("GeminiSdkWarmup"));
        }
    }

    static String runCoachingCalls() throws IOException {
        var http = new OkHttpClient.Builder().socketFactory(new CannedSockets()).proxy(Proxy.NO_PROXY)
                .dns(host -> List.of(InetAddress.getLoopbackAddress())).build();
        Path clip = Files.createTempFile("gemini-warmup-", ".mp4",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        try (Client client = Client.builder().apiKey("warmup")
                .httpOptions(HttpOptions.builder().baseUrl("http://warmup.invalid").build())
                .clientOptions(ClientOptions.builder().customHttpClient(http).build()).build()) {
            Files.write(clip, new byte[] {0});
            var wait = Duration.ofSeconds(10);
            var model = new GeminiDirectVideoModel(client, MODEL, path -> true, path -> false, path -> true)
                    .withHedge(new GeminiDirectVideoModel.Hedge(wait, wait, wait)).withVideoFps(1.0)
                    .withClassifyThinking("MINIMAL");
            var history = List.of(new DirectVideoModel.Message("model", "질문"), new DirectVideoModel.Message("user", "답"));
            return new ReplyTrace(true).run(() -> {
                var video = model.upload(clip, "video/mp4", model.inspect(clip), "warmup");
                model.ready(video);
                model.labeled("warmup");
                model.classify(history, "분류", List.of("ANSWER"));
                model.replyLight(video, history, "지시");
                String reply = model.replyStream(video, history, "고정" + DirectVideoModel.TURN_BOUNDARY + "이번", piece -> { });
                model.delete(video);
                return reply;
            });
        } finally {
            Files.deleteIfExists(clip);
        }
    }

    private static final class CannedSockets extends SocketFactory {
        @Override public Socket createSocket() { return new CannedSocket(); }
        @Override public Socket createSocket(String host, int port) { return new CannedSocket(); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) { return new CannedSocket(); }
        @Override public Socket createSocket(InetAddress host, int port) { return new CannedSocket(); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) { return new CannedSocket(); }
    }

    /** 어디에도 연결하지 않는 소켓. 어떤 요청에도 같은 답을 주고, 스트리밍 요청에만 SSE 로 감싼다. */
    private static final class CannedSocket extends Socket {
        private static final String ANSWER = """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"답"}]},"finishReason":"STOP"}],\
                "usageMetadata":{"promptTokenCount":1,"candidatesTokenCount":1,"totalTokenCount":2},\
                "name":"files/warmup","uri":"http://warmup.invalid/files/warmup","state":"ACTIVE",\
                "file":{"name":"files/warmup","uri":"http://warmup.invalid/files/warmup"},\
                "files":[{"name":"files/warmup","uri":"http://warmup.invalid/files/warmup","displayName":"warmup:a1"}]}""";

        private final ByteArrayOutputStream request = new ByteArrayOutputStream();
        private InputStream response;

        @Override public void connect(SocketAddress address, int timeout) { }
        @Override public OutputStream getOutputStream() { return request; }

        @Override
        public InputStream getInputStream() {
            return new InputStream() {
                @Override public int read() throws IOException { return answer().read(); }
                @Override public int read(byte[] into, int offset, int length) throws IOException {
                    return answer().read(into, offset, length);
                }
            };
        }

        private InputStream answer() {
            if (response == null) {
                boolean stream = request.toString(StandardCharsets.UTF_8).contains(":streamGenerateContent");
                byte[] body = (stream ? "data: " + ANSWER + "\n\n" : ANSWER).getBytes(StandardCharsets.UTF_8);
                String head = "HTTP/1.1 200 OK\r\nContent-Type: " + (stream ? "text/event-stream" : "application/json")
                        + "\r\nContent-Length: " + body.length + "\r\nConnection: close"
                        + "\r\nX-Goog-Upload-URL: http://warmup.invalid/upload\r\nX-Goog-Upload-Status: final\r\n\r\n";
                var whole = new ByteArrayOutputStream();
                whole.writeBytes(head.getBytes(StandardCharsets.UTF_8));
                whole.writeBytes(body);
                response = new ByteArrayInputStream(whole.toByteArray());
            }
            return response;
        }
    }
}
