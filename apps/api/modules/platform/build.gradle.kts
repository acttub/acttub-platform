// 배관. 모든 모듈이 쓰는 라이브러리를 api 로 내놓는다.
dependencies {
    api("org.springframework.boot:spring-boot-starter-webmvc")
    api("org.springframework.boot:spring-boot-starter-actuator")
    api("io.micrometer:micrometer-registry-prometheus")
    api("org.springframework.boot:spring-boot-starter-data-jpa")
    api("org.springframework.boot:spring-boot-starter-validation")
    api("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    api("org.springframework.boot:spring-boot-starter-flyway")
    api("org.flywaydb:flyway-database-postgresql")
    api("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
    // runtimeOnly 가 아니다. 제약명 문자열로 유니크 위반을 가르는 코드가
    // PSQLException.getServerErrorMessage().getConstraint() 를 컴파일 타임에 참조한다 (apps/api/CONTRACT.md §6 #10).
    api("org.postgresql:postgresql")
    // 실패 분류(FailureClassifier)가 S3 예외를 가른다. 파일 저장소 연동(integration/storage)도 이 SDK 를 쓴다.
    api(platform("software.amazon.awssdk:bom:2.31.30"))
    api("software.amazon.awssdk:s3")
    // 파이썬 observability.py 대응(M5 §D). starter 가 MVC 예외를 자동으로 잡아 보내고
    // BeforeSendCallback 빈을 물어 간다. DSN 이 비면 SDK 스스로 꺼지므로 로컬·테스트는 조용하다.
    api("io.sentry:sentry-spring-boot-4-starter:8.65.0")
}
