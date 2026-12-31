package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import tools.jackson.databind.ObjectMapper;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 무료 대본 3개 보관(SOMA-818) — 한도가 걸리면 저장 한도를 3으로 넘기고 넘으면 403 free_script_limit. */
class FreeScriptLimitTest {
    final Scripts scripts = mock(Scripts.class);
    final ScriptImports imports = mock(ScriptImports.class);
    final CanonicalJson canonical = new CanonicalJson(new ObjectMapper());
    final Clock clock = Clock.fixed(Instant.parse("2026-10-23T01:00:00Z"), ZoneOffset.UTC);
    final UUID user = UUID.randomUUID();
    final ScriptDraft draft = new ScriptDraft("옥상, 밤", "원문", "paste", List.of("철수"),
            List.of(new ScriptDraft.Line(1, "dialogue", 0, "안녕")));

    @Test
    @DisplayName("직접 저장 — 한도가 걸리면 3개 한도로 저장하고, 넘으면 403 free_script_limit")
    void directSave() {
        when(scripts.create(eq(user), any(), anyString(), any(), anyInt()))
                .thenReturn(new Scripts.Creation(null, false, Scripts.Outcome.OVER_LIMIT));
        ScriptService limited = new ScriptService(scripts, null, canonical, clock, id -> true);
        assertThatThrownBy(() -> limited.create(user, false, UUID.randomUUID(), draft))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("free_script_limit"));
        verify(scripts).create(eq(user), any(), anyString(), any(), eq(3));

        ScriptService free = new ScriptService(scripts, null, canonical, clock, ScriptPlan.UNLIMITED);
        assertThatThrownBy(() -> free.create(user, false, UUID.randomUUID(), draft)).hasMessageContaining("script_limit")
                .hasMessageNotContaining("free_script_limit");
    }

    @Test
    @DisplayName("나누기 요청 — 한도가 걸리면 넘을 때 403 free_script_limit")
    void importRequest() {
        when(imports.consent(user)).thenReturn("granted");
        when(imports.start(eq(user), any(), anyString(), any(), eq(new ScriptImports.Limits(3, 20)), any()))
                .thenReturn(new ScriptImports.Requested(null, null, ScriptImports.Outcome.OVER_SCRIPT_LIMIT));
        ScriptImportService service = new ScriptImportService(imports, null, canonical, clock, id -> true, new RecordingFailureReporter());
        assertThatThrownBy(() -> service.request(user, false, UUID.randomUUID(),
                new ScriptImportService.Submission("제목", "철수: 안녕", "paste", false, false, null)))
                .hasMessageContaining("free_script_limit");
    }
}
