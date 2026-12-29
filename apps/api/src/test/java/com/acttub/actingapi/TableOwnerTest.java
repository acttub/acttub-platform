package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.acttub.actingapi.support.FeatureInventory;
import com.acttub.actingapi.support.JavaInventory;
import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 테이블마다 주인이 하나이고, 주인이 아닌 기능의 SQL·JPQL·Schema Entity 에는 그 테이블이 나오지 않는다
 * (docs/ARCHITECTURE.md 「테이블 주인」).
 *
 * <p>주인은 문서에만 둔다. 남의 표에 쓰는 예외는 없다. 읽기만 하는 곳은 기능별 {@code table-owner-read-only.txt}에
 * (파일, 테이블) 한 쌍을 한 줄로 적는다. 그 기능에서 없앤 예외를 다른 기능이 이어받지 않도록 상한도 나눠 둔다.
 *
 * <p>쓰는 문장: 그 테이블이 {@code INSERT INTO}·{@code UPDATE}·{@code DELETE FROM} 의 대상인 SQL·JPQL. 잠금만 잡는 조회
 * ({@code SELECT … FOR UPDATE})와 {@code INSERT … SELECT}·{@code UPDATE … FROM}·{@code DELETE … USING} 이 읽는 쪽 테이블은
 * 읽기다. 표 이름을 변수로 붙이는 SQL 은 어느 문장에 붙는지 글자로 알 수 없어 엄한 쪽으로 센다 — 통째로 표 이름인 리터럴은, 그
 * 파일에 변수로 붙이는 쓰기 문장({@code "DELETE FROM " + table})이 있거나 그 파일이 Schema Entity 면 쓰기다.
 *
 * <p>찾는 법: {@code src/main/java} 의 문자열 리터럴(텍스트 블록 포함)과 {@code src/main/resources} 의 SQL 파일에서
 * SQL 이 표를 고르는 자리({@code FROM}·{@code JOIN}·{@code UPDATE}·{@code INTO}·{@code USING}·{@code TABLE} 뒤, 쉼표로 잇는
 * {@code FROM a, b} 포함)에 나오는 이름을 모은다. JPQL 의 엔티티 이름은 그 엔티티의 {@code @Table} 로 바꾼다. 표 이름을
 * 변수로 붙이는 SQL({@code "DELETE FROM " + table})을 위해, DB 를 다루는 파일에서는 통째로 표 이름인 리터럴도 센다 —
 * {@code @Table(name = "users")} 도 여기서 잡힌다.
 */
@Tag("docs")
class TableOwnerTest {

    /** Gradle 은 {@code apps/api} 에서 테스트를 돌린다. */
    private static final Path ARCHITECTURE = Path.of("../../docs/ARCHITECTURE.md");

    private static final Path FINGERPRINT = Path.of("src/test/resources/baseline-schema-fingerprint.txt");

    private static final Path RESOURCES = Path.of("src/main/resources");

    private static final String READ_ONLY = "table-owner-read-only.txt";

    /** 주인은 {@code <모듈>/<기능>}·{@code platform/<조각>}이거나, 실행 모듈의 최상위 패키지 하나({@code operation})다. */
    private static final Pattern OWNER_ROW = Pattern.compile("^\\| `([a-z]+(?:/[a-z]+)?)` \\| (.+) \\|$");

    /** 조각이 패키지 하나인 실행 모듈의 최상위 패키지(PackageCycleTest 의 PROGRAM_PACKAGES). */
    private static final Set<String> PROGRAM_PACKAGES = Set.of("openapi", "operation");

    private static final Pattern BACKTICKED = Pattern.compile("`([a-z_0-9]+)`");

    private static final Pattern SQL_KEYWORD = Pattern.compile("(?i)(?<![:\\w.])(from|join|update|into|using|table)\\s+");

    /** 키워드 바로 앞의 낱말. {@code (DELETE FROM} 의 괄호 같은 기호는 건너뛴다. */
    private static final Pattern PREVIOUS_WORD = Pattern.compile("(\\w+)\\W*$");

