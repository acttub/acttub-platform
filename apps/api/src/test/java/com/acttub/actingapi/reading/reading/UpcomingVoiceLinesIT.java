package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.app.SessionLines;
import com.acttub.actingapi.reading.reading.app.SessionLines.Line;
import com.acttub.actingapi.reading.reading.app.SessionRepository;
import com.acttub.actingapi.reading.reading.app.SessionRepository.ProgressChange;
import com.acttub.actingapi.reading.reading.app.UpcomingVoiceLines;
import com.acttub.actingapi.reading.reading.domain.SessionPlan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 목소리 요청이 보는 회차. 상대 대사를 요청할 때마다 도는 길이라 문장 수를 고정한다. */
class UpcomingVoiceLinesIT extends ReadingRepositoryFixture {

    @Autowired
    UpcomingVoiceLines upcoming;

    @Autowired
    SessionRepository sessions;

    private UUID owner;
    private UUID session;
    private UUID start;
    private UUID end;

    @BeforeEach
    void setUp() {
        owner = member();
        UUID script = script(owner);
        UUID nina = character(script, "니나", 0);
        UUID kostya = character(script, "코스챠", 1);
        line(script, 1, "dialogue", kostya, "구간 앞");
        start = line(script, 2, "dialogue", nina, "안녕하세요");
        line(script, 3, "direction", null, "문을 연다");
        line(script, 4, "dialogue", kostya, "(웃으며) 왔구나");
        end = line(script, 5, "dialogue", kostya, "앉아");
        line(script, 6, "dialogue", kostya, "구간 뒤");
        session = sessions.start(owner, script, UUID.randomUUID(), new SessionPlan(List.of(nina), "read", start, end, "manual", true), now)
                .sessionId();
    }

    @Test
    @DisplayName("load: 내 회차 구간의 대사와 지금 줄을 세 문장으로 읽는다. 남의 회차·없는 회차는 null 이고 한 문장이다")
    void loadsTheLinesOfMySession() {
        SessionLines lines = upcoming.load(owner, session);
        assertThat(lines.partners()).extracting(Line::text).containsExactly("왔구나", "앉아");
        assertThat(lines.currentLineId()).isEqualTo(start);
        assertThat(upcoming.load(member(), session)).isNull();

        assertThat(statementsOf(() -> upcoming.load(owner, session)))
                .containsExactly("select reading_sessions", "select script_characters", "select script_lines");
        assertThat(statementsOf(() -> upcoming.load(owner, UUID.randomUUID()))).containsExactly("select reading_sessions");
    }

    @Test
    @DisplayName("currentLine: 지금 줄만 한 문장으로 읽는다. 끝난 회차·남의 회차는 null 이다")
    void readsOnlyTheCurrentLine() {
        assertThat(upcoming.currentLine(owner, session)).isEqualTo(start);
        sessions.saveProgress(owner, session, new ProgressChange(1, end, 1, List.of(), false), now);
        assertThat(upcoming.currentLine(owner, session)).isEqualTo(end);
        assertThat(upcoming.currentLine(member(), session)).isNull();
        assertThat(statementsOf(() -> upcoming.currentLine(owner, session))).containsExactly("select reading_sessions");

        sessions.saveProgress(owner, session, new ProgressChange(2, end, 1, List.of(), true), now);
        assertThat(upcoming.currentLine(owner, session)).isNull();
        assertThat(upcoming.load(owner, session).currentLineId()).isNull();
    }
}
