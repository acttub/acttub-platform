package com.acttub.actingapi.reading.reading;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

final class ReadingExampleDtos {
    private ReadingExampleDtos() {
    }

    record ReadingExampleList(List<ExampleResponse> examples) {
        static ReadingExampleList of(List<ReadingExample> examples) {
            return new ReadingExampleList(examples.stream().map(ExampleResponse::of).toList());
        }
    }

    /** 예시 한 편. {@code preview} 는 앞 5줄까지(지문·장면은 {@code speaker} 가 null). */
    @Schema(name = "ReadingExample")
    record ExampleResponse(String id, String title, String summary, int dialogueCount, List<String> characters,
            List<ReadingExamplePreviewLine> preview) {
        static ExampleResponse of(ReadingExample example) {
            return new ExampleResponse(example.id(), example.title(), example.summary(), example.dialogueCount(),
                    example.characters(), example.preview().stream().map(p -> new ReadingExamplePreviewLine(p.speaker(), p.text())).toList());
        }
    }

    record ReadingExamplePreviewLine(@Schema(nullable = true) String speaker, String text) {
    }

    record ReadingExampleStartRequest(@NotNull UUID requestId) {
    }

    /** 복사한(또는 이미 있던) 내 대본. {@code created} 가 false 면 같은 글의 대본이 이미 있었다. */
    record ReadingExampleStarted(UUID scriptId, boolean created) {
    }

    /** 예시를 복사한 대본의 미리 만든 상대역 음성. {@code voices} 는 배역 이름 → 음성을 만든 프리셋, {@code lines} 는 이은 대사 줄만. */
    record ReadingExampleAudio(String exampleId, Map<String, String> voices, List<ReadingExampleAudioLine> lines) {
        static ReadingExampleAudio of(ReadingExampleService.ExampleAudio audio) {
            return new ReadingExampleAudio(audio.exampleId(), audio.voices(),
                    audio.lines().stream().map(l -> new ReadingExampleAudioLine(l.lineId(), l.url(), l.durationMs())).toList());
        }
    }

    record ReadingExampleAudioLine(UUID lineId, String url, int durationMs) {
    }
}