    /** 표 이름을 변수로 붙이는 쓰기 문장: 리터럴이 쓰기 키워드에서 끝나거나({@code "DELETE FROM " + table}) 자리표시({@code %s})가 온다. */
    private static final Pattern DYNAMIC_WRITE = Pattern.compile(
            "(?i)(?:\\binsert\\s+into|\\bdelete\\s+from|(?<!for\\s)(?<!key\\s)(?<!do\\s)\\bupdate)\\s+(?:%s|\\z)");

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    @Test
    void everyTableHasExactlyOneOwner() throws IOException {
        Map<String, String> owners = owners();
        assertThat(owners.keySet())
                .as("docs/ARCHITECTURE.md 「테이블 주인」의 테이블 = DB 의 테이블(baseline-schema-fingerprint.txt)")
                .isEqualTo(tables());
        for (String owner : new TreeSet<>(owners.values())) {
            assertThat(MainSources.hasPackage(owner)).as("주인 %s 패키지가 있다", owner).isTrue();
        }
    }

    @Test
    void onlyTheOwnerWritesItsTable() throws IOException {
        assertThat(violations().writes())
                .as("주인이 아닌 기능이 테이블에 쓴다. 주인의 창구를 통해 주인이 쓰게 한다(ADR-040, ARCHITECTURE의 테이블 주인)")
                .isEmpty();
    }

    @Test
    void readsOfAnotherOwnersTableStayOnTheReadOnlyList() throws IOException {
        Violations violations = violations();
        Set<String> reads = new TreeSet<>(violations.all());
        reads.removeAll(violations.writes());
        Set<String> allowed = new TreeSet<>();
        Map<String, String> readers = new TreeMap<>();
        FeatureInventory.read(READ_ONLY).forEach((feature, lines) -> {
            for (String row : lines.stream().skip(1).toList()) {
                String file = row.split(" ", 2)[0];
                assertThat(readers.computeIfAbsent(file, TableOwnerTest::moduleOf))
                        .as("%s 를 읽는 기능의 목록에 둔다", row).isEqualTo(feature);
                assertThat(allowed.add(row)).as("%s 에 같은 줄이 두 번 있다. %s", feature, row).isTrue();
            }
        });
        assertThat(reads.stream().filter(row -> !allowed.contains(row)))
                .as("남의 표를 읽는 곳이 늘었다. 주인의 창구를 쓴다").isEmpty();
        assertThat(allowed.stream().filter(row -> !reads.contains(row)))
                .as("더는 읽지 않는 표를 해당 기능의 %s와 상한에서 뺀다", READ_ONLY).isEmpty();
    }

    @Test
    void readOnlyLimitsMatchEachFeature() {
        FeatureInventory.read(READ_ONLY).forEach((feature, lines) -> {
            assertThat(lines).as("%s의 읽기 예외를 모두 없앴으면 목록을 지운다", feature).hasSizeGreaterThan(1);
            assertThat(lines.getFirst())
                    .as("%s의 읽기 예외는 늘리지 않는다. 줄었으면 첫 줄의 상한도 내린다", feature)
                    .isEqualTo("상한 " + (lines.size() - 1));
        });
    }

