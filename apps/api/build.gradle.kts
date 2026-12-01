// Spring Boot 플러그인(buildpack)이 끌고 오는 commons-lang3 3.16.0 에 보안 경보가 있다(GHSA-j288-q9x7-2f5v).
// 빌드 도구 쪽 경로뿐이고 앱은 3.21.0 을 쓴다. 고친 판으로 올린다.
buildscript {
    dependencies {
        constraints {
            classpath("org.apache.commons:commons-lang3:3.18.0")
        }
    }
}

plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.2.0"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.acttub"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

/*
 * openpnp OpenCV 는 모든 플랫폼의 네이티브(약 110MB)를 한 jar 에 싣는다. 운영 서버는 x86_64 리눅스 하나라
 * (.github/workflows/deploy.yml) 그 네이티브만 남긴 jar 를 만들어 쓴다 — 리눅스 .so 는 glibc·libstdc++ 밖에 기대지
 * 않아 이미지에 따로 깔 것이 없다. 로컬 맥에서 실제 얼굴 찾기를 돌려 볼 때만 -PopencvAllPlatforms 로 다 남긴다.
 */
val opencvBundle = configurations.create("opencvBundle") { isTransitive = false }
val opencvLinuxJar = tasks.register<Jar>("opencvLinuxJar") {
    val allPlatforms = findProperty("opencvAllPlatforms") != null
    // 남길 플랫폼이 바뀌면 다시 만든다(제외 목록만으로는 최신 판정이 바뀌지 않았다).
    inputs.property("opencvAllPlatforms", allPlatforms)
    // 이름이 갈려야 맥 실행용 jar 가 운영 jar 로 남지 않는다.
    archiveFileName.set(if (allPlatforms) "opencv-4.9.0-0-all.jar" else "opencv-4.9.0-0-linux-x86_64.jar")
    destinationDirectory.set(layout.buildDirectory.dir("opencv"))
    from({ zipTree(opencvBundle.singleFile) }) {
        if (!allPlatforms) {
            exclude("nu/pattern/opencv/osx/**", "nu/pattern/opencv/windows/**",
                "nu/pattern/opencv/linux/ARM*/**", "nu/pattern/opencv/linux/x86_32/**")
        }
        exclude("META-INF/MANIFEST.MF")
    }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
    // shortcut: swagger-core 2.2.30 이상은 spec/openapi.json 을 바꾼다(nullable 을 anyOf 대신 type null 로 내는 등).
    // springdoc 3.2.0 이 끌고 오는 2.2.55 를 2.8.6 시절의 2.2.29 로 묶어 스펙을 바이트째 그대로 둔다.
    // 계약 스냅샷을 검토할 때(SOMA-1015) 이 묶음을 풀고 스펙 diff 를 본다.
    constraints {
        for (module in listOf("swagger-annotations-jakarta", "swagger-core-jakarta", "swagger-models-jakarta")) {
            implementation("io.swagger.core.v3:$module") { version { strictly("2.2.29") } }
        }
    }
    implementation("com.nimbusds:nimbus-jose-jwt:10.10")
    implementation(platform("software.amazon.awssdk:bom:2.31.30"))
    implementation("software.amazon.awssdk:s3")
    // runtimeOnly 가 아니라 implementation 이다. 제약명 문자열로 유니크 위반을 가르는 코드가
    // PSQLException.getServerErrorMessage().getConstraint() 를 컴파일 타임에 참조한다 (apps/api/CONTRACT.md §6 #10).
    implementation("org.postgresql:postgresql")

    implementation("com.google.genai:google-genai:1.68.0")
    // google-genai 1.68.0 이 끌고 오는 guava 33.4.0 에 보안 경보가 있다(GHSA-xxph-c9ww-hj94). 고친 판으로 올린다.
    constraints {
        implementation("com.google.guava:guava:33.7.2-jre")
    }
    implementation("com.networknt:json-schema-validator:3.0.9")

    // 대본 원본 파일의 글자 뽑기(reading.script). 둘 다 Apache-2.0. commons-logging 은 spring-jcl 이 같은 API 를 준다.
    implementation("org.apache.pdfbox:pdfbox:3.0.8") {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    implementation("kr.dogfoot:hwplib:1.1.11")

    // 오디션 공고 목록 페이지의 표 읽기(app.audition). MIT.
    implementation("org.jsoup:jsoup:1.23.2")

    // 챌린지 공개 참여작의 얼굴 찾기(challenge.entry 얼굴 모자이크). OpenCV FaceDetectorYN(YuNet) 을 쓴다.
    // OpenCV 는 Apache-2.0, YuNet 모델은 MIT(resources/models/face/LICENSE-yunet.txt). 위 opencvLinuxJar 를 본다.
    opencvBundle("org.openpnp:opencv:4.9.0-0")
    implementation(files(opencvLinuxJar))

    // 파이썬 observability.py 대응(M5 §D). starter 가 MVC 예외를 자동으로 잡아 보내고
    // BeforeSendCallback 빈을 물어 간다. DSN 이 비면 SDK 스스로 꺼지므로 로컬·테스트는 조용하다.
    implementation("io.sentry:sentry-spring-boot-4-starter:8.65.0")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // 패키지 순환을 CI 에서 빨간불로 잡는다 (ADR-016). 단일 모듈이라 컴파일러가
    // 방향을 강제하지 못하므로 이 검사가 유일한 관문이다.
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // Spring context가 많은 전체 스위트는 기본 512MB worker에서 후반부 OOM이 재현됐다.
    // CI 정본 명령(./gradlew test)이 추적되지 않는 로컬 init script 없이 완주하게 고정한다.
    // 1g 에서도 블로그 IT 가 더해진 뒤 종료 단계 OOM(memory-worker)이 났다(2026-11-01).
    // 1536m 에서는 저장소 고정 테스트가 300개쯤 더해진 뒤 CI 와 로컬에서 "Java heap space" 로 실행기가 죽었다(2026-11-26).
    maxHeapSize = "2g"
    // 설정(@Import·properties)이 다른 클래스마다 Spring 컨텍스트가 새로 떠서 한 줄로 돌면 느리다(SOMA-552).
    // fork 마다 JVM 이 따로라 PostgresContainerSupport 의 컨테이너도 fork 마다 따로 뜬다.
    maxParallelForks = 2
    systemProperty("file.encoding", "UTF-8")
    // ValueCheckCatalogIT 가 기능 스펙의 「상태」 표를 읽는다. 스펙만 고쳐도 테스트가 다시 돌게 입력으로 둔다.
    inputs.files(fileTree("../../docs/specs")).withPropertyName("featureSpecs").withPathSensitivity(PathSensitivity.RELATIVE)
    // TableOwnerTest 가 구조 문서의 「테이블 주인」 표와 main 소스 파일을 읽는다. 둘만 고쳐도 다시 돌게 입력으로 둔다.
    inputs.file("../../docs/ARCHITECTURE.md").withPropertyName("architecture").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree("src/main/java")).withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
    // EnvExampleTest 가 서버 .env 견본과 compose 를 읽는다. 둘만 고쳐도 다시 돌게 입력으로 둔다.
    inputs.file("../../deploy/home/.env.example").withPropertyName("envExample").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("../../deploy/home/compose.yml").withPropertyName("compose").withPathSensitivity(PathSensitivity.RELATIVE)

    // 로컬 .env 를 테스트가 읽지 못하게 막는다(DotenvEnvironmentPostProcessor). 이 가드가
    // 없으면 실 API 키가 흘러들어, 스텁을 쓰는 줄 알았던 테스트가 진짜 호출을 하게 된다.
    systemProperty("acttub.dotenv.enabled", "false")
    // Langfuse 설정은 프로세스 환경에서만 읽는다(LangfuseTelemetry). 셸에 키가 있어도 테스트가 진짜 Langfuse 에 보내거나
    // 기록을 지우지 않게 주소를 비운다(BackgroundSchedulesIT 가 지우기 작업을 매초 돌린다).
    environment("LANGFUSE_HOST", "")

    // testcontainers 가 쓰는 docker-java 는 기본 Docker API 버전이 1.32 인데,
    // 최신 Docker Engine 은 그 버전을 400 으로 거부한다("Could not find a valid Docker environment"
    // 로 보인다). 최소로 올려 준다. 환경변수가 이미 있으면 그쪽을 존중한다.
    // 환경변수가 이미 있으면 그 값을 존중하되, 시스템 프로퍼티에는 항상 같은 값을 넣는다.
    // docker-java 는 api.version 시스템 프로퍼티를 우선 보므로, 환경변수만 있으면
    // 기본 1.32 로 접속하다 최신 Engine 에서 400 을 받는다.
    val dockerApiVersion = System.getenv("DOCKER_API_VERSION") ?: "1.41"
    environment("DOCKER_API_VERSION", dockerApiVersion)
    systemProperty("api.version", dockerApiVersion)
    // Docker Desktop(macOS)은 소켓을 ~/.docker/run/docker.sock 에 둔다.
    val desktopSocket = File(System.getProperty("user.home"), ".docker/run/docker.sock")
    if (System.getenv("DOCKER_HOST") == null && desktopSocket.exists()) {
        environment("DOCKER_HOST", "unix://${desktopSocket.absolutePath}")
        environment("TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE", "/var/run/docker.sock")
    }
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// `./gradlew test jacocoTestReport` → build/reports/jacoco/test/ (html, Sonar 가 읽는 xml).
// schema(JPA 엔티티·JpaConverter)는 JPQL 이 이름으로만 참조해 0% 로 잡히는 선언이라 뺀다.
tasks.named<JacocoReport>("jacocoTestReport") {
    reports {
        xml.required = true
        html.required = true
    }
    classDirectories.setFrom(files(classDirectories.files.map { fileTree(it) { exclude("**/schema/**") } }))
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName = "acting-api.jar"
    // 얼굴 찾기(OpenCV)가 System.load 로 네이티브를 올린다. Java 24 부터 이것이 경고를 내고, 앞으로 막는다고 예고돼 있다(JEP 472).
    // `java -jar` 로 띄울 때 JVM 이 이 줄을 읽어 클래스패스 코드의 네이티브 접근을 허용한다(Dockerfile 의 ENTRYPOINT).
    manifest { attributes("Enable-Native-Access" to "ALL-UNNAMED") }
}

// 동의 문서와 심사 공고는 `src/main/resources/` 에 있어 기본 규칙대로 jar 에 실린다.
// 🔁 **정본이 여기로 넘어왔다(SOMA-403 5단계).** 그전에는 파이썬 트리(`apps/api/acting-api/`)가
// 원본이고 이 태스크가 그것을 복사해 넣었다 — 파이썬을 지우면 **jar 에 문서가 빠진 채 빌드가
// 통과하고**, 기동은 경고 한 줄만 남기고 동의 게이트가 조용히 열려 버린다
// (`ConsentDocumentPublisher` 는 어떤 실패도 기동을 막지 않는다).
//
// 파일 이름을 어디에도 적지 않는다. 방침 버전이 오르면(privacy_v2 → v3, SOMA-326) manifest 는
// 새 파일을 가리키는데 목록은 그대로라 **부팅이 FileNotFoundException 으로 죽는다** — 실제로
// 그렇게 깨졌다. 발행은 manifest 가 가리키는 판만 한다. 옛 판 파일을 지우는 조건은 consent-docs/README.md 에 있다.
tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
    // 발행 절차 문서는 문서일 뿐이라 싣지 않는다. 파일들 옆에 두는 이유는 절차와 대상이
    // 갈리면 방침을 올릴 때 절차를 안 보게 되기 때문이다.
    exclude("consent-docs/README.md", "admissions/README.md")
}
