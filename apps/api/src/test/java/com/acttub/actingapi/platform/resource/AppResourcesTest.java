package com.acttub.actingapi.platform.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AppResourcesTest {

    private static final Path PACKAGED_RESOURCES = Path.of("build/resources/main");

    @TempDir
    Path copy;

    @Test
    void everyFileInTheFoldersIsHeldByteForByte() throws IOException {
        try (Stream<Path> walk = Files.walk(PACKAGED_RESOURCES)) {
            List<Path> files = walk.filter(Files::isRegularFile).map(PACKAGED_RESOURCES::relativize)
                    .filter(file -> file.getNameCount() > 1 && !file.startsWith("db") && !file.startsWith("META-INF")).toList();
            assertThat(files).hasSizeGreaterThan(100).allSatisfy(file ->
                    assertThat(AppResources.bytes("/" + file)).isEqualTo(Files.readAllBytes(PACKAGED_RESOURCES.resolve(file))));
        }
    }

    @Test
    void missingFilesFailAndCanBeAskedAbout() {
        assertThatThrownBy(() -> AppResources.text("/coach/no-such.txt")).isInstanceOf(IllegalStateException.class)
                .hasMessage("missing resource: /coach/no-such.txt");
        assertThat(AppResources.exists("/coach/no-such.txt")).isFalse();
        assertThat(AppResources.exists("/coach/coach-v2-prompt.txt")).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "coaching.coach.app.CoachPrompt, coach/coach-v2-prompt.txt",
            "coaching.coach.app.OpeningQuestion, coach/coach-opening-policy.txt",
            "coaching.coach.app.DirectVideoPrompts, coaching/direct-video/purpose/talk/mode.txt",
            "coaching.report.app.DialogueNote, coaching/note-prompt.txt",
            "community.challenge.adapter.media.ShareFrameOverlay, share-frame/logo-wordmark.png",
            "integration.media.YuNetFaceDetector, models/face/face_detection_yunet_2023mar.onnx",
            "integration.observation.GeminiObservationAnalyzer, summary/observation-pack.schema.json"})
    void aDeploymentWithoutTheFileCannotInitializeItsHolder(String holder, String file) throws Exception {
        try (Stream<Path> walk = Files.walk(PACKAGED_RESOURCES)) {
            for (Path from : walk.filter(Files::isRegularFile).toList()) {
                Path to = copy.resolve(PACKAGED_RESOURCES.relativize(from).toString());
                Files.createDirectories(to.getParent());
                Files.copy(from, to);
            }
        }
        assertThatCode(() -> initializeInFreshLoader(holder)).doesNotThrowAnyException();

        Files.delete(copy.resolve(file));

        assertThatThrownBy(() -> initializeInFreshLoader(holder)).isInstanceOf(ExceptionInInitializerError.class)
                .hasRootCauseMessage("missing resource: /" + file);
    }

    private void initializeInFreshLoader(String holder) throws Exception {
        List<URL> urls = new ArrayList<>(List.of(copy.toUri().toURL()));
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.endsWith(Path.of("resources", "main").toString()) && !entry.endsWith(Path.of("resources", "test").toString())) {
                urls.add(Path.of(entry).toUri().toURL());
            }
        }
        try (var isolated = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Class.forName("com.acttub.actingapi." + holder, true, isolated);
        }
    }
}
