package com.acttub.actingapi.reading.reading.adapter.pron;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/** 채점 서비스(apps/pron)를 부른다. 같은 compose 네트워크 안의 내부 주소다. */
final class PronClient {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String baseUrl;

    PronClient(String baseUrl) {
        int end = baseUrl.length();
        while (end > 0 && baseUrl.charAt(end - 1) == '/') {
            end -= 1;
        }
        this.baseUrl = baseUrl.substring(0, end);
    }

    HttpResponse<String> get(String path, Duration timeout) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout).GET());
    }

    /** 줄 녹음과 그 줄의 글을 multipart 로 보낸다. */
    HttpResponse<String> post(String path, Path audio, String contentType, String text, Duration timeout)
            throws IOException, InterruptedException {
        String boundary = "pron-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String ext = "audio/wav".equals(contentType) ? "wav" : "m4a";
        write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"line." + ext
                + "\"\r\nContent-Type: " + (contentType == null ? "audio/mp4" : contentType) + "\r\n\r\n");
        body.write(Files.readAllBytes(audio));
        write(body, "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"text\"\r\n\r\n" + (text == null ? "" : text)
                + "\r\n--" + boundary + "--\r\n");
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
    }
}
