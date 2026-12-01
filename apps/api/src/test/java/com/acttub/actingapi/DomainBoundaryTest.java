package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import org.junit.jupiter.api.Test;

/**
 * 기능 패키지({@code feature/<기능>})를 도메인 여덟으로 묶고, 도메인 사이 화살표가 한 방향인지 본다
 * (docs/ARCHITECTURE.md 「api 층 규칙」).
 *
 * <p>{@link #DOMAINS} 가 기능 → 도메인 표의 정본이다. 문서는 이 표를 옮겨 적지 않고 여기를 가리킨다. 도메인은 표에서 자기보다
 * <b>앞에</b> 있는 도메인만 쓴다. 그래서 화살표가 돌아오지 않고, 도메인마다 Gradle 모듈로 떼어 낼 수 있는 모양이 유지된다.
 * 표에 적은 화살표는 실제로 쓰여야 한다. 쓰지 않게 된 화살표는 표에서 지운다.
 *
 * <p>화살표는 다른 도메인의 기능을 가리키는 import(정적 import 포함)와 코드 안의 전체 이름이다. 주석은 세지 않는다. 컴파일된
 * 클래스가 아니라 소스를 읽는다. 상수 참조는 컴파일러가 값을 그대로 넣어 클래스 파일에 남지 않아 ArchUnit 으로는 볼 수 없는데
 * ({@link ClassCycleTest} 와 같은 까닭), 모듈로 나누면 컴파일러는 그 참조도 따진다.
 *
 * <p>한 도메인 안의 기능끼리는 여기서 보지 않는다. 상대의 {@code app} 층만 보는지는 {@link PackageLayerTest}, 순환은
 * {@link PackageCycleTest} 가 본다.
 */
class DomainBoundaryTest {

    private static final Path JAVA_ROOT = Path.of("src/main/java/com/acttub/actingapi");

    private static final Path FEATURES = JAVA_ROOT.resolve("feature");

    private static final String FEATURE_PACKAGE = "com.acttub.actingapi.feature.";

    /** @param uses 이 도메인이 쓰는 도메인. 표에서 이 도메인보다 앞에 있어야 한다 */
    private record Domain(String name, List<String> features, Set<String> uses) {
    }

    /** 앞에 있을수록 아래다. */
    private static final List<Domain> DOMAINS = List.of(
            new Domain("계정", List.of("auth", "consent", "profile", "portfolio", "transfer"), Set.of()),
            new Domain("영상 보관함", List.of("video"), Set.of("계정")),
            new Domain("연습 코칭", List.of("practice", "analysis", "coach", "report", "memory", "feedback"),
                    Set.of("계정", "영상 보관함")),
            new Domain("대본 리딩", List.of("reading"), Set.of("계정", "연습 코칭")),
            new Domain("알림", List.of("push"), Set.of("계정", "연습 코칭", "대본 리딩")),
            // 1:1 메시지는 배우끼리 주고받는 일이라 게시판과 같은 도메인이다.
            new Domain("챌린지·커뮤니티", List.of("challenge", "community", "message"), Set.of("계정", "영상 보관함", "알림")),
            // 최소 앱 버전은 운영이 올리는 값이라 앱 설정과 같은 도메인이다.
            new Domain("운영 콘텐츠",
                    List.of("poster", "ads", "blog", "audition", "admissions", "appconfig", "appversion", "support", "admin"),
                    Set.of("계정", "챌린지·커뮤니티")),
            // 친구 초대는 보상으로 Pro 기간을 준다. 그래서 결제와 같은 도메인이다.
            new Domain("결제·권한", List.of("billing", "invite"), Set.of("계정", "연습 코칭", "대본 리딩", "운영 콘텐츠")));

    /** 표를 아직 거스르는 파일과 그 파일이 쓰는 도메인. 만료일이 지나면 {@link #exemptionsAreStillNeeded} 가 실패한다. */
    private record Exemption(String file, Set<String> domains, LocalDate expires, String reason) {
    }

    private static final LocalDate EXPIRES = LocalDate.of(2027, 1, 31);

