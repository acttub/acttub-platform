package com.acttub.actingapi.reading.reading;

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

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.http.converter.multipart.MultipartHttpMessageConverter;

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
        var parts = new MultipartBodyBuilder();
        var type = MediaType.parseMediaType(contentType == null ? "audio/mp4" : contentType);
        parts.part("audio", Files.readAllBytes(audio), type).filename("audio/wav".equals(contentType) ? "line.wav" : "line.m4a");
        parts.part("text", text == null ? "" : text);

        record Message(HttpHeaders getHeaders, ByteArrayOutputStream getBody) implements HttpOutputMessage {}
        var message = new Message(new HttpHeaders(), new ByteArrayOutputStream());
        new MultipartHttpMessageConverter().write(parts.build(), MediaType.MULTIPART_FORM_DATA, message);
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout)
                .header("Content-Type", message.getHeaders().getContentType().toString())
                .POST(HttpRequest.BodyPublishers.ofByteArray(message.getBody().toByteArray())));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
