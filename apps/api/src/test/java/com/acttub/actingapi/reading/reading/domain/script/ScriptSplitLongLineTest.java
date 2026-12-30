package com.acttub.actingapi.reading.reading.domain.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.acttub.actingapi.platform.text.InputCharset;
import org.junit.jupiter.api.Test;

/**
 * 나누기는 받을 수 있는 어떤 글도 길이에 맞는 시간 안에 끝나고 긴 줄의 글은 사라지지 않는다(SOMA-1005). 접수는 한 줄을 {@link ScriptSplitRules#LINE_MAX} 까지
 * 받지만, 나누기가 끊긴 줄을 이어 더 길어질 수 있어 원문 한도까지 본다.
 */
class ScriptSplitLongLineTest {
    private static final String OPENING = "지수: 왔어?\n민호: 응.\n";
    private static final String ENDING = "\n지수: 끝이야.\n민호: 그래.";

    /** 정규식을 제곱으로 느리게 하는 모양들. 글자가 사라졌는지 볼 수 있게 끝에 글자를 둔다. */
    private static List<String> shapes(int length) {
        return List.of(
                "가" + " ".repeat(length) + "나",
                "-".repeat(length) + "다",
                ".".repeat(length) + "라",
                "[" + "마,".repeat(length / 2) + "바",
                "사" + " ".repeat(length) + "소리아",
                "자" + " :".repeat(length / 2) + "차",
                "-카" + " ".repeat(length) + "타");
    }

    @Test
    void aFewVeryLongLinesAreFastAndKeepTheirText() {
        ScriptDraft saved = split(shapes(12_000));

        String kept = saved.lines().stream().map(ScriptDraft.Line::text).collect(Collectors.joining("\n"));
        // 「자 :」는 배역 이름표라 바로 뒤에 이어진 쌍점 몇 개와 함께 대사 글에서 떨어진다
        assertThat(saved.characterNames()).contains("자");
        assertThat(shapes(12_000)).allMatch(line -> kept.contains(line.startsWith("자 :") ? line.substring(40) : line));
    }

    @Test
    void manyLinesJustUnderTheLimitAreFastAndKeepTheirText() {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 70; i++) {
            lines.addAll(shapes(190));
        }
        split(lines);
    }

    /** 머리와 채우는 글자와 꼬리를 모두 짝지어, 새로 더한 정규식도 함께 지킨다. */
    @Test
    void theLongestLineOfAnyShapeSplitsInTime() {
        // 「지수」는 이 대본의 배역이다. 채우는 글자의 마지막 둘은 앞 글자에 붙는 표시를 접수가 받는 데까지 붙인 글자다
        List<String> fills = List.of(" ", "\t", "\u00a0", "\u3000", "-", ":", "가", "(", ".", "가 ", "가" + "\u0301\u0327".repeat(2),
                "가" + "\u302E\uD834\uDD65".repeat(8));
        List<String> tails = List.of("", "x", ":  안녕", ") 안녕");
        List<String> heads = List.of("", "[", "(", "지수", "지수:");
        List<String> scripts = heads.stream().flatMap(head -> fills.stream().flatMap(fill -> tails.stream().map(tail -> {
            String start = OPENING + head;
            String end = tail + ENDING;
            return start + fill.repeat((ScriptRules.TEXT_MAX - start.length() - end.length()) / fill.length()) + end;
        }))).toList();

        assertThat(scripts).noneMatch(InputCharset::stacked);
        splitInTime(scripts);
    }

    /** 줄 수가 한도까지 찬 글도 같다. 이름이 하나뿐인 글부터 줄마다 다른 글까지, 이름을 적는 모양마다 본다. */
    @Test
    void theMostLinesOfAnyShapeSplitInTime() {
        List<UnaryOperator<String>> shapes = List.of(name -> name + ": 안녕", name -> name + " 안녕해", name -> name + "  안녕",
                name -> name + "\t안녕", name -> "[" + name + "] 안녕", name -> name + "/민수: 네", name -> name + "(소리): 네",
                name -> name + " 가 갔다. ", name -> name + "\n안녕하세요.", name -> name + ": 응\n모두 " + name + "요");

        splitInTime(IntStream.of(1, 900, ScriptRules.LINES_MAX).boxed().flatMap(names -> shapes.stream().map(shape -> {
            StringBuilder script = new StringBuilder();
            for (int i = 0; i < ScriptRules.LINES_MAX; i++) {
                String line = shape.apply(name(i % names)) + "\n";
                if (script.length() + line.length() > ScriptRules.TEXT_MAX || (i + 1) * line.lines().count() > ScriptRules.LINES_MAX) {
                    break;
                }
                script.append(line);
            }
            return script.toString();
        })).toList());
    }

    /** 번호마다 다른 세 글자 이름. */
    private static String name(int number) {
        return new String(new char[] {(char) ('가' + number / 100 * 28), (char) ('나' + number / 10 % 10 * 28), (char) ('다' + number % 10 * 28)});
    }

    /**
     * 글마다 그 스레드가 쓴 시간이, 한도의 10분의 1 인 보통 대본을 나눈 시간의 50배(길이에 견줘 5배) 안인지 본다. 초로 정하면 느린 CI 기계에서는
     * 멀쩡한 나누기도 넘는다. 짧은 글에 견주므로 글이 길수록 시간이 제곱으로 느는 정규식은 어떤 기계에서도 넘는다. 여러 글을 함께 나누면
     * 코어와 메모리를 나눠 써 시간이 몇 배로 늘어나, 넘은 글만 혼자 네 번까지 다시 잰다.
     */
    private static void splitInTime(List<String> scripts) {
        assertThat(scripts).noneMatch(ScriptRules::tooLong);
        String usual = "지수: 왔어?\n민호: 응.\n".repeat(ScriptRules.LINES_MAX / 20);
        long limit = 50 * IntStream.range(0, 30).mapToLong(again -> nanos(usual)).min().orElseThrow();
        List<String> slow = scripts.parallelStream().filter(raw -> nanos(raw) > limit).toList();
        assertThat(slow.stream().filter(raw -> IntStream.range(0, 4).noneMatch(again -> nanos(raw) <= limit))
                .map(raw -> raw.length() + "자: " + raw.substring(0, 40)).findFirst())
                .as("%dms 를 넘은 글", Duration.ofNanos(limit).toMillis()).isEmpty();
    }

    /** 이 글을 나누는 데 이 스레드가 쓴 시간. */
    private static long nanos(String raw) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long started = threads.getCurrentThreadCpuTime();
        ScriptSplit.of(null, raw, "paste", null, false);
        return threads.getCurrentThreadCpuTime() - started;
    }

    private static ScriptDraft split(List<String> longLines) {
        String raw = OPENING + String.join("\n", longLines) + ENDING;
        assertThat(raw.length()).isLessThan(100_000);
        return assertTimeoutPreemptively(Duration.ofSeconds(60), () -> ScriptSplit.of("제목", raw, "paste", null, false)).draft();
    }
}