    @Test
    void readsTableNamesWhereSqlPicksTables() {
        Set<String> tables = Set.of("users", "videos", "scripts", "user_profiles");
        Map<String, String> entities = Map.of("UserEntity", "users");

        assertThat(tablesIn("SELECT v.id FROM videos v JOIN users u ON u.id=v.user_id", tables, entities))
                .containsExactlyInAnyOrder("videos", "users");
        assertThat(tablesIn("FROM target,users u", tables, entities)).containsExactly("users");
        assertThat(tablesIn("FROM videos AS v, scripts s WHERE s.id=v.id", tables, entities))
                .containsExactlyInAnyOrder("videos", "scripts");
        assertThat(tablesIn("DELETE FROM videos USING scripts WHERE videos.id=scripts.id", tables, entities))
                .containsExactlyInAnyOrder("videos", "scripts");
        assertThat(tablesIn("INSERT INTO user_profiles(user_id) SELECT id FROM users", tables, entities))
                .containsExactlyInAnyOrder("user_profiles", "users");
        assertThat(tablesIn("SELECT u FROM UserEntity u WHERE u.id = :id", tables, entities)).containsExactly("users");
        assertThat(tablesIn("UPDATE videos SET user_id=:to WHERE user_id=:from", tables, entities))
                .as(":from 은 매개변수다").containsExactly("videos");
        assertThat(tablesIn("SELECT id FROM videos FOR UPDATE OF v", tables, entities)).containsExactly("videos");
        assertThat(tablesIn("/v2/videos/{id}", tables, entities)).isEmpty();
    }

    @Test
    void tellsTheTableAStatementWritesFromTheOnesItReads() {
        Set<String> tables = Set.of("users", "videos", "scripts", "user_profiles");
        Map<String, String> entities = Map.of("UserEntity", "users");

        assertThat(writtenIn("UPDATE videos SET user_id=:to WHERE user_id=:from", tables, entities)).containsExactly("videos");
        assertThat(writtenIn("DELETE FROM videos USING scripts WHERE videos.id=scripts.id", tables, entities))
                .as("USING 은 읽는 쪽이다").containsExactly("videos");
        assertThat(writtenIn("INSERT INTO user_profiles(user_id) SELECT id FROM users", tables, entities))
                .as("INSERT … SELECT 의 FROM 은 읽는 쪽이다").containsExactly("user_profiles");
        assertThat(writtenIn("UPDATE videos SET favorite=false FROM users WHERE users.id=videos.user_id", tables, entities))
                .as("UPDATE … FROM 은 읽는 쪽이다").containsExactly("videos");
        assertThat(writtenIn("WITH removed AS (DELETE FROM scripts WHERE user_id=:id RETURNING id) SELECT id FROM removed",
                tables, entities)).as("괄호 안의 DELETE").containsExactly("scripts");
        assertThat(writtenIn("update UserEntity u set u.email = null where u.id = :id", tables, entities)).containsExactly("users");
        assertThat(writtenIn("delete from UserEntity u where u.id = :id", tables, entities)).containsExactly("users");

        assertThat(writtenIn("SELECT id FROM users WHERE id=:id FOR UPDATE", tables, entities)).as("잠금은 읽기다").isEmpty();
        assertThat(writtenIn("SELECT id FROM videos FOR NO KEY UPDATE OF videos", tables, entities)).isEmpty();
        assertThat(writtenIn("SELECT v.id FROM videos v JOIN users u ON u.id=v.user_id", tables, entities)).isEmpty();
        assertThat(writtenIn(
                "INSERT INTO scripts(id) VALUES (:id) ON CONFLICT (id) DO UPDATE SET title=EXCLUDED.title", tables, entities))
                .as("DO UPDATE 뒤는 표가 아니다").containsExactly("scripts");

        assertThat(DYNAMIC_WRITE.matcher("DELETE FROM ").find()).isTrue();
        assertThat(DYNAMIC_WRITE.matcher("UPDATE ").find()).isTrue();
        assertThat(DYNAMIC_WRITE.matcher("DELETE FROM %s AS child USING scripts").find()).isTrue();
        assertThat(DYNAMIC_WRITE.matcher("SELECT id FROM ").find()).isFalse();
        assertThat(DYNAMIC_WRITE.matcher("SELECT id FROM users FOR UPDATE\n        ").find())
                .as("잠금 절로 끝나는 텍스트 블록").isFalse();
    }

