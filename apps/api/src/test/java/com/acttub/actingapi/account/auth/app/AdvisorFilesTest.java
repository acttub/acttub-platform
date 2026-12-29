package com.acttub.actingapi.account.auth.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdvisorFilesTest {

    /** sha256("advisor@example.com") */
    private static final String HASH = "11d6d7223550b8edd504d86e14a4db458c8356ba1a5fceab66f5d2e387470d71";

    @TempDir
    Path folder;

    @Test
    void aMissingOrEmptyFolderMeansNobodyIsAnAdvisor() {
        for (AdvisorFiles advisors : new AdvisorFiles[] {new AdvisorFiles(folder), new AdvisorFiles(folder.resolve("없음"))}) {
            assertThat(advisors.emailHashes()).isEmpty();
            assertThat(advisors.id("advisor@example.com")).isEmpty();
            assertThat(advisors.text("advisor-1", true)).isEmpty();
        }
    }

    @Test
    void theListMapsAnEmailToTheTextsOfThatId() throws IOException {
        write("advisors.txt", "# 설명\n" + HASH + " advisor-1\n" + "c".repeat(64) + "\nnot-a-hash x\n" + "f".repeat(64) + " Bad_Id\n");
        write("advisor-1.txt", "한국어 글\n");
        write("advisor-1.en.txt", "English text\n");
        AdvisorFiles advisors = new AdvisorFiles(folder);

        assertThat(advisors.emailHashes()).containsExactly(HASH);
        assertThat(advisors.id(" Advisor@Example.com ")).contains("advisor-1");
        assertThat(advisors.id("someone@example.com")).isEmpty();
        assertThat(advisors.text("advisor-1", true)).contains("한국어 글");
        assertThat(advisors.text("advisor-1", false)).contains("English text");
    }

    /** 목록에는 남으므로 운영 조회는 그 계정을 계속 자문위원으로 센다. */
    @Test
    void anUnreadableTextLeavesTheAccountInTheList() throws IOException {
        write("advisors.txt", HASH + " advisor-1\n");
        Files.createDirectory(folder.resolve("advisor-1.txt"));
        AdvisorFiles advisors = new AdvisorFiles(folder);

        assertThat(advisors.emailHashes()).containsExactly(HASH);
        assertThat(advisors.text("advisor-1", true)).isEmpty();
    }

    private void write(String name, String text) throws IOException {
        Files.writeString(folder.resolve(name), text);
    }
}
