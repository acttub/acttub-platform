package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import javax.tools.ToolProvider;

import com.acttub.actingapi.support.MainSources;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 같은 패키지에서도 회차·녹음·목소리의 규칙과 서비스는 대본 쪽을 쓰지 않는다.
 * 컴파일 때 사라지는 상수 참조까지 보되 주석이나 문자열은 세지 않도록 소스의 식별자를 읽는다.
 */
class ScriptPackageTest {

    private static final Pattern SCRIPT = Pattern.compile(
            "(?:Script|ReadingExample|CastTraits|Cocreate|Split|PostgresScript|PostgresReadingExample).*"
            + "|CharacterNames|CharacterTraits|LateCastTraits|LineJoin|LineLanguage|Monologue|NumberedLine"
            + "|RuleLanguage|RuleSplit|SampleScript|SpeakerGroups|StoppableText"
            + "|GeminiScriptCocreateModel|ObjectStorageScriptFiles|ImportDtos");

    @Test
    @DisplayName("회차·녹음·목소리의 규칙과 서비스는 대본 쪽을 쓰지 않는다")
    void theRestOfReadingDoesNotUseTheScriptPackages() throws IOException {
        Set<String> script = new TreeSet<>();
        Set<Path> rest = new TreeSet<>();
        MainSources.appFiles().forEach((path, file) -> {
            if (!path.startsWith("reading/reading/")) return;
            String name = typeName(file);
            // 대본 표와 줄을 직접 읽는 회차·녹음도 있다. 표 매핑과 JPA 저장소는 양쪽이 같이 쓴다.
            if (SCRIPT.matcher(name).matches() && !name.endsWith("Entity") && !name.endsWith("JpaRepository")) {
                script.add(name);
            } else if (!name.endsWith("Configuration") && !name.endsWith("Dtos")
                    && !name.equals("ReadingAccountDuties")) {
                // 빈 조립, HTTP 입력 한도, 계정 파기는 대본과 회차를 함께 다룬다.
                rest.add(file);
            }
        });

        assertThat(script).as("대본 코드를 못 찾았다").hasSizeGreaterThan(30)
                .contains("ScriptRules", "ScriptService", "ScriptSplit", "ScriptUploadService", "ReadingExample");
        assertThat(rest).as("회차·녹음·목소리 코드를 못 찾았다").hasSizeGreaterThan(30)
                .extracting(ScriptPackageTest::typeName).contains("SessionService", "RecordingService", "CloudVoiceService");
        assertThat(references(rest, script)).as("양쪽에 필요한 규칙은 대본 밖에 둔다").isEmpty();
    }

    @Test
    void findsConstantsAndQualifiedNamesButIgnoresCommentsAndStrings(@TempDir Path dir) throws IOException {
        Path source = Files.writeString(dir.resolve("Session.java"), """
                import static com.acttub.actingapi.reading.reading.ScriptRules.LINES_MAX;
                class Session {
                    int limit = LINES_MAX + ScriptFileRules.READ_CONCURRENCY;
                    com.acttub.actingapi.reading.reading.ScriptDraft draft;
                    String label = "ScriptService"; // ScriptSplit
                }
                """);
        var script = Set.of("ScriptRules", "ScriptFileRules", "ScriptDraft", "ScriptService", "ScriptSplit");
        assertThat(references(Set.of(source), script)).containsExactlyInAnyOrder(
                "Session -> ScriptRules", "Session -> ScriptFileRules", "Session -> ScriptDraft");
    }

    private static String typeName(Path file) {
        return file.getFileName().toString().replace(".java", "");
    }

    private static Set<String> references(Set<Path> sources, Set<String> script) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        Set<String> found = new TreeSet<>();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            var task = (JavacTask) compiler.getTask(null, files, null, List.of("-proc:none"), null,
                    files.getJavaFileObjectsFromPaths(sources));
            for (var unit : task.parse()) {
                String from = typeName(Path.of(unit.getSourceFile().toUri()));
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitIdentifier(IdentifierTree node, Void unused) {
                        check(node.getName().toString());
                        return super.visitIdentifier(node, unused);
                    }

                    @Override
                    public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                        check(node.getIdentifier().toString());
                        return super.visitMemberSelect(node, unused);
                    }

                    private void check(String name) {
                        if (script.contains(name)) found.add(from + " -> " + name);
                    }
                }.scan(unit, null);
            }
        }
        return found;
    }
}