    @Test
    void readsJavaStringLiteralsWithoutComments() {
        String code = """
                class Sample {
                // "FROM comment_line"
                /* "FROM comment_block" */
                String a = "FROM users";
                String b = \"""
                        SELECT 1 FROM videos
                        \""";
                char c = '"';
                String d = "escaped \\" quote";
                }
                """;
        assertThat(JavaInventory.sample("class Sample { String sql = \"DELETE FROM \" + \"users\"; }").literals())
                .containsExactly("DELETE FROM ", "users");
        assertThat(JavaInventory.sample(code).literals()).containsExactly("FROM users", "        SELECT 1 FROM videos\n        ",
                "escaped \\\" quote");
    }

    @Test
    void scansDynamicSqlJpqlAnnotationsAndResourceSql() throws IOException {
        Map<String, Touched> references = references();
        assertThat(references).as("표를 하나도 못 찾았다 — 읽는 법이 코드와 어긋났다").isNotEmpty();
        // JPQL UPDATE 의 대상 엔티티. 쓰는 문장이라 쓰기로 센다. 표 이름을 변수로 붙이는 SQL("UPDATE " + table)을 쓰던 마지막
        // 자리였고(SOMA-1172 에서 JPQL 로 옮겼다), 그 꼴을 쓰기로 세는 길(DYNAMIC_WRITE)은 새로 생길 때를 위해 둔다.
        assertThat(references.get("operation/ExternalOperationOwnership.java").all())
                .contains("external_operations", "ai_jobs");
        assertThat(references.get("operation/ExternalOperationOwnership.java").written())
                .contains("external_operations", "ai_jobs");
        // FROM a, b
        assertThat(references.get("coaching/memory/ActorMemoryJpaRepository.java").all()).contains("users");
        // JPQL 의 엔티티 이름과 Schema Entity 의 @Table. Schema Entity 는 쓰는 길을 열므로 쓰기로 센다.
        assertThat(references.get("account/auth/UserJpaRepository.java").all())
                .contains("users", "user_identities");
        assertThat(references.get("account/auth/UserEntity.java").all()).containsExactly("users");
        assertThat(references.get("account/auth/UserEntity.java").written()).containsExactly("users");
        // JPQL 로 쓰는 문장과 읽기만 하는 파일
        assertThat(references.get("account/auth/PostgresAccountDeactivation.java").written()).containsExactly("users");
        assertThat(references.get("resources/admin/ops-core.sql").written()).as("운영 지표는 읽기만 한다").isEmpty();
        // resources 의 SQL 파일
        assertThat(references.get("resources/admin/ops-core.sql").all()).contains("users", "summaries");
    }

    /** 한 파일이 건드리는 테이블({@code all})과 그 가운데 쓰는 테이블({@code written}). */
    private record Touched(Set<String> all, Set<String> written) {
    }

    /** 주인이 아닌 곳의 참조({@code all})와 그 가운데 쓰는 것({@code writes}). 줄 모양은 목록과 같은 {@code <파일> <테이블>} 이다. */
    private record Violations(Set<String> all, Set<String> writes) {
    }

