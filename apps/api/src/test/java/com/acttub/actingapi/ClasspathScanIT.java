package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.acttub.actingapi.support.MainSources;
import com.acttub.actingapi.support.ProductionClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.metamodel.Type;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Component;

/**
 * 스캔이 실물을 빠짐없이 잡는지 본다(ADR-042).
 *
 * <p>엔티티·저장소·컴포넌트 등록은 패키지 관례에 얹혀 있다. 엔티티는 {@link ActingApiApplication}의 {@code @EntityScan} 목록,
 * 저장소와 컴포넌트는 그 클래스의 패키지 아래를 훑는다. 클래스가 그 밖으로 나가도 아무것도 실패하지 않는다. 엔티티라면
 * {@code ddl-auto: validate}가 그 엔티티를 검증하지 않고 통과하고, 컴포넌트라면 빈이 하나 덜 뜬다. 그래서 클래스 파일에서
 * 직접 센 것과 컨텍스트에 올라온 것을 견준다. 클래스가 다른 Gradle 모듈의 jar로 옮겨 가도 둘이 같아야 한다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
class ClasspathScanIT {

    private static final JavaClasses CLASSES = ProductionClasses.get();

    @PersistenceContext
    EntityManager entityManager;

    @Autowired
    ApplicationContext context;

    /** 기능을 한 패키지로 모아 파일 수가 달라져도 소스 한 개가 검사에서 빠지면 잡는다. */
    @Test
    void everyProductionSourceIsOnTheClasspath() {
        Set<String> compiled = new TreeSet<>();
        for (JavaClass type : CLASSES) {
            String file = type.getSource().flatMap(source -> source.getFileName()).orElseThrow();
            compiled.add(type.getPackageName().replace('.', '/') + "/" + file);
        }
        assertThat(compiled).as("클래스에서 읽은 소스 경로와 실제 main 소스").isEqualTo(MainSources.javaFiles().keySet());
    }

    @Test
    void everyEntityClassIsManaged() {
        Set<String> declared = names(CLASSES.stream().filter(type -> type.isAnnotatedWith(Entity.class)));
        Set<String> managed = entityManager.getMetamodel().getEntities().stream()
                .map(Type::getJavaType)
                .map(Class::getName)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(declared).as("JPA 엔티티를 찾지 못했다").isNotEmpty();
        assertThat(managed).as("@Entity 클래스와 JPA 가 관리하는 엔티티가 어긋난다. @EntityScan 목록을 본다").isEqualTo(declared);
        System.out.println("엔티티 " + declared.size());
    }

    @Test
    void everyRepositoryInterfaceIsABean() {
        Set<String> declared = names(CLASSES.stream()
                .filter(JavaClass::isInterface)
                .filter(type -> type.isAssignableTo(Repository.class))
                .filter(type -> !type.isAnnotatedWith(NoRepositoryBean.class)));

        assertThat(declared).as("Spring Data 저장소를 찾지 못했다").isNotEmpty();
        assertThat(declared.stream().filter(name -> context.getBeanNamesForType(load(name)).length == 0))
                .as("빈이 없는 저장소 인터페이스. 저장소 스캔(ActingApiApplication 의 패키지) 밖에 있다")
                .isEmpty();
        System.out.println("저장소 " + declared.size());
    }

    /** 조건이 붙은 컴포넌트는 시험 설정에서 꺼질 수 있어 뺀다. 조건부 빈이 뜨는지는 각 기능의 부팅 시험이 본다. */
    @Test
    void everyUnconditionalComponentIsABean() {
        Set<String> declared = names(CLASSES.stream()
                .filter(type -> !type.isInterface() && !type.isAnnotation()
                        && !type.getModifiers().contains(JavaModifier.ABSTRACT))
                .filter(type -> type.isMetaAnnotatedWith(Component.class))
                .filter(type -> !type.isMetaAnnotatedWith(Conditional.class)));

        assertThat(declared).as("조건 없는 컴포넌트를 찾지 못했다").isNotEmpty();
        assertThat(declared.stream().filter(name -> context.getBeanNamesForType(load(name)).length == 0))
                .as("빈이 없는 컴포넌트. 컴포넌트 스캔(ActingApiApplication 의 패키지) 밖에 있다")
                .isEmpty();
        System.out.println("조건 없는 컴포넌트 " + declared.size());
    }

    private static Set<String> names(java.util.stream.Stream<JavaClass> classes) {
        return classes.map(JavaClass::getName).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, ClasspathScanIT.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new AssertionError(name + " 를 시험 클래스패스에서 못 찾았다", exception);
        }
    }
}
