package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.support.MainSources;
import com.acttub.actingapi.support.ProductionClasses;
import com.tngtech.archunit.core.domain.JavaClass;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/**
 * 앱 리소스는 {@link AppResources} 에서만 꺼낸다. 까닭은 그 클래스에 있다. 허용한 파일 가운데 요청 중에 읽을 수 있는 것은 만료일을
 * 적은 하나뿐이다.
 */
class JarResourceBoundaryTest {

    private static final Pattern JAR_READ = Pattern.compile("\\bgetResource(AsStream|s)?\\s*\\(|\\bgetSystemResource"
            + "|\\bClassPathResource\\b|\\bResourceLoader\\b|ResourcePatternResolver\\b|\"classpath\\*?:");

    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|(?m)^\\s*//.*$", Pattern.DOTALL);

    /** jar 를 직접 가리켜도 되는 파일과 까닭. */
    private static final Map<String, String> ALLOWED = Map.of(
            "platform/resource/AppResources.java", "켜질 때 폴더를 통째로 읽는 곳",
            "account/consent/adapter/ConsentDocumentPublisher.java", "켜질 때 동의 문서를 발행하며 읽는다",
            "account/consent/adapter/DeployedReconsentSchedule.java", "처음 묻는 요청이 manifest 를 한 번 읽는다. 켜질 때로 옮기는 것은 SOMA-1312(#1829). 만료 2027-01-31",
            "content/admissions/app/AdmissionsCatalog.java", "빈을 만들지 정하는 조건(@ConditionalOnResource)이다");

    @Test
    void onlyTheListedFilesTouchTheJar() throws Exception {
        Set<String> readers = new TreeSet<>();
        for (Map.Entry<String, Path> file : MainSources.appFiles().entrySet()) {
            if (JAR_READ.matcher(COMMENT.matcher(Files.readString(file.getValue())).replaceAll("")).find()) {
                readers.add(file.getKey());
            }
        }

        assertThat(readers)
                .as("jar 를 직접 읽지 말고 AppResources.text·open·bytes 로 꺼낸다. 새 폴더면 AppResources.FOLDERS 에 넣는다")
                .containsExactlyInAnyOrderElementsOf(ALLOWED.keySet());
    }

    @Test
    void everyClassThatTakesAResourceIsBuiltAtStartup() {
        Set<String> lazy = new TreeSet<>();
        for (JavaClass type : ProductionClasses.get()) {
            boolean takes = type.getMethodCallsFromSelf().stream().anyMatch(call ->
                    call.getTargetOwner().isEquivalentTo(AppResources.class) && !call.getName().equals("initialize"));
            if (takes && !type.isEquivalentTo(AppResources.class) && !builtAtStartup(type)) {
                lazy.add(type.getName());
            }
        }

        assertThat(lazy)
                .as("빈이 아니면, 이 클래스를 쓰는 빈의 생성자에서 AppResources.initialize(<클래스>.class) 를 부른다")
                .isEmpty();
    }

    private static boolean builtAtStartup(JavaClass type) {
        return type.isMetaAnnotatedWith(Component.class)
                || type.getAccessesToSelf().stream().anyMatch(access -> access.getOrigin().isAnnotatedWith(Bean.class))
                || type.getDirectDependenciesToSelf().stream().map(dependency -> dependency.getOriginClass())
                        .flatMap(origin -> origin.getCodeUnits().stream())
                        .filter(unit -> unit.getMethodCallsFromSelf().stream().anyMatch(call ->
                                call.getTargetOwner().isEquivalentTo(AppResources.class) && call.getName().equals("initialize")))
                        .flatMap(unit -> unit.getReferencedClassObjects().stream())
                        .anyMatch(reference -> reference.getRawType().equals(type));
    }
}