    /** 파일 → 그 파일이 건드리는 테이블. 파일은 {@code src/main/java/com/acttub/actingapi} 또는 {@code src/main} 아래 경로다. */
    private static Map<String, Touched> references() throws IOException {
        Set<String> tables = tables();
        Map<String, JavaInventory> code = new TreeMap<>();
        MainSources.appFiles().forEach((file, path) -> code.put(file, JavaInventory.of(path)));
        Map<String, String> entities = new TreeMap<>();
        code.forEach((file, source) -> {
            if (source.entity() && source.table() != null) {
                entities.put(Path.of(file).getFileName().toString().replace(".java", ""), source.table());
            }
        });

        Map<String, Touched> references = new TreeMap<>();
        code.forEach((file, source) -> {
            Set<String> found = new TreeSet<>();
            Set<String> written = new TreeSet<>();
            List<String> literals = source.literals();
            // 통째로 표 이름인 리터럴이 어느 문장에 붙는지는 알 수 없다. 쓰는 길이 이 파일에 있으면 쓰기로 센다.
            boolean namesMayBeWritten = source.entity()
                    || literals.stream().anyMatch(literal -> DYNAMIC_WRITE.matcher(literal).find());
            for (String literal : literals) {
                found.addAll(tablesIn(literal, tables, entities));
                written.addAll(writtenIn(literal, tables, entities));
                if (source.database() && tables.contains(literal)) {
                    found.add(literal);
                    if (namesMayBeWritten) {
                        written.add(literal);
                    }
                }
            }
            if (!found.isEmpty()) {
                references.put(file, new Touched(found, written));
            }
        });
        try (Stream<Path> files = Files.walk(RESOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".sql"))
                    .filter(path -> !path.startsWith(RESOURCES.resolve("db"))).toList()) {
                String sql = Files.readString(file, StandardCharsets.UTF_8).replaceAll("--[^\\n]*", " ");
                Set<String> found = tablesIn(sql, tables, entities);
                if (!found.isEmpty()) {
                    references.put("resources/" + RESOURCES.relativize(file), new Touched(found, writtenIn(sql, tables, entities)));
                }
            }
        }
        return references;
    }

    private static Violations violations() throws IOException {
        Map<String, String> owners = owners();
        Set<String> all = new TreeSet<>();
        Set<String> writes = new TreeSet<>();
        references().forEach((file, touched) -> {
            String module = moduleOf(file);
            for (String table : touched.all()) {
                // 주인이 없는 테이블은 everyTableHasExactlyOneOwner 가 알린다.
                String owner = owners.get(table);
                if (owner != null && !owner.equals(module)) {
                    all.add(file + " " + table);
                    if (touched.written().contains(table)) {
                        writes.add(file + " " + table);
                    }
                }
            }
        });
        return new Violations(all, writes);
    }

    /**
     * {@code content/admin/X.java} → {@code content/admin}, {@code resources/admin/ops-core.sql} → {@code content/admin},
     * {@code operation/PostgresAiJobLedger.java} → {@code operation}.
     */
    private static String moduleOf(String file) {
        String[] parts = file.split("/");
        String module = parts[0].equals("resources") ? featurePackage(parts[1])
                : PROGRAM_PACKAGES.contains(parts[0]) ? parts[0]
                : parts[0] + "/" + parts[1];
        assertThat(MainSources.hasPackage(module)).as("%s 의 기능 %s 패키지가 있다", file, module).isTrue();
        return module;
    }

    /** resources 아래 폴더 이름(기능 이름) → 그 기능의 패키지({@code <모듈>/<기능>}). 못 찾으면 위 단언이 실패하는 이름을 낸다. */
    private static String featurePackage(String feature) {
        return MainSources.appFiles().keySet().stream()
                .map(path -> path.split("/"))
                .filter(parts -> parts.length > 2 && parts[1].equals(feature) && !Set.of("platform", "integration").contains(parts[0]))
                .map(parts -> parts[0] + "/" + parts[1])
                .findFirst()
                .orElse("(기능 없음)/" + feature);
    }

    /** SQL 이 표를 고르는 자리에 나오는 테이블. 엔티티 이름(JPQL)은 그 엔티티의 테이블로 바꾼다. */
    private static Set<String> tablesIn(String sql, Set<String> tables, Map<String, String> entities) {
        return usesIn(sql, tables, entities).keySet();
    }

    /** 그 가운데 문장이 쓰는 테이블: {@code INSERT INTO}·{@code UPDATE}·{@code DELETE FROM} 의 대상. */
    private static Set<String> writtenIn(String sql, Set<String> tables, Map<String, String> entities) {
        Set<String> written = new TreeSet<>();
        usesIn(sql, tables, entities).forEach((table, write) -> {
            if (write) {
                written.add(table);
            }
        });
        return written;
    }

    /** 테이블 → 그 테이블에 쓰는 자리가 하나라도 있는가. */
    private static Map<String, Boolean> usesIn(String sql, Set<String> tables, Map<String, String> entities) {
        Map<String, Boolean> found = new TreeMap<>();
        Matcher keyword = SQL_KEYWORD.matcher(sql);
        while (keyword.find()) {
            boolean write = writes(keyword.group(1), sql.substring(0, keyword.start()));
            // 쓰기 키워드의 대상은 바로 뒤의 한 테이블이다. 쉼표로 잇는 나머지(FROM a, b)는 읽는 쪽이다.
            boolean target = true;
            int at = keyword.end();
            while (true) {
                Matcher name = IDENTIFIER.matcher(sql).region(at, sql.length());
                if (!name.lookingAt()) {
                    break;
                }
                String table = tables.contains(name.group()) ? name.group() : entities.get(name.group());
                if (table != null) {
                    found.merge(table, write && target, Boolean::logicalOr);
                }
                target = false;
                // 별칭(AS 포함)을 건너뛰고 쉼표가 오면 다음 테이블을 읽는다: FROM a x, b AS y
                at = skipSpaces(sql, name.end());
                for (int aliasWords = 0; aliasWords < 2; aliasWords++) {
                    Matcher alias = IDENTIFIER.matcher(sql).region(at, sql.length());
                    if (!alias.lookingAt()) {
                        break;
                    }
                    at = skipSpaces(sql, alias.end());
                    if (!alias.group().equalsIgnoreCase("as")) {
                        break;
                    }
                }
                if (at >= sql.length() || sql.charAt(at) != ',') {
                    break;
                }
                at = skipSpaces(sql, at + 1);
            }
        }
        return found;
    }

    /** 이 키워드 뒤의 테이블이 쓰는 대상인가. {@code FOR UPDATE}·{@code FOR NO KEY UPDATE}·{@code DO UPDATE} 는 아니다. */
    private static boolean writes(String keyword, String before) {
        Matcher previous = PREVIOUS_WORD.matcher(before);
        String word = previous.find() ? previous.group(1).toLowerCase(java.util.Locale.ROOT) : "";
        return switch (keyword.toLowerCase(java.util.Locale.ROOT)) {
            case "into" -> true;
            case "update" -> !Set.of("for", "key", "do").contains(word);
            case "from" -> word.equals("delete");
            default -> false;
        };
    }

    private static int skipSpaces(String text, int at) {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    /** docs/ARCHITECTURE.md 「테이블 주인」 표: 테이블 → 주인. 한 테이블이 두 번 나오면 실패한다. */
    private static Map<String, String> owners() throws IOException {
        Map<String, String> owners = new TreeMap<>();
        boolean inSection = false;
        for (String line : Files.readAllLines(ARCHITECTURE, StandardCharsets.UTF_8)) {
            if (line.startsWith("#")) {
                inSection = line.equals("## 테이블 주인");
                continue;
            }
            Matcher row = OWNER_ROW.matcher(line);
            if (!inSection || !row.matches()) {
                continue;
            }
            Matcher table = BACKTICKED.matcher(row.group(2));
            while (table.find()) {
                String previous = owners.put(table.group(1), row.group(1));
                assertThat(previous).as("%s 의 주인이 둘이다(%s, %s)", table.group(1), previous, row.group(1)).isNull();
            }
        }
        assertThat(owners).as("docs/ARCHITECTURE.md 「테이블 주인」 표를 못 읽었다").isNotEmpty();
        return owners;
    }

    /** 마이그레이션을 모두 적용한 DB 의 테이블. 스키마가 바뀌는 PR 마다 다시 만드는 지문 파일에서 읽는다. */
    private static Set<String> tables() throws IOException {
        Set<String> tables = new TreeSet<>();
        for (String line : Files.readAllLines(FINGERPRINT, StandardCharsets.UTF_8)) {
            if (line.startsWith("TABLE ")) {
                tables.add(line.split(" ")[1]);
            }
        }
        return tables;
    }
}
