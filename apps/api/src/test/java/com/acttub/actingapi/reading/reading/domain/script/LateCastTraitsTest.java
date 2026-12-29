package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.platform.schema.CharacterAgeBand;
import com.acttub.actingapi.platform.schema.CharacterGender;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LateCastTraitsTest {

    private static ScriptDraft mecca() {
        List<String> names = List.of("미스 헬렌", "엘사", "마리우스");
        List<ScriptDraft.Line> lines = new ArrayList<>();
        lines.add(new ScriptDraft.Line(1, "scene", null, "1 막"));
        for (int i = 0; i < 40; i++) {
            lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", i % 2, "대사 " + i));
        }
        lines.add(new ScriptDraft.Line(lines.size() + 1, "direction", null, "엘사, 무력감과 패배감에 뒤덮인다."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", 1, "그만하세요."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "direction", null, "무대 뒤에서 남자 목소리: \"아무도 안 계신가?\" 마리우스, 집안으로 들어선다."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", 2, "미스 헬렌! 난 아무도 없는 줄 알았구먼."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", 0, "마리우스."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", 2, "불도 안 켜고."));
        lines.add(new ScriptDraft.Line(lines.size() + 1, "direction", null, "마리우스, 모자를 벗는다."));
        List<CharacterTraits> traits = List.of(
                new CharacterTraits(CharacterGender.FEMALE, CharacterAgeBand.SENIOR),
                new CharacterTraits(CharacterGender.FEMALE, CharacterAgeBand.YOUNG),
                CharacterTraits.UNKNOWN);
        return new ScriptDraft("메카로 가는 길", "raw", "file", names, lines, traits);
    }

    @Test
    @DisplayName("SOMA-937: 성별을 모르는 배역만 고르고, 처음 말하기 직전 지문·첫 대사와 앞 줄·이름이 든 지문을 원래 순서로 보낸다")
    void picksUnknownAndSendsEntrance() {
        ScriptDraft draft = mecca();

        assertThat(LateCastTraits.unknown(draft)).containsExactly(2);
        String excerpt = LateCastTraits.excerpt(draft, List.of(2));

        assertThat(excerpt.lines().toList()).containsExactly(
                "## 마리우스",
                "42\t[지문] 엘사, 무력감과 패배감에 뒤덮인다.",
                "43\t엘사: 그만하세요.",
                "44\t[지문] 무대 뒤에서 남자 목소리: \"아무도 안 계신가?\" 마리우스, 집안으로 들어선다.",
                "45\t마리우스: 미스 헬렌! 난 아무도 없는 줄 알았구먼.",
                "46\t미스 헬렌: 마리우스.",
                "47\t마리우스: 불도 안 켜고.",
                "48\t[지문] 마리우스, 모자를 벗는다.");
    }

    @Test
    @DisplayName("SOMA-937: 나이대만 아는 배역도 성별을 묻고, 묶음 배역과 대사가 없는 배역은 묻지 않는다")
    void asksOnlySpeakingSingleCharacters() {
        ScriptDraft base = mecca();
        List<CharacterTraits> traits = new ArrayList<>(base.characterTraits());
        traits.set(2, new CharacterTraits(null, CharacterAgeBand.ADULT));
        traits.add(CharacterTraits.UNKNOWN);
        traits.add(CharacterTraits.UNKNOWN);
        List<String> names = new ArrayList<>(base.characterNames());
        names.addAll(List.of("모두", "이웃"));
        List<ScriptDraft.Line> lines = new ArrayList<>(base.lines());
        lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", 3, "안녕!"));

        assertThat(LateCastTraits.unknown(new ScriptDraft(base.title(), "raw", "file", names, lines, traits,
                List.of(List.of(), List.of(), List.of(), List.of(0, 1, 2), List.of())))).containsExactly(2);
    }

    @Test
    @DisplayName("SOMA-670: 답은 「이름<TAB>성별<TAB>나이대」 — 글머리표·번호·이름 뒤 설명을 떼고, 목록 밖 값과 빈 칸은 모름이며, 같은 이름은 처음 줄을 쓴다")
    void parsesTheAnswer() {
        assertThat(LateCastTraits.parse("- 윤서\tf\tyoung\n2. 태오<TAB>m<TAB>adult\n멀티맨(남) - 할아버지 손님\\tm\\tsenior\n로스\t남\tchild\n윤서\tm\tsenior\n이름만\n\n"
                + "이".repeat(201) + "\tf\tyoung")).containsExactly(
                Map.entry("윤서", new CharacterTraits(CharacterGender.FEMALE, CharacterAgeBand.YOUNG)),
                Map.entry("태오", new CharacterTraits(CharacterGender.MALE, CharacterAgeBand.ADULT)),
                Map.entry("멀티맨(남)", new CharacterTraits(CharacterGender.MALE, CharacterAgeBand.SENIOR)),
                Map.entry("로스", new CharacterTraits(null, CharacterAgeBand.CHILD)),
                Map.entry("이름만", CharacterTraits.UNKNOWN));
        assertThat(LateCastTraits.parse("7번 배심원\tm\tadult\n2. 8번 배심원\tf\tadult")).containsOnlyKeys("7번 배심원", "8번 배심원");
        assertThat(LateCastTraits.parse("")).isEmpty();
    }

    @Test
    @DisplayName("보내는 글은 한 줄 1,000자, 모두 100,000자까지다 — 넘치면 대사가 적은 배역부터 묻지 않는다")
    void theExcerptIsBounded() {
        List<String> names = new ArrayList<>();
        List<ScriptDraft.Line> lines = new ArrayList<>();
        for (int character = 0; character < 6; character++) {
            names.add("배역" + character);
            for (int i = 0; i < 25; i++) lines.add(new ScriptDraft.Line(lines.size() + 1, "dialogue", character, "가".repeat(3_000)));
        }
        ScriptDraft draft = new ScriptDraft("긴 대본", "raw", "file", names, lines);

        String excerpt = LateCastTraits.excerpt(draft, LateCastTraits.unknown(draft));

        assertThat(excerpt).hasSizeLessThanOrEqualTo(100_000).contains("## 배역0", "## 배역2").doesNotContain("## 배역5");
        assertThat(excerpt.lines()).allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(1_010));
    }
}
