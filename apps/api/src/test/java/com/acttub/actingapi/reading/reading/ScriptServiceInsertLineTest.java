package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.UUID;

import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.reading.reading.Scripts.LineEditOutcome;
import com.acttub.actingapi.reading.reading.Scripts.LinePatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 줄 아래에 추가(SOMA-816) — 저장소의 결과를 사유 코드로 옮기는 규칙. */
class ScriptServiceInsertLineTest {

    private final Scripts scripts = mock(Scripts.class);
    private final ScriptService service = new ScriptService(scripts, mock(ReadingRecordingCleanup.class), null, Clock.systemUTC(), ScriptPlan.UNLIMITED);
    private final UUID user = UUID.randomUUID();
    private final UUID script = UUID.randomUUID();
    private final UUID line = UUID.randomUUID();
    private final UUID character = UUID.randomUUID();

    @Test
    @DisplayName("없는 대본이면 404 script_not_found")
    void missingScriptIsNotFound() {
        when(scripts.insertLineAfter(user, script, line, new LinePatch("direction", null, null, "x"))).thenReturn(null);
        assertThatThrownBy(() -> service.insertLineAfter(user, script, line, new LinePatch("direction", null, null, "x")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("script_not_found"));
    }

    @Test
    @DisplayName("없는 줄은 404 line_not_found, 배역 규칙 위반은 422 invalid_line")
    void lineOutcomesBecomeReasonCodes() {
        when(scripts.insertLineAfter(user, script, line, new LinePatch("dialogue", character, null, "x"))).thenReturn(LineEditOutcome.LINE_NOT_FOUND);
        assertThatThrownBy(() -> service.insertLineAfter(user, script, line, new LinePatch("dialogue", character, null, "x")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("line_not_found"));
        when(scripts.insertLineAfter(user, script, line, new LinePatch("dialogue", null, null, "x"))).thenReturn(LineEditOutcome.INVALID_LINE);
        assertThatThrownBy(() -> service.insertLineAfter(user, script, line, new LinePatch("dialogue", null, null, "x")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("invalid_line"));
    }

    @Test
    @DisplayName("닫힌 계정이면 403 account_deactivated")
    void closedOwnerIsForbidden() {
        when(scripts.insertLineAfter(user, script, line, new LinePatch("direction", null, null, "x"))).thenThrow(new Scripts.OwnerNotActive());
        assertThatThrownBy(() -> service.insertLineAfter(user, script, line, new LinePatch("direction", null, null, "x")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("account_deactivated"));
    }
}
