package com.acttub.actingapi;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.acttub.actingapi.support.ProductionClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import org.junit.jupiter.api.Test;

/**
 * 패키지 사이에 순환 의존이 없음을 강제한다 (docs/ARCHITECTURE.md 「api 층 규칙」).
 *
 * <p>모듈 사이 순환은 Gradle 이 막지만 한 모듈 안의 패키지 사이 순환은 컴파일러가 막아주지 않는다(ADR-042).
 * <b>이 테스트를 지우면 모듈 안의 방향을 지키는 장치가 사라진다.</b>
 *
 * <p>층(L0→L4)까지 박지는 않는다. 패키지 구성이 확정된 상태가 아니라, 층을 명시하면 규칙
 * 자체가 유지보수 대상이 된다. 층 방향은 {@link PackageLayerTest}가 따로 본다.
 *
 * <p><b>⚠ 묶음이 생기면 슬라이스를 손으로 갈라줘야 한다.</b> 종전에는
 * {@code slices().matching("com.acttub.actingapi.(*)..")} 였는데, 이 매처는 <b>첫 하위 패키지
 * 하나로만</b> 가른다. {@code platform} 접두어가 붙는 순간 그 아래 일곱 조각이 슬라이스
 * <i>하나</i>로 뭉쳐, 조각들 사이의 순환이 검사에서 사라진다 — 그런데도 테스트는 초록이다.
 * 그래서 {@link #BY_UNIT}이 묶음 접두어를 한 겹 벗겨 <b>재편 전과 같은 단위</b>로
 * 가른다. 묶음이 늘면 {@link #BUNDLES}에 이름을 더하는 것이 전부이고, <b>그것을 빠뜨리는 것이
 * 이 파일의 진짜 실패 모드다</b> — 순환은 그것을 못 잡으므로 {@link #everyBundleIsInTheList}가
 * 따로 잡는다.
 *
 * <p>🔎 <b>묶음 자체를 슬라이스로 삼는 것은 답이 아니었다.</b> 그렇게 하면 배관 안의 어떤 조각이
 * 도메인을 참조하는 것만으로 {@code platform ↔ 도메인} 순환이 잡히는데, 도메인은 반대로
 * {@code platform/ledger}의 교환 타입을 쓰기 때문이다. 둘 다 설계상 의도된 간선이라 금지할
 * 것이 아니다. (이 판단을 끌어냈던 예시 {@code platform/harness}는 `SOMA-403` 4단계에서
 * 사라졌지만, 같은 형태는 {@code platform/security}·{@code operation}이 그대로 갖는다.) 금지 대상은 <b>기능끼리의 직접 import</b>이고, 그 규칙은
 * 한정이 풀리는 SOMA-397 13단계에 {@link PackageLayerTest}로 들어온다.
 */
class PackageCycleTest {

    private static final String ROOT = "com.acttub.actingapi";

    /** 첫 두 마디를 한 조각으로 보는 묶음. 배관·외부 연동과 도메인 모듈이다(ADR-042). */
    private static final List<String> BUNDLES = List.of("platform", "integration", "account", "entitlement", "library", "coaching",
            "reading", "notification", "community", "content", "billing");

    /**
     * 묶음이 아닌 최상위 패키지. 모든 기능을 알아야 해서 실행 모듈에 두는 클래스가 산다(ADR-042). 패키지 하나가 조각 하나다.
     * {@code openapi}는 문서 전체를 다듬으며 리포트·연습 DTO 를 직접 참조하고, {@code operation}은 여러 도메인의 Port 를 구현한다.
     * {@code warmup}은 서버가 켜질 때 도메인과 배관의 공통 경로를 함께 지난다.
     */
    private static final List<String> PROGRAM_PACKAGES = List.of("openapi", "operation", "warmup");

