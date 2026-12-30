package com.acttub.actingapi.community.challenge.adapter.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.community.challenge.app.EntryModerationModel.Video;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.integration.storage.StoredObjectMetadata;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

/** 공개 참여작 AI 검사가 소리와 상관없이 영상을 보이고, 올린 파일·임시 파일을 지우는지. */
class GeminiEntryModerationModelTest {
    @TempDir Path directory;

    @Test void anEntryWithACompletelySilentAudioTrackIsStillJudged() throws Exception {
        Path clip = silentClip(directory.resolve("clip.mp4"));
        List<Path> downloaded = new CopyOnWriteArrayList<>();
        ObjectStorage storage = mock(ObjectStorage.class);
        when(storage.downloadToPath(anyString(), any())).thenAnswer(call -> {
            Path destination = call.getArgument(1);
            downloaded.add(destination);
            Files.copy(clip, destination, StandardCopyOption.REPLACE_EXISTING);
            return new StoredObjectMetadata(Files.size(clip), "video/mp4", "\"etag\"");
        });
        List<String> requests = new CopyOnWriteArrayList<>();
        HttpServer server = gemini(requests);
        var failures = new RecordingFailureReporter();
        try (Client client = Client.builder().apiKey("not-a-real-key").httpOptions(HttpOptions.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build()).build()) {
            var output = new GeminiEntryModerationModel(provider(storage), provider(client), "gemini-3-flash-preview", failures)
                    .judge(new Video("entry.mp4", "video/mp4", 200), "검사 지침", "참여작 영상");
            assertThat(output.text()).isEqualTo("{\"verdict\":\"ok\"}");
        } finally {
            server.stop(0);
        }
        assertThat(requests).anyMatch(request -> request.contains(":generateContent"))
                .anyMatch(request -> request.startsWith("DELETE"));
        assertThat(downloaded).hasSize(1).allSatisfy(path -> assertThat(path).doesNotExist());
        assertThat(failures.reports()).isEmpty();
    }

    private static HttpServer gemini(List<String> requests) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod() + " " + path);
            exchange.getRequestBody().readAllBytes();
            String body = "{}";
            if (path.equals("/bytes")) {
                exchange.getResponseHeaders().add("X-Goog-Upload-Status", "final");
                body = "{\"file\":{\"name\":\"files/v1\",\"mimeType\":\"video/mp4\",\"uri\":\"https://files.test/v1\",\"state\":\"ACTIVE\"}}";
            } else if (path.contains(":generateContent")) {
                body = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"verdict\\\":\\\"ok\\\"}\"}],\"role\":\"model\"},\"finishReason\":\"STOP\"}]}";
            } else if (exchange.getRequestMethod().equals("GET")) {
                body = "{\"name\":\"files/v1\",\"state\":\"ACTIVE\"}";
            } else if (exchange.getRequestMethod().equals("POST")) {
                exchange.getResponseHeaders().add("X-Goog-Upload-URL", "http://127.0.0.1:" + server.getAddress().getPort() + "/bytes");
            }
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return server;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private static Path silentClip(Path target) throws Exception {
        try {
            Process process = new ProcessBuilder("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=blue:s=16x16:d=0.2",
                    "-f", "lavfi", "-i", "anullsrc=r=44100:cl=mono:d=0.2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                    "-c:a", "aac", "-shortest", target.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (process.waitFor(15, TimeUnit.SECONDS) && process.exitValue() == 0) return target;
        } catch (java.io.IOException missing) {
            // 아래에서 알린다.
        }
        if ("true".equals(System.getenv("CI"))) throw new IllegalStateException("ffmpeg missing in CI; the API job must install it");
        Assumptions.abort("ffmpeg not available locally");
        return target;
    }
}
