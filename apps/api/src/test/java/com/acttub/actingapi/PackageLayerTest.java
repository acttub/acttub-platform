package com.acttub.actingapi;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.acttub.actingapi.support.ProductionClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Component;

/** 한 기능을 한 패키지에 둔다(ADR-043). 문서에 적지 않은 기능도 검사하도록 제품 클래스에서 대상을 찾는다. */
@Tag("docs")
class PackageLayerTest {
    private static final String ROOT = "com.acttub.actingapi";

    // 배관·외부 연동과 실행 모듈은 기능 목록에 속하지 않는다.
    private static final JavaClasses FEATURES = ProductionClasses.get().that(resideOutsideOfPackages(
            ROOT, ROOT + ".platform..", ROOT + ".integration..", ROOT + ".openapi..", ROOT + ".operation..", ROOT + ".warmup.."));

    private static final List<String> PACKAGES = FEATURES.stream()
            .map(JavaClass::getPackageName)
            .distinct()
            .map(name -> name.substring(ROOT.length() + 1).replace('.', '/'))
            .sorted()
            .toList();

    @Test
    void featurePackagesMatchArchitecture() throws IOException {
        List<String> listed = Files.readAllLines(Path.of("../../docs/ARCHITECTURE.md")).stream()
                .dropWhile(line -> !line.equals("#### 기능별 패키지 구조"))
                .skip(1)
                .takeWhile(line -> !line.startsWith("#"))
                .filter(line -> line.startsWith("- "))
                .toList();

        assertThat(listed).as("ARCHITECTURE의 기능 목록과 실제 패키지가 다르다")
                .isNotEmpty()
                .containsExactlyInAnyOrderElementsOf(PACKAGES.stream().map(path -> "- `" + path + "`").toList());
    }

    @Test
    void featuresHaveNoSubpackages() {
        assertThat(PACKAGES).allSatisfy(path -> assertThat(path)
                .as("기능은 <모듈>/<기능> 한 패키지에 둔다")
                .matches("[a-z]+/[a-z]+"));
    }

    @Test
    void featureNamesAreUniqueAcrossModules() {
        assertThat(PACKAGES).as("여러 모듈에 같은 이름의 기능을 두지 않는다")
                .hasSizeGreaterThan(1)
                .extracting(path -> path.substring(path.indexOf('/') + 1))
                .doesNotHaveDuplicates();
    }

    @Test
    void rulesKnowNoFramework() {
        noClasses().that().haveNameMatching(".*Rules(\\$.*)?")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..", "org.hibernate..", "jakarta.persistence..", "jakarta.validation..",
                        "com.fasterxml.jackson..", "tools.jackson..", "io.swagger..")
                .because("순수 규칙은 프레임워크 없이 실행할 수 있어야 한다")
                .check(FEATURES);
    }

    @Test
    void repositoriesAndEntitiesStayPrivate() {
        noClasses().that().arePublic()
                .should().beAssignableTo(Repository.class)
                .orShould().beAnnotatedWith(Entity.class)
                .because("저장소와 엔티티는 기능 안에 두고 다른 기능에는 필요한 메서드만 내준다")
                .check(FEATURES);
    }

    @Test
    void componentsAreNotRecords() {
        noClasses().that().areMetaAnnotatedWith(Component.class)
                .should().beAssignableTo(Record.class)
                .because("Spring 빈을 record로 만들면 의존 객체에 대한 접근자가 생기고 상속을 통한 대리가 막힌다")
                .check(FEATURES);
    }
}
