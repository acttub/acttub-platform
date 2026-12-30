package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.reading.reading.domain.script.SplitRows.Kind;
import com.acttub.actingapi.reading.reading.domain.script.SplitRows.Row;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SplitRowsTest {

    @Test
    @DisplayName("SOMA-663 M8 부분 D: 줄 전체를 배역 칸에 쓴 문장은 이름이 아니다 — 배역 이름으로 시작하면 그 배역, 아니면 앞 대사에 잇는다")
    void readsWholeSentenceSpeakerAsDialogue() {
        List<NumberedLine> lines = List.of(new NumberedLine(1, "김순경: 여기 쓰세요."), new NumberedLine(2, "누가 대신 써넣었는지도 모르고요."),
                new NumberedLine(3, "우리 가족이 나중에 알게 된 건"), new NumberedLine(4, "리틀이네즈 유명세 있는 사람은 전부 저래요?"),
                new NumberedLine(5, "리틀이네즈  그래."), new NumberedLine(6, "LOMOV."), new NumberedLine(7, "여자 방송기자 (소리)"),
                new NumberedLine(8, "다같이 : 온새미로 파이팅!"));
        Map<Integer, Row> rows = new HashMap<>(Map.of(
                1, new Row(1, Kind.DIALOGUE, "김순경", "김순경: "),
                2, new Row(2, Kind.DIALOGUE, "누가 대신 써넣었는지도 모르고요.", "누가 대신 써넣었는지도 모르고요."),
                3, new Row(3, Kind.DIALOGUE, "", ""),
                4, new Row(4, Kind.DIALOGUE, "리틀이네즈 유명세 있는 사람은 전부 저래요?", ""),
                5, new Row(5, Kind.DIALOGUE, "리틀이네즈", "리틀이네즈  "),
                6, new Row(6, Kind.DIALOGUE, "LOMOV.", "LOMOV."),
                7, new Row(7, Kind.DIALOGUE, "여자 방송기자 (소리)", "여자 방송기자 (소리)"),
                8, new Row(8, Kind.DIALOGUE, "다같이 : 온새미로 파이팅!", "")));
        SplitRows.fillSpeakers(lines, rows);

        assertThat(rows.get(2)).isEqualTo(new Row(2, Kind.DIALOGUE, "김순경", ""));
        assertThat(rows.get(3).speaker()).isEqualTo("김순경");
        assertThat(rows.get(4)).isEqualTo(new Row(4, Kind.DIALOGUE, "리틀이네즈", "리틀이네즈 "));
        assertThat(rows.get(8)).isEqualTo(new Row(8, Kind.DIALOGUE, "다같이", "다같이 : "));
        // 한 낱말 이름 줄과 문장 끝 부호가 없는 이름 줄은 그대로다
        assertThat(rows.get(6).speaker()).isEqualTo("LOMOV.");
        assertThat(rows.get(7).speaker()).isEqualTo("여자 방송기자 (소리)");
    }

    @Test
    @DisplayName("SOMA-663: 배역 빈 대사는 줄 앞의 아는 이름, 아니면 무시 줄만 건너 바로 앞 대사나 이름 줄의 배역으로 채우고, 못 채우면 뺀다")
    void fillsSpeakerlessDialogueFromTheLineBefore() {
        List<NumberedLine> lines = List.of(
                new NumberedLine(1, "윤서"),
                new NumberedLine(2, "여기 있을 줄"),
                new NumberedLine(3, "알았어."),
                new NumberedLine(5, "태오: 어떻게 알았어."),
                new NumberedLine(6, "(사이)"),
                new NumberedLine(7, "그냥."),
                new NumberedLine(8, "- 3 -"),
                new NumberedLine(9, "알았지."),
                new NumberedLine(10, "나  간다."),
                new NumberedLine(11, "태오  간다."),
                new NumberedLine(12, "나 갈래."),
                new NumberedLine(13, "태오: 같이 가."),
                new NumberedLine(14, "나\t응."),
                new NumberedLine(15, "(퇴장)"),
                new NumberedLine(16, "윤서"),
                new NumberedLine(17, "잘 가."));
        Map<Integer, Row> rows = new HashMap<>();
        for (Row row : List.of(
                new Row(1, Kind.IGNORE, "", ""),
                new Row(2, Kind.DIALOGUE, "윤서", ""),
                new Row(3, Kind.DIALOGUE, "", ""),
                new Row(5, Kind.DIALOGUE, "", ""),
                new Row(6, Kind.DIRECTION, "", ""),
                new Row(7, Kind.DIALOGUE, "", ""),
                new Row(8, Kind.IGNORE, "", ""),
                new Row(9, Kind.DIALOGUE, "", ""),
                new Row(10, Kind.DIALOGUE, "", ""),
                new Row(11, Kind.DIALOGUE, "", ""),
                new Row(12, Kind.DIALOGUE, "", ""),
                new Row(13, Kind.DIALOGUE, "태오", "태오: "),
                new Row(14, Kind.DIALOGUE, "", ""),
                new Row(15, Kind.DIRECTION, "", ""),
                new Row(16, Kind.IGNORE, "", ""),
                new Row(17, Kind.DIALOGUE, "", ""),
                new Row(20, Kind.DIALOGUE, "나", ""))) {
            rows.put(row.no(), row);
        }

        SplitRows.fillSpeakers(lines, rows);

        assertThat(rows.get(3).speaker()).isEqualTo("윤서");
        assertThat(rows.get(5).speaker()).isEqualTo("태오");
        assertThat(rows).doesNotContainKeys(7, 9);
        assertThat(rows.get(10).speaker()).isEqualTo("나");
        assertThat(rows.get(11).speaker()).isEqualTo("태오");
        assertThat(rows.get(14).speaker()).isEqualTo("나");
        assertThat(rows.get(12).speaker()).as("이름 뒤 공백 한 칸은 머리로 보지 않고 앞 대사에 잇는다").isEqualTo("태오");
        assertThat(rows.get(17).speaker()).as("블록 형식의 이름 줄").isEqualTo("윤서");
    }

    @Test
    @DisplayName("SOMA-663 M3: 원문에 없는 화자 이름은 줄 머리·줄을 시작하는 배역·위 이름 줄 순으로 원문 이름으로 바꾸고, 이어지는 줄은 같은 이름의 근거를 따른다")
    void groundsSpeakersMissingFromTheSource() {
        List<NumberedLine> lines = NumberedLine.of("""
                칼리아예프 나를 모욕했어.
                [삼십팔] 혹시 짐승이 훔친게 아냐?
                학생 3
                아, 미안. 친구가 온대.
                칼리아예프 그렇지.
                정말이야.
                JIM/SAND 헤에이!
                JIMMY 잘 지내?
                [운전자기 (목소리) 저기요!""");
        Map<Integer, Row> rows = new HashMap<>(Map.of(1, new Row(1, Kind.DIALOGUE, "칼리아예프", "칼리아예프 "),
                2, new Row(2, Kind.DIALOGUE, "죄인 삼십팔 번", "[삼십팔] "), 3, new Row(3, Kind.IGNORE, "", ""),
                4, new Row(4, Kind.DIALOGUE, "student 3", ""), 5, new Row(5, Kind.DIALOGUE, "이반 Калияев", ""),
                6, new Row(6, Kind.DIALOGUE, "이반 Калияев", ""), 7, new Row(7, Kind.DIALOGUE, "JIMMY/SAND", "JIM/SAND "),
                8, new Row(8, Kind.DIALOGUE, "JIMMY", "JIMMY "), 9, new Row(9, Kind.DIALOGUE, "운전자 1", "")));

        SplitRows.ground(lines, rows);

        assertThat(rows.get(2).speaker()).isEqualTo("삼십팔");
        assertThat(rows.get(4).speaker()).isEqualTo("학생 3");
        assertThat(rows.get(5).speaker()).isEqualTo("칼리아예프");
        assertThat(rows.get(6).speaker()).as("근거 없는 이어지는 줄").isEqualTo("칼리아예프");
        assertThat(rows.get(7).speaker()).as("함께 말하는 화자는 이름마다 본다 — SAND 는 SANDRINE 이 아니어도 원문 글자다").isEqualTo("JIMMY/SAND");
        assertThat(rows.get(8).speaker()).isEqualTo("JIMMY");
        assertThat(rows.get(9).speaker()).as("근거가 없으면 그대로 — 조립이 원문 머리로 바로잡는다").isEqualTo("운전자 1");
    }

    @Test
    @DisplayName("SOMA-709 4번: 효과음 표기·괄호로만 된 화자는 배역이 아니라 지문이다. 괄호 안이 아는 배역이면 둔다")
    void soundCuesAreDirections() {
        Map<Integer, Row> rows = new HashMap<>();
        rows.put(1, new Row(1, Kind.DIALOGUE, "(음 향)", "(음 향) "));
        rows.put(2, new Row(2, Kind.DIALOGUE, "효과음", "효과음: "));
        rows.put(3, new Row(3, Kind.DIALOGUE, "(천둥)", "(천둥) "));
        rows.put(4, new Row(4, Kind.DIALOGUE, "철수", "철수: "));
        rows.put(5, new Row(5, Kind.DIALOGUE, "(철수)", "(철수) "));
        rows.put(6, new Row(6, Kind.DIALOGUE, "(NA)", "(NA) "));
        rows.put(7, new Row(7, Kind.DIALOGUE, "(목소리)", "(목소리) "));

        SplitRows.sounds(rows);

        assertThat(rows.get(1)).isEqualTo(new Row(1, Kind.DIRECTION, "", ""));
        assertThat(rows.get(2)).isEqualTo(new Row(2, Kind.DIRECTION, "", ""));
        assertThat(rows.get(3)).isEqualTo(new Row(3, Kind.DIRECTION, "", ""));
        assertThat(rows.get(4).kind()).isEqualTo(Kind.DIALOGUE);
        assertThat(rows.get(5).kind()).isEqualTo(Kind.DIALOGUE);
        assertThat(rows.get(6).kind()).as("내레이션 표시").isEqualTo(Kind.DIALOGUE);
        assertThat(rows.get(7).kind()).as("화면 밖 목소리는 들리는 말").isEqualTo(Kind.DIALOGUE);
    }
}
