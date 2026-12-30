package com.acttub.actingapi.integration.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 형식마다 자식이 읽은 글은 {@link DocumentTextTest} 가 본다. 여기서는 자식이 끝나는 갈래를 본다. */
class DocumentProcessTest {
    @TempDir
    Path dir;

    @Test
    @DisplayName("reading.script 원본: 자식이 낸 세 가지 결과가 서버에 그대로 온다")
    void everyOutcomeComesBack() throws IOException {
        Path script = resource("rooftop.pdf");
        Path broken = Files.writeString(dir.resolve("broken.docx"), "PK\3\4");
        assertThat(DocumentText.read(script, 1_000)).isEqualTo(DocumentText.read(script, 1_000, null)).isInstanceOf(DocumentText.Text.class);
        assertThat(DocumentText.read(script, 5)).isEqualTo(new DocumentText.TooLong());
        assertThat(DocumentText.read(broken, 1_000)).isEqualTo(DocumentText.read(broken, 1_000, null)).isInstanceOf(DocumentText.Unreadable.class);
    }

    @Test
    @DisplayName("reading.script 원본: 메모리가 바닥나면 자식만 꺼지고 그 파일은 읽지 못함이다")
    void runningOutOfMemoryEndsOnlyTheChild() throws IOException {
        Path script = resource("rooftop.pdf");
        assertThatThrownBy(() -> DocumentProcess.run(DocumentText.class, script, 1_000, 6)).isInstanceOf(DocumentProcess.Failed.class).hasMessage("too_large");
    }

    @Test
    @DisplayName("reading.script 원본: 자식이 뜨지 못하면 종료 코드를 까닭으로 남긴다")
    void aChildThatCannotStartIsUnreadable() throws IOException {
        Path script = resource("rooftop.pdf");
        assertThatThrownBy(() -> DocumentProcess.run(DocumentText.class, script, 1_000, 0)).isInstanceOf(DocumentProcess.Failed.class).hasMessage("reader_exit_1");
    }

    @Test
    @DisplayName("reading.script 원본: 끊으면 자식을 끄고 임시 폴더를 지운다")
    void interruptingEndsTheChildAndItsFolder() throws Exception {
        Path endless = HwpSamples.endless(dir.resolve("endless.hwp"));
        AtomicReference<DocumentText.Extracted> result = new AtomicReference<>();
        Thread reading = Thread.ofPlatform().start(() -> result.set(DocumentText.read(endless, 1_000)));
        await().atMost(Duration.ofSeconds(20)).until(() -> child(endless) != null);
        ProcessHandle child = child(endless);
        Path folder = Arrays.stream(child.info().arguments().orElseThrow()).filter(argument -> argument.startsWith("-Djava.io.tmpdir="))
                .map(argument -> Path.of(argument.substring(argument.indexOf('=') + 1))).findFirst().orElseThrow();
        assertThat(folder).isDirectory();

        reading.interrupt();
        reading.join(Duration.ofSeconds(10));

        assertThat(result.get()).isEqualTo(new DocumentText.Unreadable("interrupted"));
        await().atMost(Duration.ofSeconds(10)).until(() -> !child.isAlive());
        assertThat(folder).doesNotExist();
    }

    /** 이 시험이 띄운 자식 가운데 그 파일을 읽는 것. */
    private static ProcessHandle child(Path file) {
        return ProcessHandle.current().children()
                .filter(process -> List.of(process.info().arguments().orElse(new String[0])).contains(file.toString())).findFirst().orElse(null);
    }

    private Path resource(String name) throws IOException {
        Path copy = dir.resolve(name);
        try (InputStream in = DocumentProcessTest.class.getResourceAsStream("/script-files/" + name)) {
            Files.copy(in, copy);
        }
        return copy;
    }
}
