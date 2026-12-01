package com.acttub.actingapi.feature.consent.adapter;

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

/** manifest 의 재동의 일정은 처음 쓸 때 한 번 읽어 두고, 못 읽으면 그 요청만 실패한다. */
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
    void readsTheScheduleOnceAndKeepsIt() throws Exception {
        manifest("2026-12-28T00:00:00+09:00");
        DeployedReconsentSchedule schedule = schedule(false);

        assertThat(schedule.reconsentFrom("terms", "v2"))
                .as("정본(앞 항목)의 일정")
                .isEqualTo(Instant.parse("2026-12-27T15:00:00Z"));
        assertThat(schedule.reconsentFrom("privacy", "v1")).isNull();
        assertThat(schedule.reconsentFrom("terms", "v1")).isNull();

        manifest("2030-01-01T00:00:00+09:00");
        assertThat(schedule.reconsentFrom("terms", "v2"))
                .as("실행 중에 바뀐 파일은 다시 띄워야 반영된다")
                .isEqualTo(Instant.parse("2026-12-27T15:00:00Z"));
    }

    @Test
    void anUnreadableManifestFailsThatRequestAndIsReadAgainNextTime() throws Exception {
        DeployedReconsentSchedule schedule = schedule(false);

        assertThatThrownBy(() -> schedule.reconsentFrom("terms", "v2"))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("consent manifest is unreadable");
        Files.writeString(directory.resolve("manifest.json"), "{not json");
        assertThatThrownBy(() -> schedule.reconsentFrom("terms", "v2"))
                .isInstanceOf(UncheckedIOException.class)
                .hasMessage("consent manifest is unreadable");

        manifest("2026-12-28T00:00:00+09:00");
        assertThat(schedule.reconsentFrom("terms", "v2")).isEqualTo(Instant.parse("2026-12-27T15:00:00Z"));
    }

    @Test
    void disabledMeansNoSchedule() throws Exception {
        manifest("2026-12-28T00:00:00+09:00");

        assertThat(schedule(true).reconsentFrom("terms", "v2")).isNull();
    }
}
