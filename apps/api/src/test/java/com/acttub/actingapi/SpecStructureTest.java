package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 기능 스펙 파일(docs/specs/&lt;영역&gt;/&lt;기능&gt;.md)이 docs/specs/README.md 「쓰는 법」의 틀을 따른다.
 *
 * <ul>
 *   <li>첫 줄이 {@code # <영역>.<기능> <이름>} 이고 영역·기능이 폴더·파일 이름과 같다.</li>
 *   <li>첫 절 앞에 {@code - 도입:} 줄이 있다.</li>
 *   <li>필수 절({@link #REQUIRED})이 모두 이 순서로 있다. 다른 절은 사이사이 더해도 된다.</li>
 * </ul>
 * 절을 빼고 쓴 스펙이 다섯 번 들어왔다. 아직 채우지 못한 파일은 {@code spec-structure-exceptions.txt} 에 까닭과 만료일을 적는다.
 *
 * <p>README.md 의 기능 표가 영역 폴더의 기능 파일을 하나도 빼지 않고 id 그대로 가리키는지도 본다. 새 스펙을 표에 넣지 않은 것이
 * 네 번 들어왔다(config·voice-coaching·admin-ops, 지운 voice-feedback).
 */
@Tag("docs")
class SpecStructureTest {

    /** Gradle 은 {@code apps/api} 에서 테스트를 돌린다. */
    private static final Path SPECS = Path.of("../../docs/specs");

    private static final Path EXCEPTIONS = Path.of("src/test/resources/spec-structure-exceptions.txt");

    static final List<String> REQUIRED = List.of("기능", "입력·출력", "상태", "규칙·제약", "예외", "검증 방법", "범위 밖");

    private static final Pattern TITLE = Pattern.compile("^# ([a-z]+(?:-[a-z]+)*)\\.([a-z]+(?:-[a-z]+)*) \\S");

    private static final Pattern EXCEPTION = Pattern.compile("^(\\S+\\.md) 만료 (\\d{4}-\\d{2}-\\d{2}) (\\S.*)$");

    private static final Path README = SPECS.resolve("README.md");

    /** 기능 표 칸 안의 {@code [<영역>.<기능> <이름>](<영역>/<기능>.md)}. */
    private static final Pattern TABLE_LINK = Pattern.compile("\\[([a-z-]+\\.[a-z-]+) [^\\]]+\\]\\(([a-z-]+/[a-z-]+\\.md)\\)");

    @Test
    void everyFeatureSpecFollowsTheTemplate() throws IOException {
        Map<String, LocalDate> excepted = exceptions();
        Map<String, List<String>> problems = new TreeMap<>();
        features().forEach((file, lines) -> {
            List<String> found = problems(file, lines);
            if (!found.isEmpty() && !excepted.containsKey(file)) {
                problems.put(file, found);
            }
        });

        assertThat(problems)
                .as("docs/specs/README.md 「쓰는 법」의 틀과 다르다. 다루는 것이 없는 절도 지우지 않고 「없음」이라고 쓴다."
                        + " 지금 채울 수 없으면 spec-structure-exceptions.txt 에 까닭과 만료일을 적는다.")
                .isEmpty();
    }

    @Test
    void exceptionsAreStillNeeded() throws IOException {
        Map<String, List<String>> features = features();
        exceptions().forEach((file, expires) -> {
            assertThat(features).as("%s 는 기능 스펙이 아니다 — spec-structure-exceptions.txt 에서 지운다", file).containsKey(file);
            assertThat(problems(file, features.get(file)))
                    .as("%s 는 이제 틀을 따른다 — spec-structure-exceptions.txt 에서 지운다", file).isNotEmpty();
            assertThat(expires).as("%s 의 예외가 만료됐다 — 절을 채우거나 날짜를 미룬다", file)
                    .isAfterOrEqualTo(LocalDate.now());
        });
    }

    @Test
    void featureTableListsEveryFeatureFile() throws IOException {
        Map<String, String> table = tableLinks(Files.readAllLines(README, StandardCharsets.UTF_8));
        assertThat(table.keySet())
                .as("docs/specs/README.md 기능 표가 영역 폴더의 기능 파일과 다르다. 새 스펙은 표의 영역 칸에"
                        + " [<영역>.<기능> <이름>](<영역>/<기능>.md) 로 넣고, 지운 스펙은 표에서도 지운다")
                .containsExactlyInAnyOrderElementsOf(features().keySet());
        table.forEach((file, id) -> assertThat(id).as("기능 표의 %s 링크 글자 id 가 파일 자리와 다르다", file)
                .isEqualTo(file.substring(0, file.length() - ".md".length()).replace('/', '.')));
    }

    /** 경로가 어긋나 아무것도 못 읽고 통과하는 일을 막는다. */
    @Test
    void readsTheSpecs() throws IOException {
        Map<String, List<String>> features = features();
        assertThat(features).containsKey("account/login.md").doesNotContainKey("account/README.md");
        assertThat(problems("account/login.md", features.get("account/login.md"))).isEmpty();
        assertThat(tableLinks(Files.readAllLines(README, StandardCharsets.UTF_8))).containsEntry("account/login.md", "account.login");
        assertThat(tableLinks(List.of("| [계정](account/README.md) | [account.login 로그인](account/login.md)<br>[account.logout 로그아웃](account/logout.md) |",
                "[account.guest 체험](account/guest.md) 는 표 밖이다")))
                .containsOnlyKeys("account/login.md", "account/logout.md");
        assertThat(problems("account/login.md", List.of("# account.logout 로그아웃", "## 기능", "## 상태", "## 입력·출력")))
                .containsExactly("첫 줄의 id 가 파일 자리(account.login)와 다르다", "- 도입: 줄이 없다",
                        "빠진 절: 규칙·제약, 예외, 검증 방법, 범위 밖", "필수 절의 순서가 다르다: 기능, 상태, 입력·출력");
    }

    static List<String> problems(String file, List<String> lines) {
        List<String> problems = new ArrayList<>();
        String expectedId = file.substring(0, file.length() - ".md".length()).replace('/', '.');
        Matcher title = TITLE.matcher(lines.isEmpty() ? "" : lines.get(0));
        if (!title.find() || !expectedId.equals(title.group(1) + "." + title.group(2))) {
            problems.add("첫 줄의 id 가 파일 자리(" + expectedId + ")와 다르다");
        }
        List<String> headings = lines.stream().filter(line -> line.startsWith("## ")).map(line -> line.substring(3).strip()).toList();
        List<String> head = lines.stream().takeWhile(line -> !line.startsWith("## ")).toList();
        if (head.stream().noneMatch(line -> line.startsWith("- 도입:"))) {
            problems.add("- 도입: 줄이 없다");
        }
        List<String> missing = REQUIRED.stream().filter(section -> !headings.contains(section)).toList();
        if (!missing.isEmpty()) {
            problems.add("빠진 절: " + String.join(", ", missing));
        }
        List<String> present = headings.stream().filter(REQUIRED::contains).distinct().toList();
        if (!present.equals(REQUIRED.stream().filter(present::contains).toList())) {
            problems.add("필수 절의 순서가 다르다: " + String.join(", ", present));
        }
        return problems;
    }

    /** 표 줄(| 로 시작)의 기능 링크: 파일 → 링크 글자의 id. */
    static Map<String, String> tableLinks(List<String> lines) {
        Map<String, String> links = new TreeMap<>();
        for (String line : lines) {
            if (line.startsWith("|")) {
                Matcher link = TABLE_LINK.matcher(line);
                while (link.find()) {
                    links.put(link.group(2), link.group(1));
                }
            }
        }
        return links;
    }

    /** 영역 폴더 안의 README.md 가 아닌 .md → 줄들. 키는 docs/specs 기준 경로다. */
    private static Map<String, List<String>> features() throws IOException {
        Map<String, List<String>> features = new TreeMap<>();
        try (Stream<Path> files = Files.walk(SPECS, 2)) {
            for (Path file : files.filter(path -> path.getNameCount() - SPECS.getNameCount() == 2).toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".md") && !name.equals("README.md")) {
                    features.put(SPECS.relativize(file).toString().replace('\\', '/'),
                            Files.readAllLines(file, StandardCharsets.UTF_8));
                }
            }
        }
        return features;
    }

    /** 줄 모양은 {@code <영역>/<기능>.md 만료 <YYYY-MM-DD> <까닭>} 이다. */
    private static Map<String, LocalDate> exceptions() throws IOException {
        Map<String, LocalDate> exceptions = new TreeMap<>();
        for (String line : Files.readAllLines(EXCEPTIONS, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            Matcher matcher = EXCEPTION.matcher(line);
            assertThat(matcher.matches()).as("「<영역>/<기능>.md 만료 <YYYY-MM-DD> <까닭>」 꼴이 아니다: %s", line).isTrue();
            exceptions.put(matcher.group(1), LocalDate.parse(matcher.group(2)));
        }
        return exceptions;
    }
}
