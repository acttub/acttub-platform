package com.acttub.actingapi.account.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class AdvisorFilesTest {

    private static final Path FOLDER = Path.of("src/main/resources/coaching/advisors");

    @Test
    void theListMapsAnEmailToTheTextsOfThatId() {
        AdvisorFiles advisors = new AdvisorFiles("/admin/advisor-files");

        assertThat(advisors.id(" Advisor@Example.com ")).contains("advisor-1");
        assertThat(advisors.id("someone@example.com")).isEmpty();
        assertThat(advisors.text("advisor-1", true)).get().asString().startsWith("[길이] 100");
        assertThat(advisors.text("advisor-1", false)).isEmpty();
    }

    @Test
    void anEmptyListMeansNobodyIsAnAdvisor() {
        AdvisorFiles advisors = new AdvisorFiles("/admin/no-advisors");

        assertThat(advisors.emailHashes()).isEmpty();
        assertThat(advisors.id("advisor@example.com")).isEmpty();
    }

    /** 저장소가 공개라 목록에는 해시와 번호만 둔다. 줄의 꼴이 틀리면 그 자문위원은 조용히 일반 코칭을 받으므로 여기서 막는다. */
    @Test
    void everyListedAdvisorHasATextAndEveryTextIsListed() throws Exception {
        List<String> rows = Files.readAllLines(FOLDER.resolve("advisors.txt")).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        assertThat(rows).isNotEmpty().allMatch(line -> line.matches("[0-9a-f]{64} advisor-\\d+"));
        AdvisorFiles advisors = new AdvisorFiles("/coaching/advisors");
        assertThat(advisors.emailHashes()).hasSameSizeAs(rows);

        try (Stream<Path> files = Files.list(FOLDER)) {
            List<String> ids = files.map(file -> file.getFileName().toString()).filter(name -> !name.equals("advisors.txt"))
                    .map(name -> name.replaceFirst("(\\.en)?\\.txt$", "")).distinct().toList();
            assertThat(ids).containsExactlyInAnyOrderElementsOf(rows.stream().map(line -> line.substring(65)).distinct().toList());
        }
        assertThat(advisors.text("advisor-6", false)).as("영어로도 쓴 글").isPresent();
    }
}
