package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import com.acttub.actingapi.platform.resource.AppResources;
import org.junit.jupiter.api.Test;

class DirectVideoPromptsFilesTest {

    private static final Path FOLDER = Path.of("src/main/resources/coaching/direct-video");

    @Test
    void theNamesCheckedAtStartupAreExactlyTheFilesInTheFolder() throws Exception {
        try (Stream<Path> walk = Files.walk(FOLDER)) {
            List<String> files = walk.filter(Files::isRegularFile).map(file -> FOLDER.relativize(file).toString())
                    .map(name -> name.replaceFirst("\\.txt$", "")).toList();

            assertThat(DirectVideoPrompts.requiredFiles()).containsExactlyInAnyOrderElementsOf(files);
        }
    }

    /** 한 곳에서만 쓰면 나눠 둘 까닭이 없고, 넣는 줄의 이름을 틀리면 표시가 모델에게 그대로 보인다. */
    @Test
    void everySharedPartIsPutIntoAtLeastTwoPromptsAndLeavesNoMark() {
        List<String> prompts = DirectVideoPrompts.requiredFiles().stream().filter(name -> !name.startsWith("shared/")).toList();
        assertThat(DirectVideoPrompts.requiredFiles()).filteredOn(name -> name.startsWith("shared/")).isNotEmpty().allSatisfy(part ->
                assertThat(prompts).filteredOn(name -> AppResources.text("/coaching/direct-video/" + name + ".txt").contains("{{" + part + "}}"))
                        .as(part).hasSizeGreaterThan(1));
        assertThat(List.of(DirectVideoPrompts.practiceLoop(), DirectVideoPrompts.practiceLoopTurn(), DirectVideoPrompts.purposeResource("turn"),
                DirectVideoPrompts.purposeResource("first-common"), DirectVideoPrompts.purposeResource("stuck/first")))
                .allSatisfy(text -> assertThat(text).doesNotContain("{{"));
    }

    /** 자바 문자열에서 옮겨 온 글에 남는 역슬래시는 모델에게 그대로 보인다. */
    @Test
    void noPromptKeepsAnEscapedQuote() {
        assertThat(DirectVideoPrompts.requiredFiles()).allSatisfy(name ->
                assertThat(AppResources.text("/coaching/direct-video/" + name + ".txt")).as(name).doesNotContain("\\\""));
    }
}
