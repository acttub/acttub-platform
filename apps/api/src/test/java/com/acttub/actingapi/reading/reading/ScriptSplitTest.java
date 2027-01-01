package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * reading.script 「나누기 작업」: 글 하나를 처음부터 끝까지 나눈 결과. 가짜 대본 묶음({@code src/test/resources/script-split/})은 정답 파일과 같은 줄
 * 90% 이상·배역 목록 일치, 산문은 「대본 아님」이다.
 */
class ScriptSplitTest {
    private static final Path FIXTURES = Path.of("src/test/resources/script-split");

    private static ScriptSplit.Result split(String raw, String fileName, String title) {
        return ScriptSplit.of(title, raw, fileName == null ? "paste" : "file", fileName, false);
    }

    @Test
    void mergesSurnamedAndGivenNamesAndStripsBothHeads() {
        ScriptSplit.Result run = split("""
                김민수: 안녕.
                지수: 응.
                민수: 왜 그렇게 봐?
                지수: 그냥.
                민수: 말해 봐.
                김민수: 가자.""", null, null);

        assertThat(run.draft().characterNames()).containsExactly("민수", "지수");
        assertThat(keys(run)).containsExactly(key("dialogue", "민수", "안녕."),
                key("dialogue", "지수", "응."), key("dialogue", "민수", "왜 그렇게 봐?"),
                key("dialogue", "지수", "그냥."), key("dialogue", "민수", "말해 봐."),
                key("dialogue", "민수", "가자."));
    }

    @Test
    void keepsPlainStyleAndNumberLinesUnderANameLineAsDialogue() {
        ScriptSplit.Result run = split("""
                지혜
                오늘 왜 늦었어?

                민수
                나 이제 간다.

                지혜
                우린 그런 사이.

                민수
                119

                지혜
                나는 너를 사랑한다.

                민수
                그럼 잘 지내.""", null, null);

        assertThat(keys(run)).containsExactly(key("dialogue", "지혜", "오늘 왜 늦었어?"),
                key("dialogue", "민수", "나 이제 간다."), key("dialogue", "지혜", "우린 그런 사이."),
                key("dialogue", "민수", "119"), key("dialogue", "지혜", "나는 너를 사랑한다."),
                key("dialogue", "민수", "그럼 잘 지내."));
    }

    @Test
    void dropsActorCreditsAndKeepsMultiWordRoles() {
        ScriptSplit.Result run = split("""
                가해 학생 셋이 복도 끝을 막아선다.
                가해 학생 1 도윤 배우 어디 가? 인사도 안 하고.
                피해 학생 서아 배우 비켜 줘.
                가해 학생 1 비켜 달라고 하면 비켜 줄 것 같아?
                피해 학생 수업 늦었어.
                가해 학생 2 (지호 배우) 수업은 무슨.
                피해 학생이 가방끈을 꽉 쥔다.
                피해 학생 그만해.
                가해 학생 2 왜, 무서워?""", null, null);

        assertThat(run.draft().characterNames()).containsExactlyInAnyOrder("가해 학생 1", "피해 학생", "가해 학생 2");
        assertThat(keys(run)).contains(key("dialogue", "가해 학생 1", "어디 가? 인사도 안 하고."),
                key("dialogue", "피해 학생", "비켜 줘."), key("dialogue", "가해 학생 2", "수업은 무슨."),
                key("direction", "", "피해 학생이 가방끈을 꽉 쥔다."));
        assertThat(run.draft().lines()).noneMatch(line -> line.text().contains("배우"));
    }

    @Test
    void joinsLinesCutAtThePageWidth() {
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < 10; k++) {
            raw.append("민수 오늘은 무대가 아주 넓어 보이고 조명도 밝아서 무언가를 시작하\n");
            raw.append("고 싶은 마음이 들어.\n");
            raw.append("영희 그럼 같이 시작해 보자.\n");
        }
        ScriptSplit.Result pdf = split(raw.toString(), "play.pdf", null);
        ScriptSplit.Result pasted = split(raw.toString(), null, null);

