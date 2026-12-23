package com.acttub.actingapi.account.consent.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

class DeployedReconsentScheduleTest {
    @TempDir
    Path directory;

    private DeployedReconsentSchedule schedule(boolean disabled) {
        return new DeployedReconsentSchedule(
                JsonMapper.builder().build(), new DefaultResourceLoader(), directory.toString(), disabled);
    }

    private void manifest(String reconsentFrom) throws Exception {
        Files.writeString(directory.resolve("manifest.json"), """
                [{"file":"terms_v2.md","type":"terms","version":"v2","locale":"ko","title":"이용약관",
                  "required":true,"reconsentFrom":"%s"},
                 {"file":"terms_v2_en.md","type":"terms","version":"v2","locale":"en","title":"Terms",
                  "required":true,"reconsentFrom":"2099-01-01T00:00:00+09:00"},
                 {"file":"privacy_v1.md","type":"privacy","version":"v1","locale":"ko","title":"개인정보",
                  "required":true}]
                """.formatted(reconsentFrom));
    }

    @Test
    void readsTheManifestAtStartupAndNeverWhileAnswering() throws Exception {
        manifest("2026-12-28T00:00:00+09:00");
        DeployedReconsentSchedule schedule = schedule(false);
        // 요청이 파일을 읽으면 여기서부터 실패한다.
        Files.delete(directory.resolve("manifest.json"));

        assertThat(schedule.reconsentFrom("terms", "v2"))
                .as("정본(앞 항목)의 일정")
                .isEqualTo(Instant.parse("2026-12-27T15:00:00Z"));
        assertThat(schedule.reconsentFrom("privacy", "v1")).isNull();
        assertThat(schedule.reconsentFrom("terms", "v1")).isNull();
    }

    @Test
    void anUnreadableManifestStopsTheStartup() throws Exception {
        assertThatThrownBy(() -> schedule(false))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("consent manifest is unreadable");

        Files.writeString(directory.resolve("manifest.json"), "{not json");
        assertThatThrownBy(() -> schedule(false))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("consent manifest is unreadable");
    }

    @Test
    void disabledMeansNoSchedule() {
        assertThat(schedule(true).reconsentFrom("terms", "v2")).isNull();
    }
}
