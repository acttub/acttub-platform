package com.acttub.actingapi.reading.reading.adapter.pron;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.acttub.actingapi.reading.reading.app.PronunciationScorer;
import com.acttub.actingapi.reading.reading.app.PronunciationScorer.ServerTime;
import com.acttub.actingapi.reading.reading.app.PronunciationScorer.TooLong;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Phone;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.ScoredLine;
import com.acttub.actingapi.reading.reading.domain.PronunciationRules.Word;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.core.JacksonException;

/** 채점 서비스(apps/pron) {@code POST /score} 로 줄을 채점하고 {@code GET /health} 로 모델 이름을 묻는다. */
public class HttpPronunciationScorer implements PronunciationScorer {
    private static final Duration TIMEOUT = Duration.ofSeconds(90);
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(10);

    private final PronClient client;
    private final ObjectMapper mapper;

    public HttpPronunciationScorer(String baseUrl, ObjectMapper mapper) {
        this.client = new PronClient(baseUrl);
        this.mapper = mapper;
    }

    @Override
    public Scored score(Path audio, String contentType, String scriptText) {
        return call(() -> client.post("/score", audio, contentType, scriptText, TIMEOUT), HttpPronunciationScorer::parse);
    }

    @Override
    public String modelVersion() {
        return call(() -> client.get("/health", HEALTH_TIMEOUT), root -> LenientJson.asText(root.path("model_version"), null));
    }

    private interface Request {
        HttpResponse<String> send() throws IOException, InterruptedException;
    }

    private <T> T call(Request request, Function<JsonNode, T> read) {
        try {
            HttpResponse<String> response = request.send();
            int status = response.statusCode();
            if (status == 422 && response.body().contains("audio_too_long")) {
                throw new TooLong("pronunciation scorer returned 422 audio_too_long");
            }
            if (status == 400 || status == 413 || status == 422) {
                throw new Rejected("pronunciation scorer returned " + status);
            }
            if (status != 200) {
                throw new IllegalStateException("pronunciation scorer returned " + status);
            }
            return read.apply(mapper.readTree(response.body()));
        } catch (IOException | JacksonException failure) {
            throw new IllegalStateException("pronunciation scorer failed", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("pronunciation scorer interrupted", interrupted);
        }
    }

    static Scored parse(JsonNode root) {
        List<Word> words = new ArrayList<>();
        for (JsonNode w : root.path("words")) {
            List<Phone> phones = new ArrayList<>();
            for (JsonNode p : w.path("phones")) {
                // 옛 채점 서비스가 보내는 flagged 는 읽지 않는다 — 짚는 기준은 PronunciationRules 가 정한다(SOMA-1171).
                phones.add(new Phone(LenientJson.asText(p.path("expected")), LenientJson.asText(p.path("heard")), LenientJson.asDouble(p.path("lpr")),
                        LenientJson.asBoolean(p.path("vowel")), intOrNull(p.get("syllable")), intOrNull(p.get("start_ms")),
                        intOrNull(p.get("end_ms"))));
            }
            words.add(new Word(LenientJson.asInt(w.path("index")), LenientJson.asText(w.path("word")), LenientJson.asBoolean(w.path("number")), phones));
        }
        JsonNode match = root.get("script_match");
        Double scriptMatch = match == null || match.isNull() ? null : LenientJson.asDouble(match);
        return new Scored(new ScoredLine(LenientJson.asText(root.path("scored_text"), null), words, scriptMatch),
                LenientJson.asText(root.path("model_version"), null), serverTime(root.get("timings_ms")));
    }

    /** {@code timings_ms}(SOMA-1171). 옛 채점 서비스는 보내지 않는다. */
    private static ServerTime serverTime(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new ServerTime(LenientJson.asLong(node.path("decode")), LenientJson.asLong(node.path("model")),
                LenientJson.asLong(node.path("gop")), LenientJson.asLong(node.path("total")));
    }

    private static Integer intOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : LenientJson.asInt(node);
    }
}