    private static final List<Exemption> EXEMPTIONS = List.of(
            new Exemption("feature/profile/adapter/db/PostgresProfileRepository.java",
                    Set.of("영상 보관함", "대본 리딩", "알림", "챌린지·커뮤니티"), EXPIRES,
                    "탈퇴 3년 뒤 파기와 알림 끄기가 각 주인이 선언한 Port 를 부른다. Port 선언을 계정 쪽으로 옮긴다"),
            new Exemption("feature/profile/app/AccountHousekeeping.java", Set.of("연습 코칭"), EXPIRES,
                    "매일 도는 계정 정리가 연습이 선언한 Port 를 부른다. Port 선언을 계정 쪽으로 옮긴다"),
            new Exemption("feature/profile/adapter/reader/CoachProfileReader.java", Set.of("연습 코칭"), EXPIRES,
                    "프로필이 코치의 Port 를 구현한다. 코치가 프로필의 app 을 읽게 뒤집는다"),
            new Exemption("feature/profile/adapter/reader/ReportProfileReader.java", Set.of("연습 코칭"), EXPIRES,
                    "프로필이 노트의 Port 를 구현한다. 노트가 프로필의 app 을 읽게 뒤집는다"),
            new Exemption("feature/profile/adapter/reader/MessagePeopleReader.java", Set.of("챌린지·커뮤니티"), EXPIRES,
                    "프로필이 메시지의 Port 를 구현한다. 메시지가 프로필의 app 을 읽게 뒤집는다"),
            new Exemption("feature/transfer/app/GuestTransferService.java",
                    Set.of("영상 보관함", "연습 코칭", "대본 리딩", "알림"), EXPIRES,
                    "게스트 이관이 각 주인이 선언한 주인 바꾸기 Port 를 부른다. Port 선언을 계정 쪽으로 옮긴다"),
            new Exemption("feature/transfer/adapter/GuestTransferConfiguration.java",
                    Set.of("영상 보관함", "연습 코칭", "대본 리딩", "알림"), EXPIRES,
                    "GuestTransferService 와 같다"),
            new Exemption("feature/push/app/PushService.java", Set.of("결제·권한"), EXPIRES,
                    "푸시가 초대 보상 알림 Port 를 구현해 알림 → 결제·권한 → 운영 콘텐츠 → 챌린지·커뮤니티 → 알림으로 돈다. "
                            + "초대가 푸시의 app 을 부르게 뒤집는다"));

    @Test
    void everyFeatureIsInOneDomain() throws IOException {
        List<String> listed = DOMAINS.stream().flatMap(domain -> domain.features().stream()).toList();
        assertThat(listed).as("한 기능이 두 도메인에 있다").doesNotHaveDuplicates();

        Set<String> features = new TreeSet<>();
        try (Stream<Path> children = Files.list(FEATURES)) {
            children.filter(Files::isDirectory).forEach(dir -> features.add(dir.getFileName().toString()));
        }
        assertThat(new TreeSet<>(listed))
                .as("feature 아래 기능과 DomainBoundaryTest.DOMAINS 가 어긋난다. 새 기능은 표의 한 도메인에 넣는다")
                .isEqualTo(features);
    }

    @Test
    void domainsUseOnlyTheDomainsBeforeThem() {
        List<String> violations = new ArrayList<>();
        List<String> before = new ArrayList<>();
        for (Domain domain : DOMAINS) {
            for (String used : new TreeSet<>(domain.uses())) {
                if (!before.contains(used)) {
                    violations.add(domain.name() + " → " + used);
                }
            }
            before.add(domain.name());
        }
        assertThat(violations)
                .as("표에서 뒤에 있거나 없는 도메인을 쓴다. 이 화살표를 두면 도메인 사이가 돌아온다. "
                        + "쓰는 쪽이 자기 app 에 Port 를 두는지, 상대가 내 app 을 읽게 하는지로 방향을 바꾼다")
                .isEmpty();
    }

    @Test
    void arrowsFollowTheTable() throws IOException {
        Map<String, Set<String>> allowed = allowedUses();
        List<String> violations = new ArrayList<>();
        arrows().forEach((file, domains) -> {
            String from = domainOfFile(file);
            for (String to : domains) {
                if (!allowed.get(from).contains(to) && !exempted(file, to)) {
                    violations.add(file + " (" + from + ") → " + to);
                }
            }
        });
        assertThat(violations)
                .as("표에 없는 도메인 사이 화살표. 쓰는 쪽이 자기 app 에 Port 를 두고 상대가 구현하게 하거나, 표에서 앞의 도메인만 쓰게"
                        + " 고친다. 표는 DomainBoundaryTest.DOMAINS 에 있다")
                .isEmpty();
    }

    @Test
    void everyArrowInTheTableIsUsed() throws IOException {
        Map<String, Set<String>> used = new TreeMap<>();
        arrows().forEach((file, domains) -> {
            for (String to : domains) {
                if (!exempted(file, to)) {
                    used.computeIfAbsent(domainOfFile(file), key -> new TreeSet<>()).add(to);
                }
            }
        });
        for (Domain domain : DOMAINS) {
            assertThat(used.getOrDefault(domain.name(), Set.of()))
                    .as("%s 가 쓴다고 적었지만 쓰지 않는 도메인이 있다. 표에서 지운다", domain.name())
                    .containsAll(domain.uses());
        }
    }