    /** 배관의 platform.web, 기능의 coaching.coach, 실행 모듈의 operation이 각각 한 조각이다. */
    private static final SliceAssignment BY_UNIT = new SliceAssignment() {

        @Override
        public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
            return unitOf(javaClass.getPackageName())
                    .map(unit -> SliceIdentifier.of(unit))
                    .orElseGet(SliceIdentifier::ignore);
        }

        @Override
        public String getDescription() {
            return "묶음 안 한 조각 또는 최상위 패키지";
        }
    };

    /** 할당 규칙 자체. 아래 검사가 이것을 직접 부르므로 규칙과 그 검사가 같은 것을 본다. */
    private static Optional<String> unitOf(String packageName) {
        if (!packageName.startsWith(ROOT + ".")) {
            return Optional.empty();
        }
        String[] parts = packageName.substring(ROOT.length() + 1).split("\\.");
        if (!BUNDLES.contains(parts[0]) || parts.length < 2) {
            // 묶음 직속 클래스(...platform.Foo)는 묶음 이름 자체를 조각으로 삼는다. 지금은 그런
            // 클래스가 없지만, 무시하면 검사에서 조용히 빠지는 자리가 하나 생긴다.
            return Optional.of(parts[0]);
        }
        return Optional.of(parts[0] + "." + parts[1]);
    }

    private static final JavaClasses CLASSES = ProductionClasses.get();

    @Test
    void packagesAreFreeOfCycles() {
        slices().assignedFrom(BY_UNIT).should().beFreeOfCycles().check(CLASSES);
    }

    /** 검사 대상을 잘못 나누면 패키지가 한 조각으로 뭉쳐 순환이 있어도 통과한다. */
    @Test
    void everyBundleActuallySplitsIntoSlices() {
        Set<String> units = CLASSES.stream()
                .map(JavaClass::getPackageName)
                .map(PackageCycleTest::unitOf)
                .flatMap(Optional::stream)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(units)
                .as("조각이 둘 미만이면 순환은 나올 수 없다 — 할당이 빗나갔다")
                .hasSizeGreaterThan(1);

        assertThat(BUNDLES)
                .as("묶음 목록이 비면 아래 루프가 아무것도 검사하지 않는다")
                .isNotEmpty();

        // 기능 하나뿐인 도메인 모듈(권한·영상 보관함·대본 리딩·알림)은 조각도 하나다. 안 갈리면 조각이 묶음 이름 자체가 된다.
        for (String bundle : BUNDLES) {
            assertThat(units.stream().filter(unit -> unit.startsWith(bundle + ".")).toList())
                    .as("%s 묶음이 조각으로 안 갈렸다 — 조각을 나누는 기준을 확인한다", bundle)
                    .isNotEmpty();
        }
    }

    private static final Set<String> PACKAGES = CLASSES.stream()
            .map(JavaClass::getPackageName)
            .filter(name -> name.startsWith(ROOT + "."))
            .map(name -> name.substring(ROOT.length() + 1))
            .collect(Collectors.toCollection(TreeSet::new));

    @Test
    void nothingLivesOutsideTheBundles() {
        Set<String> known = new TreeSet<>(BUNDLES);
        known.addAll(PROGRAM_PACKAGES);
        assertThat(PACKAGES.stream().map(name -> name.split("\\.")[0]).collect(Collectors.toSet()))
                .as("최상위 패키지는 모듈이나 실행 모듈의 패키지여야 한다")
                .isEqualTo(known);
    }

    /** 실행 모듈의 작업 장부는 operation 한 조각에 속한다. 그 밖에 하위 패키지를 둔 곳은 조각을 나눈다. */
    @Test
    void everyBundleIsInTheList() {
        assertThat(PACKAGES.stream()
                .filter(name -> name.contains(".") && !name.equals("operation.schema"))
                .map(name -> name.substring(0, name.indexOf('.')))
                .collect(Collectors.toSet()))
                .as("하위 패키지가 있는 묶음은 BUNDLES에 등록해 내부의 순환도 확인한다")
                .isEqualTo(Set.copyOf(BUNDLES));
    }
}
