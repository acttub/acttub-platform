package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class DirectVideoPromptsFilesTest {

    private static final Path FOLDER = Path.of("src/main/resources/coaching/direct-video");

    @Test
    void theNamesCheckedAtStartupAreExactlyTheFilesInTheFolder() throws Exception {
        try (Stream<Path> walk = Files.walk(FOLDER)) {
            List<String> files = walk.filter(Files::isRegularFile).map(file -> FOLDER.relativize(file).toString())
                    .filter(name -> !name.startsWith("personas/advisors"))
                    .map(name -> name.replaceFirst("\\.txt$", "")).toList();

            assertThat(DirectVideoPrompts.requiredFiles()).containsExactlyInAnyOrderElementsOf(files);
        }
    }
}