    @Test
    void exemptionsAreStillNeeded() throws IOException {
        Map<String, Set<String>> arrows = arrows();
        Map<String, Set<String>> allowed = allowedUses();
        for (Exemption exemption : EXEMPTIONS) {
            String from = domainOfFile(exemption.file());
            for (String to : exemption.domains()) {
                assertThat(arrows.getOrDefault(exemption.file(), Set.of()))
                        .as("%s 가 이제 %s 를 쓰지 않는다. EXEMPTIONS 에서 지운다", exemption.file(), to)
                        .contains(to);
                assertThat(allowed.get(from))
                        .as("%s → %s 는 표가 허용한다. EXEMPTIONS 에서 지운다", exemption.file(), to)
                        .doesNotContain(to);
            }
            assertThat(exemption.expires())
                    .as("%s 의 예외가 만료됐다. 화살표를 고치거나 다시 보고 날짜를 미룬다", exemption.file())
                    .isAfterOrEqualTo(LocalDate.now());
        }
    }

    /** 경로나 파서가 어긋나 아무것도 못 찾고 통과하는 일을 막는다. */
    @Test
    void readsImportsAndFullNamesButNotComments() throws IOException {
        Map<String, Set<String>> features = referencedFeatures(Map.of(
                "feature/billing/A.java", """
                        package com.acttub.actingapi.feature.billing;
                        import com.acttub.actingapi.feature.admin.app.AdminService;
                        import static com.acttub.actingapi.feature.ads.app.AdRules.LIMIT;
                        import com.acttub.actingapi.feature.billing.app.Own;
                        /** {@link com.acttub.actingapi.feature.poster.app.Poster} */
                        class A { Object b = com.acttub.actingapi.feature.blog.app.Blog.class; String c = "com.acttub.actingapi.feature.support"; }
                        """));
        assertThat(features).containsExactly(Map.entry("feature/billing/A.java", Set.of("admin", "ads", "blog")));

        // 상수 하나만 읽는 참조. 클래스 파일에는 남지 않는다.
        assertThat(arrows()).containsKey("feature/billing/adapter/web/BillingAdminController.java");
    }

    private static boolean exempted(String file, String domain) {
        return EXEMPTIONS.stream().anyMatch(exemption -> exemption.file().equals(file) && exemption.domains().contains(domain));
    }

    private static Map<String, Set<String>> allowedUses() {
        Map<String, Set<String>> allowed = new HashMap<>();
        DOMAINS.forEach(domain -> allowed.put(domain.name(), domain.uses()));
        return allowed;
    }

    private static String domainOf(String feature) {
        return DOMAINS.stream()
                .filter(domain -> domain.features().contains(feature))
                .map(Domain::name)
                .findFirst()
                .orElseThrow(() -> new AssertionError(feature + " 가 DomainBoundaryTest.DOMAINS 에 없다"));
    }

    private static String domainOfFile(String file) {
        return domainOf(file.split("/")[1]);
    }

    /** {@code feature/...} 아래 파일 → 그 파일이 가리키는 다른 도메인. 다른 도메인을 가리키지 않는 파일은 없다. */
    private static Map<String, Set<String>> arrows() throws IOException {
        Map<String, String> sources = new TreeMap<>();
        try (Stream<Path> files = Files.walk(FEATURES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                sources.put(JAVA_ROOT.relativize(file).toString(), Files.readString(file));
            }
        }
        assertThat(sources).as("feature 아래 소스를 거의 못 찾았다. 경로가 빗나갔다").hasSizeGreaterThan(500);

        Map<String, Set<String>> arrows = new TreeMap<>();
        referencedFeatures(sources).forEach((file, features) -> {
            String from = domainOfFile(file);
            Set<String> domains = new TreeSet<>();
            features.forEach(feature -> domains.add(domainOf(feature)));
            domains.remove(from);
            if (!domains.isEmpty()) {
                arrows.put(file, domains);
            }
        });
        return arrows;
    }

    /** 파일 → 그 파일이 가리키는 다른 기능. 자기 기능은 뺀다. */
    private static Map<String, Set<String>> referencedFeatures(Map<String, String> sources) throws IOException {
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
            String file = unit.getSourceFile().toUri().getPath().substring(1);
            Set<String> features = new TreeSet<>();
            for (ImportTree imported : unit.getImports()) {
                addFeature(features, imported.getQualifiedIdentifier().toString());
            }
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitMemberSelect(MemberSelectTree node, Void unused) {
                    addFeature(features, node.toString());
                    return super.visitMemberSelect(node, unused);
                }
            }.scan(unit.getTypeDecls(), null);
            features.remove(file.split("/")[1]);
            referenced.put(file, features);
        }
        return referenced;
    }

    private static void addFeature(Set<String> features, String name) {
        if (name.startsWith(FEATURE_PACKAGE)) {
            features.add(name.substring(FEATURE_PACKAGE.length()).split("\\.")[0]);
        }
    }
}