        // 화면 폭에서 잘린 줄은 파일 종류와 상관없이 잇는다 — 「시작하」+「고 싶은…」은 띄어쓰기 없이 붙는다
        for (ScriptSplit.Result run : List.of(pdf, pasted)) {
            assertThat(run.draft().characterNames()).containsExactly("민수", "영희");
            assertThat(run.draft().lines()).anyMatch(line -> line.text().contains("시작하고 싶은 마음이 들어."));
        }
    }

    @Test
    void keepsShortLinesThatAreNotCut() {
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < 10; k++) {
            raw.append("민수 오늘은 무대가 넓어 보이는데\n");
            raw.append("영희 그럼 같이 시작해 보자\n");
        }
        ScriptSplit.Result run = split(raw.toString(), "play.txt", null);

        // 끝 부호 없이 짧게 쓴 줄이 번갈아 와도 다음 줄이 배역 머리라 잇지 않는다
        assertThat(run.draft().lines()).hasSize(20);
    }

    @Test
    void tagsForeignLines() {
        ScriptSplit.Result run = split("민수: 안녕.\n영희: I never left you.\n민수: 고맙습니다. Thank you so much.\n영희: 그래.", null, null);

        assertThat(run.draft().lines()).filteredOn(line -> line.lang() != null)
                .extracting(line -> line.lang() + "|" + line.speech())
                .containsExactly("en|null", "en|⟦ko⟧고맙습니다. ⟦en⟧Thank you so much.");
    }

    @Test
    void splitsTurnsWrittenOnOneLine() {
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < 5; k++) {
            raw.append("에이코 뭐고, 준코 너 그거 봤나?  준코 띄엄띄엄 봤다.  키요코 재밌다 아이가.\n\n");
            raw.append("준코 그래?\n\n키요코 나는 몰라.\n\n에이코 몰라도 된다.\n\n");
        }
        ScriptSplit.Result run = split(raw.toString(), null, null);

        assertThat(run.draft().characterNames()).containsExactlyInAnyOrder("에이코", "준코", "키요코");
        assertThat(keys(run)).contains(key("dialogue", "키요코", "재밌다 아이가."));
    }

    @Test
    void takesTheMonologueSpeakerFromTheTitle() {
        ScriptSplit.Result run = split("사느냐 죽느냐, 그것이 문제로다.\n\n가혹한 운명의 화살을 견디는 것이 고귀한가.", null, "햄릿 독백");

        assertThat(run.draft().characterNames()).containsExactly("햄릿");
    }

    @Test
    void turnsWordTabsIntoSpaces() {
        StringBuilder raw = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            raw.append("유현\t \t 오늘은\t어디\t가?\n미유키\t \t 그냥\t집에\t있을래.\n꾸밈없는\t얼굴로\t미유키가\t웃는다.\n");
        }
        ScriptSplit.Result run = split(raw.toString(), "play.pdf", null);

        assertThat(run.draft().characterNames()).containsExactly("유현", "미유키");
        assertThat(run.draft().lines()).noneMatch(line -> line.text().contains("\t"));
        assertThat(keys(run)).contains(key("dialogue", "유현", "오늘은 어디 가?"));
    }

    static Stream<String> fixtures() throws IOException {
        try (Stream<Path> files = Files.list(FIXTURES)) {
            return files.map(Path::getFileName).map(Path::toString).filter(name -> name.endsWith(".txt"))
                    .map(name -> name.substring(0, name.length() - 4)).sorted().toList().stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void splitsTheFixtureLikeTheExpectedFile(String name) throws IOException {
        List<String> expected = Files.readAllLines(FIXTURES.resolve(name + ".expected.tsv"));
        ScriptSplit.Result run = split(Files.readString(FIXTURES.resolve(name + ".txt")), null, null);

        if (expected.stream().anyMatch(row -> row.startsWith("failure\t"))) {
            assertThat(run.failure()).as(name + " 실패").isEqualTo(ScriptImportFailure.NOT_SCRIPT);
            return;
        }
        assertThat(run.failure()).as(name + " 실패").isNull();
        List<String> want = expected.stream().filter(row -> !row.isBlank() && !row.startsWith("title\t") && !row.startsWith("characters\t"))
                .map(row -> row.split("\t", -1)).map(f -> key(f[0], f[1], f[2])).toList();
        List<String> got = keys(run);
        int same = lcs(want, got);
        int total = Math.max(want.size(), got.size());
        assertThat((double) same / total).as("%s 같은 줄 %d/%d", name, same, total).isGreaterThanOrEqualTo(0.9);
        String characters = expected.stream().filter(row -> row.startsWith("characters\t")).findFirst().orElseThrow().split("\t")[1];
        assertThat(run.draft().characterNames()).as(name + " 배역").isEqualTo(List.of(characters.split(", ")));
    }

    /** 「종류|배역|글」. 공백은 없앤다. */
    private static String key(String kind, String speaker, String text) {
        return kind + "|" + speaker.replaceAll("\\s+", "") + "|" + text.replaceAll("\\s+", "");
    }

    private static List<String> keys(ScriptSplit.Result run) {
        ScriptDraft draft = run.draft();
        return draft.lines().stream().map(line -> key(line.kind(),
                line.characterIndex() == null ? "" : draft.characterNames().get(line.characterIndex()), line.text())).toList();
    }

    /** 두 목록의 가장 긴 공통 부분열 길이. */
    private static int lcs(List<String> a, List<String> b) {
        int[] previous = new int[b.size() + 1];
        int[] current = new int[b.size() + 1];
        for (int i = 1; i <= a.size(); i++) {
            for (int j = 1; j <= b.size(); j++) {
                current[j] = a.get(i - 1).equals(b.get(j - 1)) ? previous[j - 1] + 1 : Math.max(previous[j], current[j - 1]);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.size()];
    }
}
