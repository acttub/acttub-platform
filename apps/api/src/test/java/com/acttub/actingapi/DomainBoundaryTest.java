package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import com.acttub.actingapi.support.MainSources;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.jupiter.api.Test;

/**
 * 모듈 사이 화살표가 한 방향인지 본다(docs/ARCHITECTURE.md 「api 층 규칙」, ADR-041, ADR-042).
 *
 * <p>배관·외부 연동과 도메인이 각각 Gradle 모듈이다. 모듈 순서는 {@code settings.gradle.kts}, 모듈이 쓰는 모듈은 각 모듈의
 * {@code build.gradle.kts}가 정본이다. 모듈은 적은 모듈의 클래스만 볼 수 있어서 적지 않은 모듈을 쓰면 컴파일이 실패한다. 여기서는
 * 컴파일이 보지 않는 것만 본다.
 * <ul>
 *   <li>모듈은 순서에서 자기보다 앞의 모듈만 쓴다. Gradle 은 모듈 사이 순환만 막고 순서는 모른다.</li>
 *   <li>모듈이 적은 모듈은 실제로 쓰인다. 쓰지 않게 된 줄은 지운다.</li>
 *   <li>패키지 하나는 한 모듈에만 있다. 같은 패키지를 두 jar 에 나눠도 실행은 되지만, 그러면 어느 모듈의 것인지가 흐려진다.</li>
 *   <li>모듈의 패키지는 그 모듈 이름 아래({@code com.acttub.actingapi.<모듈>})에 있다. 실행 모듈은 모든 모듈을 쓰므로 그곳에
 *   기능이 있으면 아무 경계에도 걸리지 않는다.</li>
 * </ul>
 *
 * <p>기능별 패키지와 공개 범위는 {@link PackageLayerTest}, 순환은 {@link PackageCycleTest}가 본다.
 */
class DomainBoundaryTest {

    private static final String ROOT_PACKAGE = "com.acttub.actingapi";

    /** 실행 모듈({@code apps/api} 자신). */
    private static final String PROGRAM = "";

    private static final Pattern MODULE_LIST = Pattern.compile("val modules = listOf\\((.*?)\\n\\)", Pattern.DOTALL);

    private static final Pattern MODULE_NAME = Pattern.compile("^\\s*\"(\\w+)\",", Pattern.MULTILINE);

    private static final Pattern PROJECT_DEPENDENCY = Pattern.compile("project\\(\":(\\w+)\"\\)");

    @Test
    void modulesUseOnlyTheModulesBeforeThem() throws IOException {
        List<String> modules = modules();
        List<String> violations = new ArrayList<>();
        for (int i = 0; i < modules.size(); i++) {
            for (String used : declared(modules.get(i))) {
                if (!modules.subList(0, i).contains(used)) {
                    violations.add(modules.get(i) + " → " + used);
                }
            }
        }
        assertThat(violations)
                .as("settings.gradle.kts 에서 뒤에 있는 모듈을 쓴다. 앞의 모듈에 필요한 포트를 선언하고 뒤의 모듈이 구현한다")
                .isEmpty();
    }

    @Test
    void everyDeclaredModuleIsUsed() throws IOException {
        Map<String, Set<String>> used = usedModules();
        for (String module : modules()) {
            assertThat(used.getOrDefault(module, Set.of()))
                    .as("modules/%s/build.gradle.kts 에 적은 모듈 = 그 모듈의 코드가 쓰는 모듈", module)
                    .isEqualTo(declared(module));
        }
    }

    @Test
    void everyPackageLivesInOneModule() {
        assertThat(packages().entrySet().stream().filter(entry -> entry.getValue().contains(",")).map(Map.Entry::toString))
                .as("두 모듈에 나뉜 패키지(패키지=모듈들). 한 모듈로 모은다")
                .isEmpty();
    }

    @Test
    void packagesLiveUnderTheirModuleName() throws IOException {
        List<String> modules = modules();
        Set<String> misplaced = new TreeSet<>();
        packages().forEach((pkg, module) -> {
            String top = pkg.equals(ROOT_PACKAGE) ? "" : pkg.substring(ROOT_PACKAGE.length() + 1).split("\\.")[0];
            if (module.equals(PROGRAM) ? modules.contains(top) : !top.equals(module)) {
                misplaced.add(pkg + " (" + (module.isEmpty() ? "실행 모듈" : module) + ")");
            }
        });
        assertThat(misplaced).as("패키지는 그것이 든 모듈의 이름 아래에 둔다. 실행 모듈에는 모듈 이름의 패키지를 두지 않는다").isEmpty();
        assertThat(packages().values()).as("모듈을 못 찾았다. 경로가 빗나갔다").contains("account", "billing");
    }

    /** 경로나 파서가 어긋나 아무것도 못 찾고 통과하는 일을 막는다. 상수 하나만 읽는 참조는 클래스 파일에 남지 않는다. */
    @Test
    void readsImportsAndFullNamesButNotComments() throws IOException {
        Map<String, Set<String>> names = referencedNames(Map.of("A.java", """
                package com.acttub.actingapi.billing.billing;
                import com.acttub.actingapi.content.admin.AdminService;
                import static com.acttub.actingapi.content.ads.AdRules.LINK_MAX;
                /** {@link com.acttub.actingapi.content.poster.Poster} */
                class A { Object b = com.acttub.actingapi.content.blog.BlogPost.class; String c = "com.acttub.actingapi.content.support"; }
                """));

        assertThat(names.get("A.java")).anyMatch(name -> name.contains(".admin.")).anyMatch(name -> name.contains(".ads."))
                .anyMatch(name -> name.contains(".blog.")).noneMatch(name -> name.contains(".poster."))
                .noneMatch(name -> name.contains(".support"));
        assertThat(usedModules().get("billing")).contains("content");
    }

