package com.acttub.actingapi.integration.observation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 스트리밍·비교·검사·이름표 찾기를 하지 못하는 구현이 받는 기본 동작. */
class DirectVideoModelTest {
    private static final DirectVideoModel.Video VIDEO = new DirectVideoModel.Video("files/a", "uri", "video/mp4");

    private static DirectVideoModel model(String reply) {
        return new DirectVideoModel() {
            @Override
            public Video upload(Path path, String mimeType, InputInspection inspection, String label) {
                return VIDEO;
            }

            @Override
            public boolean ready(Video video) {
                return true;
            }

            @Override
            public String reply(Video video, List<Message> history, String instruction) {
                return reply;
            }

            @Override
            public String classify(List<Message> history, String instruction, List<String> categories) {
                return "{}";
            }

            @Override
            public void delete(Video video) {
            }

            @Override
            public String model() {
                return "plain";
            }
        };
    }

    @Test
    void streamingFallsBackToTheWholeReplyAsOnePiece() {
        List<String> pieces = new ArrayList<>();

        String whole = model("한 번에 온 답").replyStream(VIDEO, List.of(), "지침", pieces::add);
        String empty = model("").replyStream(VIDEO, List.of(), "지침", pieces::add);

        assertThat(whole).isEqualTo("한 번에 온 답");
        assertThat(empty).isEmpty();
        assertThat(pieces).containsExactly("한 번에 온 답");
    }

    @Test
    void inspectionIsUnknownAndNoLabeledFileIsFound() {
        DirectVideoModel model = model("답");

        DirectVideoModel.InputInspection inspection = model.inspect(Path.of("take.mp4"));

        assertThat(inspection).isEqualTo(new DirectVideoModel.InputInspection(null, null, null));
        assertThat(inspection.emptyInput()).isFalse();
        assertThat(inspection.unusableAudio()).isFalse();
        assertThat(model.labeled("acttub-coach:")).isEmpty();
    }

    @Test
    void comparingVideosIsUnsupportedByDefault() {
        assertThatThrownBy(() -> model("답").compare(List.of(VIDEO), List.of("1차"), "지침"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("multi-video comparison is not supported");
    }

}
