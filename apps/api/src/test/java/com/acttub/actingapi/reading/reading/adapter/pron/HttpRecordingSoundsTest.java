package com.acttub.actingapi.reading.reading.adapter.pron;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.ReadingVoiceMaterial.Clip;
import com.acttub.actingapi.reading.reading.domain.RecordingSoundCues.Sound;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 녹음 코치의 소리 재기: 줄 녹음을 내려받아 /measure 로 보내고, 못 잰 줄·실패한 줄은 빼고 돌려준다(SOMA-791). */
class HttpRecordingSoundsTest {
    HttpServer server;
    final List<String> received = new ArrayList<>();
    @TempDir Path dir;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/measure", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(request);
            String body;
            int status = 200;
            if (request.contains("BROKEN")) {
                status = 500;
                body = "{}";
            } else if (request.contains("SILENT")) {
                body = "{\"measured\":false}";
            } else {
                body = "{\"measured\":true,\"loud_db\":-17.2,\"rate\":5.5,\"max_pause_ms\":300,\"end_semitones\":null,"
                        + "\"end_loud_db\":-1.0,\"speech_ms\":2100}";
            }
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(out);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static Clip clip(int n, String key) {
        return new Clip(n, "녹음 " + n, UUID.randomUUID(), key, "audio/mp4", "대사 " + n);
    }

    @Test
    void 잰_줄만_돌려준다() throws IOException {
        Map<Clip, Path> files = new LinkedHashMap<>();
        for (Clip clip : List.of(clip(1, "ok"), clip(2, "silent"), clip(3, "broken"))) {
            files.put(clip, Files.writeString(dir.resolve(clip.objectKey()), clip.objectKey().toUpperCase() + "-AUDIO"));
        }
        HttpRecordingSounds sounds = new HttpRecordingSounds("http://127.0.0.1:" + server.getAddress().getPort() + "//", new ObjectMapper());

        Map<Integer, Sound> measured = sounds.measure(files);

        assertThat(measured).containsOnlyKeys(1);
        Sound sound = measured.get(1);
        assertThat(sound.loudDb()).isEqualTo(-17.2);
        assertThat(sound.rate()).isEqualTo(5.5);
        assertThat(sound.endSemitones()).isNull();
        assertThat(sound.speechMs()).isEqualTo(2100);
        assertThat(received.getFirst()).contains("name=\"audio\"; filename=\"line.m4a\"", "OK-AUDIO", "name=\"text\"", "대사 1");
    }
}