    /** {@code settings.gradle.kts} 의 모듈. 앞에 있을수록 아래다. */
    private static List<String> modules() throws IOException {
        Matcher list = MODULE_LIST.matcher(Files.readString(Path.of("settings.gradle.kts")));
        assertThat(list.find()).as("settings.gradle.kts 에서 모듈 목록(val modules = listOf(...))을 못 찾았다").isTrue();
        List<String> modules = new ArrayList<>();
        Matcher name = MODULE_NAME.matcher(list.group(1));
        while (name.find()) {
            modules.add(name.group(1));
        }
        assertThat(modules).as("settings.gradle.kts 의 모듈").contains("platform", "integration", "account").doesNotHaveDuplicates();
        return modules;
    }

    /** 그 모듈의 {@code build.gradle.kts} 에 적은 모듈. */
    private static Set<String> declared(String module) throws IOException {
        Set<String> declared = new TreeSet<>();
        Matcher dependency = PROJECT_DEPENDENCY.matcher(Files.readString(Path.of("modules", module, "build.gradle.kts")));
        while (dependency.find()) {
            declared.add(dependency.group(1));
        }
        return declared;
    }

    /** 패키지 → 그 패키지의 소스가 있는 모듈. 실행 모듈은 빈 문자열이다. 두 모듈에 있으면 쉼표로 잇는다. */
    private static Map<String, String> packages() {
        Map<String, String> packages = new TreeMap<>();
        classes().forEach((type, module) -> packages.merge(type.substring(0, type.lastIndexOf('.')), module,
                (left, right) -> left.equals(right) ? left : left + "," + right));
        return packages;
    }

    /** 맨 바깥 클래스의 전체 이름 → 그 클래스가 있는 모듈. 실행 모듈은 빈 문자열이다. */
    private static Map<String, String> classes() {
        Map<String, String> classes = new TreeMap<>();
        MainSources.javaFiles().forEach((relative, file) -> classes.put(
                relative.substring(0, relative.length() - ".java".length()).replace('/', '.'), MainSources.moduleOf(file)));
        return classes;
    }

    /** 모듈 → 그 모듈의 코드가 쓰는 다른 모듈. 실행 모듈은 넣지 않는다. */
    private static Map<String, Set<String>> usedModules() throws IOException {
        Map<String, String> classes = classes();
        Map<String, String> packages = packages();
        Map<String, String> sources = new TreeMap<>();
        Map<String, String> moduleOfFile = new TreeMap<>();
        for (Map.Entry<String, Path> file : MainSources.javaFiles().entrySet()) {
            String module = MainSources.moduleOf(file.getValue());
            if (!module.equals(PROGRAM)) {
                sources.put(file.getKey(), Files.readString(file.getValue()));
                moduleOfFile.put(file.getKey(), module);
            }
        }
        assertThat(new TreeSet<>(moduleOfFile.values()))
                .as("참조를 검사한 소스의 모듈과 settings.gradle.kts의 모듈이 다르다")
                .containsExactlyInAnyOrderElementsOf(modules());

        Map<String, Set<String>> used = new TreeMap<>();
        referencedNames(sources).forEach((file, names) -> {
            String from = moduleOfFile.get(file);
            for (String name : names) {
                String to = name.endsWith(".*")
                        ? packages.get(name.substring(0, name.length() - 2))
                        : moduleOfName(classes, name);
                if (to != null && !to.equals(from)) {
                    used.computeIfAbsent(from, key -> new TreeSet<>()).add(to.isEmpty() ? "(실행 모듈)" : to);
                }
            }
        });
        return used;
    }

    /**
     * 이름이 가리키는 클래스의 모듈. 안쪽 클래스·상수·메서드를 가리키면 끝에서부터 한 마디씩 떼어 아는 클래스가 나올 때까지 줄인다.
     * 패키지 이름의 앞부분처럼 클래스에 닿지 않는 이름이면 null 이다.
     */
    private static String moduleOfName(Map<String, String> classes, String name) {
        for (String candidate = name; candidate.startsWith(ROOT_PACKAGE); ) {
            String module = classes.get(candidate);
            if (module != null) {
                return module;
            }
            int dot = candidate.lastIndexOf('.');
            if (dot < 0) {
                break;
            }
            candidate = candidate.substring(0, dot);
        }
        return null;
    }

    /** 파일 → 그 파일이 import 하거나 코드 안에 전체 이름으로 적은 이 앱의 이름. 주석과 문자열은 세지 않는다. */
    private static Map<String, Set<String>> referencedNames(Map<String, String> sources) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<JavaFileObject> units = new ArrayList<>();
        sources.forEach((file, text) -> units.add(new SimpleJavaFileObject(
                URI.create("string:///" + file), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return text;
            }
        }));
        JavacTask task = (JavacTask) compiler.getTask(null, null, diagnostic -> { }, List.of("-proc:none"), null, units);
        Map<String, Set<String>> referenced = new TreeMap<>();
        for (CompilationUnitTree unit : task.parse()) {
            Set<String> names = new TreeSet<>();
            for (ImportTree imported : unit.getImports()) {
                names.add(imported.getQualifiedIdentifier().toString());
            }
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                    names.add(node.toString());
                    return super.visitMemberSelect(node, unused);
                }
            }.scan(unit.getTypeDecls(), null);
            names.removeIf(name -> !name.startsWith(ROOT_PACKAGE + "."));
            referenced.put(unit.getSourceFile().toUri().getPath().substring(1), names);
        }
        return referenced;
    }
}
