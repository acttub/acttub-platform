package com.acttub.actingapi.support;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * 시험 클래스를 뺀 앱 클래스 전부의 ArchUnit 그래프. 시험 JVM 하나에 한 번만 만든다.
 *
 * <p>그래프 하나가 힙을 150MB쯤 쓴다(클래스 2,339개). 시험 클래스의 static 필드에 둔 그래프는 그 포크가 끝날 때까지 남아서,
 * 시험마다 따로 만들면 Spring 컨텍스트 캐시와 함께 시험 힙(2g)을 넘는다. 시험 클래스가 어느 포크에 모이느냐에 따라 넘기도 하고
 * 안 넘기도 해서, 패키지 이름만 바꿔도 메모리 부족이 났다.
 */
public final class ProductionClasses {

    private static JavaClasses classes;

    private ProductionClasses() {
    }

    public static synchronized JavaClasses get() {
        if (classes == null) {
            classes = new ClassFileImporter()
                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                    .importPackages("com.acttub.actingapi");
        }
        return classes;
    }
}
