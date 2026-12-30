package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.support.FeatureInventory;
import com.acttub.actingapi.support.JavaInventory;
import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Test;

/**
 * 기능별 {@code native-sql-files.txt}와 실제 네이티브 SQL의 위치와 개수를 대조한다(CONTRACT §5-9).
 * 한 파일 안에서도 남기는 까닭이 다르면 줄을 나눈다. 까닭 없이 남은 자리는 없다.
 */
class NativeSqlInventoryTest {

    private static final Pattern ROW = Pattern.compile("^(\\S+\\.java) ([1-9][0-9]*)(?: 남김: (\\S.*))?$");

    @Test
    void theListMatchesTheCode() {
        Map<String, Integer> listed = new TreeMap<>();
        for (Row row : rows()) {
            listed.merge(row.file(), row.sites(), Integer::sum);
        }

        Map<String, Integer> inCode = sitesInCode();
        Map<String, String> differences = new TreeMap<>();
        Set<String> files = new TreeSet<>(listed.keySet());
        files.addAll(inCode.keySet());
        for (String file : files) {
            int expected = listed.getOrDefault(file, 0);
            int actual = inCode.getOrDefault(file, 0);
            if (expected != actual) {
                differences.put(file, "목록 " + expected + ", 코드 " + actual);
            }
        }

        assertThat(differences)
                .as("native-sql-files.txt 의 자리 수가 코드와 다르다. 옮겼으면 줄을 빼거나 수를 내리고, 새로 쓰면 남김: 과 까닭을 적은 줄로 올린다")
                .isEmpty();
    }

    @Test
    void everySiteHasAReason() {
        assertThat(rows()).allSatisfy(row ->
                assertThat(row.reason()).as("%s 에 남긴 SQL에 남김: 과 까닭을 적는다", row.file()).isNotBlank());
    }

    @Test
    void countsCallsOutsideCommentsAndStrings() {
        String code = """
                class Sample {
                    void run() {
                        // em.createNativeQuery("in a line comment")
                        /* em.createNativeQuery("in a block comment") */
                        String sql = "createNativeQuery( in a string";
                        String url = "https://example.com";
                        em.createNativeQuery(sql, Tuple.class);
                    }
                    @Query(value = "SELECT 1", nativeQuery = true)
                    // @NativeQuery("in a line comment")
                    @NativeQuery("SELECT 1")
                    @org.springframework.data.jpa.repository.NativeQuery("SELECT 2")
                    void query() {}
                }
                """;

        assertThat(JavaInventory.sample(code).nativeQueries()).isEqualTo(4);
        assertThat(JavaInventory.sample("class Sample { void run() { em.createNativeQuery /* SQL */ (sql); } }")
                .nativeQueries()).isOne();
    }

    private static Map<String, Integer> sitesInCode() {
        Map<String, Integer> found = new TreeMap<>();
        for (Map.Entry<String, Path> file : MainSources.appFiles().entrySet()) {
            int sites = JavaInventory.of(file.getValue()).nativeQueries();
            if (sites > 0) {
                found.put(file.getKey(), sites);
            }
        }
        return found;
    }

    private static List<Row> rows() {
        List<Row> result = new ArrayList<>();
        FeatureInventory.read("native-sql-files.txt").forEach((feature, lines) -> {
            for (String line : lines) {
                Matcher row = ROW.matcher(line);
                assertThat(row.matches()).as("줄 모양: <파일> <자리 수> 남김: <까닭> — %s", line).isTrue();
                assertThat(row.group(1)).as("%s 목록의 파일", feature).startsWith(feature + "/");
                result.add(new Row(row.group(1), Integer.parseInt(row.group(2)), row.group(3)));
            }
        });
        return result;
    }

    private record Row(String file, int sites, String reason) {
    }
}
