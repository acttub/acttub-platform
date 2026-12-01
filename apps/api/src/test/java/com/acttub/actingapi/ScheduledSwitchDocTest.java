package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * DB 복구 때 끌 스위치 표(docs/deploy/DEPLOY-HOME.md §7 「스위치 | 끄는 작업」)가 예약 작업과 같다.
 *
 * <p>{@code src/main/java} 에서 {@code @Scheduled} 를 단 클래스마다 그 클래스의 {@code @ConditionalOnProperty} 이름 가운데
 * 하나가 표에 있어야 한다. 이름이 여럿이면 모두 켜져야 뜨므로 하나만 꺼도 멈춘다. 표의 스위치는 모두 그런 클래스의 것이어야 한다.
 * 표에 두지 않는 클래스는 {@code scheduled-switch-exceptions.txt} 에 까닭과 만료일을 적는다.
 */
class ScheduledSwitchDocTest {

    /** Gradle 은 {@code apps/api} 에서 테스트를 돌린다. */
    private static final Path DOC = Path.of("../../docs/deploy/DEPLOY-HOME.md");

    private static final Path JAVA_ROOT = Path.of("src/main/java/com/acttub/actingapi");

    private static final Path EXCEPTIONS = Path.of("src/test/resources/scheduled-switch-exceptions.txt");

    private static final Pattern SCHEDULED = Pattern.compile("(?m)^\\s*@Scheduled\\b");

    private static final Pattern CONDITION = Pattern.compile("@ConditionalOnProperty\\s*\\(([^)]*)\\)");

    private static final Pattern NAME = Pattern.compile("\"([A-Z][A-Z0-9_]*)\"");

    private static final Pattern TABLE_HEADER = Pattern.compile("^\\s*\\|\\s*스위치\\s*\\|\\s*끄는 작업\\s*\\|\\s*$");

    private static final Pattern TABLE_ROW = Pattern.compile("^\\s*\\|\\s*`([A-Z][A-Z0-9_]*)`\\s*\\|");

    private static final Pattern EXCEPTION = Pattern.compile("^(\\w+) 만료 (\\d{4}-\\d{2}-\\d{2}) (\\S.*)$");

    @Test
    void everyScheduledJobHasItsSwitchInTheTable() throws IOException {
        Set<String> table = table();
        Set<String> excepted = exceptions().keySet();

        Map<String, Set<String>> missing = new TreeMap<>();
        scheduledClasses().forEach((type, switches) -> {
            if (!excepted.contains(type) && switches.stream().noneMatch(table::contains)) {
                missing.put(type, switches);
            }
        });

        assertThat(missing)
                .as("DEPLOY-HOME.md §7 스위치 표에 없는 예약 작업(클래스=@ConditionalOnProperty 이름). 옛 DB 로 돌 때 바깥에 영향을 주거나"
                        + " 데이터를 바꾸면 표에 스위치와 끄는 작업을 적는다. 스위치가 없거나 표에 둘 까닭이 없으면"
                        + " scheduled-switch-exceptions.txt 에 까닭과 만료일을 적는다.")
                .isEmpty();
    }

    @Test
    void everySwitchInTheTableStopsAScheduledJob() throws IOException {
        Set<String> switches = new TreeSet<>();
        scheduledClasses().values().forEach(switches::addAll);

        Set<String> stale = new TreeSet<>(table());
        stale.removeAll(switches);

        assertThat(stale)
                .as("DEPLOY-HOME.md §7 표에 있지만 어느 @Scheduled 클래스도 쓰지 않는 스위치 — 표에서 지운다")
                .isEmpty();
    }

    @Test
    void exceptionsAreStillNeeded() throws IOException {
        Map<String, Set<String>> scheduled = scheduledClasses();
        Set<String> table = table();

        exceptions().forEach((type, expires) -> {
            assertThat(scheduled).as("%s 는 이제 @Scheduled 클래스가 아니다 — scheduled-switch-exceptions.txt 에서 지운다", type)
                    .containsKey(type);
            assertThat(scheduled.get(type)).as("%s 의 스위치가 표에 있다 — scheduled-switch-exceptions.txt 에서 지운다", type)
                    .noneMatch(table::contains);
            assertThat(expires).as("%s 의 예외가 만료됐다 — 다시 보고 표에 적거나 날짜를 미룬다", type)
                    .isAfterOrEqualTo(LocalDate.now());
        });
    }

    /** 경로나 정규식이 어긋나 아무것도 못 찾고 통과하는 일을 막는다. */
    @Test
    void readsBothSides() throws IOException {
        assertThat(scheduledClasses())
                .containsEntry("AccountCleanupScheduler", Set.of("ACCOUNT_CLEANUP_ENABLED")) // 한 줄
                .containsEntry("VideoPosterScheduler", Set.of("ANALYSIS_WORKER_ENABLED", "VIDEO_POSTER_ENABLED")) // 여러 줄·여러 이름
                .containsEntry("AirbridgeLookupScheduler", Set.of()); // 스위치 없음
        assertThat(table()).contains("ANALYSIS_WORKER_ENABLED", "AUDITION_ENABLED");
    }

    /** 단순 클래스 이름 → {@code @ConditionalOnProperty} 이름. 주석의 {@code @Scheduled} 는 세지 않는다. */
    private static Map<String, Set<String>> scheduledClasses() throws IOException {
        Map<String, Set<String>> classes = new TreeMap<>();
        try (Stream<Path> files = Files.walk(JAVA_ROOT)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                if (!SCHEDULED.matcher(source).find()) {
                    continue;
                }
                Set<String> switches = new TreeSet<>();
                Matcher condition = CONDITION.matcher(source);
                while (condition.find()) {
                    Matcher name = NAME.matcher(condition.group(1));
                    while (name.find()) {
                        switches.add(name.group(1));
                    }
                }
                String fileName = file.getFileName().toString();
                classes.put(fileName.substring(0, fileName.length() - ".java".length()), switches);
            }
        }
        return classes;
    }

    /** §7 의 「스위치 | 끄는 작업」 표 첫 칸. */
    private static Set<String> table() throws IOException {
        Set<String> switches = new TreeSet<>();
        List<String> lines = Files.readAllLines(DOC, StandardCharsets.UTF_8);
        int header = -1;
        for (int i = 0; i < lines.size() && header < 0; i++) {
            if (TABLE_HEADER.matcher(lines.get(i)).matches()) {
                header = i;
            }
        }
        assertThat(header).as("DEPLOY-HOME.md 에서 「| 스위치 | 끄는 작업 |」 표를 찾지 못했다").isNotNegative();
        for (int i = header + 2; i < lines.size() && lines.get(i).trim().startsWith("|"); i++) {
            Matcher row = TABLE_ROW.matcher(lines.get(i));
            assertThat(row.find()).as("표의 줄이 「| `스위치` | 끄는 작업 |」 꼴이 아니다: %s", lines.get(i)).isTrue();
            switches.add(row.group(1));
        }
        return switches;
    }

    /** 줄 모양은 {@code <클래스> 만료 <YYYY-MM-DD> <까닭>} 이다. */
    private static Map<String, LocalDate> exceptions() throws IOException {
        Map<String, LocalDate> exceptions = new TreeMap<>();
        for (String line : Files.readAllLines(EXCEPTIONS, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            Matcher matcher = EXCEPTION.matcher(line);
            assertThat(matcher.matches()).as("「<클래스> 만료 <YYYY-MM-DD> <까닭>」 꼴이 아니다: %s", line).isTrue();
            exceptions.put(matcher.group(1), LocalDate.parse(matcher.group(2)));
        }
        return exceptions;
    }
}
