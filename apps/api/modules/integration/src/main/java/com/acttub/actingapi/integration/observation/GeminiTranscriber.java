package com.acttub.actingapi.integration.observation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.integration.media.AudioExtractor;
import com.acttub.actingapi.platform.observability.ExternalFailure;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmRecorder;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.google.genai.types.AudioTranscriptionConfig;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;

/** 받아쓰기 모델에는 지시문·JSON 모드·MediaResolution을 보내면 안 된다(400). */
public final class GeminiTranscriber implements SpeechAnalyzer, SpeechTranscriber {
    static final String MODEL = "gemini-3.5-transcribe";
    private final AudioExtractor extractor;
    private final GeminiGateway gateway;
    private final FailureReporter failureReporter;
    private final LlmTelemetry telemetry;

    GeminiTranscriber(
            AudioExtractor extractor,
            GeminiGateway gateway,
            FailureReporter failureReporter,
            LlmTelemetry telemetry) {
        this.extractor = extractor;
        this.gateway = gateway;
        this.failureReporter = failureReporter;
        this.telemetry = telemetry;
    }

    @Override
    public SpeechAnalysis analyze(Path media, Duration longest, UUID practiceSessionId, UUID userId) {
        Path audio = extractor.extract(media, longest);
        try {
            return transcribe(audio, practiceSessionId, userId);
        } finally {
            try {
                Files.deleteIfExists(audio);
            } catch (IOException exception) {
                failureReporter.report(exception, FailureKind.UNEXPECTED,
                        new FailureContext("GeminiTranscriber.audioCleanup"));
            }
        }
    }

    @Override
    public SpeechAnalysis transcribe(Path audioPath, UUID practiceSessionId, UUID userId) {
        GeminiFile uploaded = null;
        try {
            uploaded = gateway.upload(audioPath, "audio/wav");
            GeminiFile active = FileActivationPoller.waitUntilActive(
                    uploaded, gateway::get,
                    FileActivationPoller.ACTIVE_TIMEOUT, FileActivationPoller.POLL_INTERVAL,
                    System::nanoTime, FileActivationPoller.Sleeper.real());
            GenerateContentConfig config = GenerateContentConfig.builder()
                    .audioTranscriptionConfig(AudioTranscriptionConfig.builder()
                            .languageCodes(List.of("ko-KR"))
                            .wordTimestamp(true)
                            .mode("VERBATIM")
                            .build())
                    .build();
            GenerateContentResponse response = recorded(practiceSessionId, userId,
                    Content.fromParts(Part.fromUri(active.uri(), active.mimeType())), config);
            return parse(response);
        } catch (Exception exception) {
            throw new TranscriptionFailure("audio transcription failed", exception);
        } finally {
            if (uploaded != null) {
                try {
                    gateway.delete(uploaded.name());
                } catch (Exception exception) {
                    failureReporter.report(exception, FailureKind.EXTERNAL,
                            new FailureContext("GeminiTranscriber.fileCleanup"));
                }
            }
        }
    }

    /**
     * 받아쓰기 한 번을 부르고 남긴다. 입력이 소리라 프롬프트 자리에 담을 글이 없어 무엇을 보냈는지만 적는다. 답은 풀기 전에
     * 남긴다 — 읽을 수 없는 응답도 원문과 사용량을 잃지 않는다.
     */
    private GenerateContentResponse recorded(
            UUID practiceSessionId, UUID userId, Content contents, GenerateContentConfig config) {
        return new LlmRecorder(telemetry).call(
                new LlmRecorder.Request(LlmStep.TRANSCRIPTION, practiceSessionId, userId, MODEL, "(오디오) ko-KR VERBATIM", null, Map.of()),
                () -> gateway.generateResponse(MODEL, contents, config),
                response -> new LlmRecorder.Result(MODEL, response.toJson(), GeminiUsage.tokens(response)));
    }

    static SpeechAnalysis parse(GenerateContentResponse response) {
        var candidates = response.candidates().orElse(List.of());
        if (candidates.isEmpty()) {
            throw new NoSpeechInResponse("transcription response has no candidates");
        }
        var parts = candidates.getFirst().content().flatMap(content -> content.parts()).orElse(List.of());
        var transcriptions = parts.stream().flatMap(part -> part.audioTranscription().stream()).toList();
        if (transcriptions.isEmpty()) {
            throw new NoSpeechInResponse("transcription response has no word annotations");
        }
        var words = transcriptions.stream().flatMap(t -> t.words().orElse(List.of()).stream()).toList();
        String text = parts.stream().filter(part -> !part.thought().orElse(false))
                .flatMap(part -> part.text().stream()).collect(java.util.stream.Collectors.joining());
        if (text.isBlank()) {
            text = transcriptions.stream().flatMap(t -> t.text().stream())
                    .collect(java.util.stream.Collectors.joining(" "));
        }
        if (text.isBlank() && !words.isEmpty()) {
            text = words.stream().map(w -> w.word().orElseThrow())
                    .collect(java.util.stream.Collectors.joining(" "));
        }
        if (!text.isBlank() && words.isEmpty()) {
            throw new IllegalArgumentException("transcription has text without word timestamps");
        }
        return SpeechFacts.calculate(text, words.stream()
                .map(w -> new SpeechAnalysis.Word(w.word().orElseThrow(),
                        seconds(w.startOffset().orElse(null)), seconds(w.endOffset().orElse(null))))
                .toList());
    }

    static double seconds(String offset) {
        return offset == null ? 0 : Double.parseDouble(offset.replaceFirst("s$", ""));
    }

    private static final class TranscriptionFailure extends RuntimeException implements ExternalFailure {
        TranscriptionFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
