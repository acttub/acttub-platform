package com.acttub.actingapi.reading.reading.adapter.pron;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

import com.acttub.actingapi.reading.reading.app.RecordingSounds;
import com.acttub.actingapi.reading.reading.domain.ReadingVoiceMaterial.Clip;
import com.acttub.actingapi.reading.reading.domain.RecordingSoundCues.Sound;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.acttub.actingapi.platform.json.LenientJson;

/** 채점 서비스(apps/pron) {@code POST /measure} 로 줄 녹음의 소리를 잰다(SOMA-791). 줄 하나의 실패는 그 줄만 뺀다. */
public class HttpRecordingSounds implements RecordingSounds {
    private static final Logger LOGGER = Logger.getLogger(HttpRecordingSounds.class.getName());
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private final PronClient client;
    private final ObjectMapper mapper;

    public HttpRecordingSounds(String baseUrl, ObjectMapper mapper) {
        this.client = new PronClient(baseUrl);
        this.mapper = mapper;
    }

    @Override
    public Map<Integer, Sound> measure(Map<Clip, Path> files) {
        Map<Integer, Sound> out = new LinkedHashMap<>();
        for (Map.Entry<Clip, Path> file : files.entrySet()) {
            Clip clip = file.getKey();
            try {
                Sound sound = measure(clip, file.getValue());
                if (sound != null) {
                    out.put(clip.number(), sound);
                }
            } catch (Exception failure) {
                if (failure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    break;
                }
                LOGGER.warning("recording coach sound not measured: clip=" + clip.number() + " cause=" + failure);
            }
        }
        return out;
    }

    private Sound measure(Clip clip, Path file) throws Exception {
        HttpResponse<String> response = client.post("/measure", file, clip.contentType(), clip.text(), TIMEOUT);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("measure returned " + response.statusCode());
        }
        return parse(mapper.readTree(response.body()));
    }

    static Sound parse(JsonNode root) {
        if (!LenientJson.asBoolean(root.path("measured"), false)) {
            return null;
        }
        return new Sound(LenientJson.asDouble(root.path("loud_db")), doubleOrNull(root.get("rate")), LenientJson.asInt(root.path("max_pause_ms")),
                doubleOrNull(root.get("end_semitones")), doubleOrNull(root.get("end_loud_db")), LenientJson.asInt(root.path("speech_ms")));
    }

    private static Double doubleOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : LenientJson.asDouble(node);
    }
}
