package com.acttub.actingapi.reading.reading.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.CharacterGender;
import com.acttub.actingapi.reading.reading.app.SessionLines.Dialogue;
import com.acttub.actingapi.reading.reading.app.SessionLines.Line;
import com.acttub.actingapi.reading.reading.app.SessionLines.Role;
import org.junit.jupiter.api.Test;

/** 서버가 미리 만들 상대 대사와 지금 줄까지의 거리를 앱과 같은 규칙으로 고른다. */
class SessionLinesTest {
    private final UUID me = UUID.randomUUID();
    private final UUID jiho = UUID.randomUUID();
    private final UUID mina = UUID.randomUUID();
    private final UUID together = UUID.randomUUID();
    private final List<Role> roles = List.of(
            new Role(me, "F2", null, List.of()),
            new Role(jiho, "M1", null, List.of()),
            new Role(mina, "F1", null, List.of()),
            new Role(together, "M3", null, List.of(me, jiho)));
    private final List<Dialogue> dialogues = new ArrayList<>();

    private UUID say(UUID who, String text) {
        return say(who, text, null);
    }

    private UUID say(UUID who, String text, String speech) {
        dialogues.add(new Dialogue(UUID.randomUUID(), who, text, speech));
        return dialogues.getLast().id();
    }

    private SessionLines lines(UUID current) {
        return SessionLines.of(roles, dialogues, List.of(me), current);
    }

    private static List<Line> after(SessionLines lines, String text, String preset) {
        return lines.after(lines.indexOf(new Line(text, preset)), 3);
    }

    private static Integer ahead(SessionLines lines, String text, String preset) {
        return lines.ahead(lines.indexOf(new Line(text, preset)), lines.currentLineId());
    }

    @Test
    void picksFollowingPartnerLinesWithTheirVoices() {
        say(jiho, "하나");
        say(me, "내 대사");
        say(jiho, "둘");
        say(mina, "셋");
        say(together, "같이 말하는 줄");
        say(jiho, "넷");
        say(jiho, "다섯");
        // 내 줄·나를 포함한 묶음 배역 줄은 앱도 읽지 않는다.
        assertThat(after(lines(null), "하나", "M1")).containsExactly(new Line("둘", "M1"), new Line("셋", "F1"), new Line("넷", "M1"));
    }

    @Test
    void voicesAreAssignedOverTheWholeCastWhenNotPicked() {
        UUID auto = UUID.randomUUID();
        List<Role> cast = List.of(new Role(me, null, CharacterGender.FEMALE, List.of()), new Role(auto, null, CharacterGender.FEMALE, List.of()));
        say(auto, "하나");
        SessionLines lines = SessionLines.of(cast, dialogues, List.of(me), null);
        assertThat(lines.partners()).as("첫 여자 자리는 내 배역이 쓴다").containsExactly(new Line("하나", "F2"));
    }

    @Test
    void returnsNothingWhenTheRequestedLineIsNotFound() {
        say(jiho, "하나");
        say(jiho, "둘");
        assertThat(after(lines(null), "없는 줄", "M1")).isEmpty();
        // 글이 같아도 목소리가 다르면 다른 줄이다.
        assertThat(after(lines(null), "하나", "F1")).isEmpty();
    }

    @Test
    void matchesTheTextTheAppSends() {
        say(jiho, "(웃으며) \"정말?\"");
        say(jiho, "그래 (작게)");
        assertThat(after(lines(null), "정말?", "M1")).containsExactly(new Line("그래", "M1"));
    }

    @Test
    void skipsLinesReadInSeveralLanguagePartsAndLinesWithoutSound() {
        say(jiho, "하나");
        say(jiho, "Hello 반가워", "\u27E6en\u27E7Hello \u27E6ko\u27E7반가워");
        say(jiho, "(문을 닫는다)");
        say(jiho, "둘");
        assertThat(after(lines(null), "하나", "M1")).containsExactly(new Line("둘", "M1"));
    }

    // ── 지금 줄까지의 거리 ──

    @Test
    void countsPartnerLinesFromTheCurrentLine() {
        UUID current = say(me, "내 대사");
        say(jiho, "하나");
        say(together, "같이 말하는 줄");
        say(mina, "둘");
        say(me, "또 내 대사");
        say(jiho, "셋");
        // 내 줄·묶음 배역 줄은 세지 않는다.
        assertThat(ahead(lines(current), "하나", "M1")).isZero();
        assertThat(ahead(lines(current), "둘", "F1")).isEqualTo(1);
        assertThat(ahead(lines(current), "셋", "M1")).isEqualTo(2);
    }

    @Test
    void passedLinesAreZeroAndUnknownLinesAreNull() {
        say(jiho, "하나");
        UUID current = say(jiho, "둘");
        say(jiho, "셋");
        assertThat(ahead(lines(current), "하나", "M1")).isZero();
        assertThat(ahead(lines(current), "없는 줄", "M1")).isNull();
        // 목소리가 다르면 다른 줄이다.
        assertThat(ahead(lines(current), "셋", "F1")).isNull();
        // 지금 줄이 구간에 없거나 끝난 회차면 모른다.
        assertThat(ahead(lines(UUID.randomUUID()), "셋", "M1")).isNull();
        assertThat(ahead(lines(null), "셋", "M1")).isNull();
    }

    @Test
    void repeatedTextUsesTheNearestPlaceAhead() {
        say(jiho, "네");
        UUID current = say(jiho, "하나");
        say(jiho, "둘");
        say(jiho, "네");
        say(jiho, "셋");
        assertThat(ahead(lines(current), "네", "M1")).isEqualTo(2);
        assertThat(after(lines(current), "네", "M1")).as("뒤 줄도 그 자리에서 고른다").containsExactly(new Line("셋", "M1"));
    }

    // ── 줄 하나 ──

    @Test
    void aLineIsFoundByIdWithItsPartsAndMyLinesToo() {
        UUID mine = say(me, "내 대사 (작게)");
        UUID mixed = say(jiho, "Hello 반가워", "\u27E6en\u27E7Hello \u27E6ko\u27E7(웃으며) 반가워");
        SessionLines lines = lines(mine);
        assertThat(lines.line(mine, 0)).isEqualTo(new Line("내 대사", "F2"));
        assertThat(lines.line(mixed, 0)).isEqualTo(new Line("Hello", "M1"));
        assertThat(lines.line(mixed, 1)).isEqualTo(new Line("반가워", "M1"));
        assertThat(lines.line(mixed, 2)).isNull();
        assertThat(lines.line(mixed, -1)).isNull();
        assertThat(lines.line(UUID.randomUUID(), 0)).isNull();
    }

    // ── 상대 대사 전부 ──

    @Test
    void partnersListsEveryPartnerLineWithSound() {
        say(jiho, "하나");
        say(me, "내 대사");
        say(mina, "(웃으며) 둘");
        say(together, "같이 말하는 줄");
        say(jiho, "(문을 닫는다)");
        say(jiho, "شكرا", "\u27E6ar\u27E7شكرا");
        assertThat(lines(null).partners()).containsExactly(new Line("하나", "M1"), new Line("둘", "F1"), new Line("شكرا", "M1"));
    }

    @Test
    void partnersGivesUpOnLinesReadInParts() {
        say(jiho, "하나");
        say(mina, "Hello 안녕", "\u27E6en\u27E7Hello\u27E6ko\u27E7안녕");
        assertThat(lines(null).partners()).isNull();
    }
}
