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
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

/*
 * apps/api 는 모듈(modules 아래)과 이 실행 모듈로 나뉜다(ADR-042). 모듈 목록과 순서는 settings.gradle.kts, 모듈이 쓰는 모듈은
 * 각 모듈의 build.gradle.kts 에 있다. 이 프로젝트는 메인 클래스, 모든 도메인을 아는 클래스(openapi, operation),
 * 리소스, 시험을 갖고 jar 하나를 만든다.
 */
allprojects {
    group = "com.acttub"
    version = "0.1.0"

    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "io.spring.dependency-management")
    // 실행 모듈과 같은 Spring Boot 의존성 표를 쓴다. 실행 모듈은 Spring Boot 플러그인이 이 표를 건다.
    configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
        imports { mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES) }
    }
    // 실행 jar 의 BOOT-INF/lib 에 이 이름으로 실린다.
    configure<BasePluginExtension> { archivesName = "acting-api-$name" }
}

allprojects {
    pluginManager.withPlugin("java") {
        configure<JavaPluginExtension> {
            toolchain {
                languageVersion = JavaLanguageVersion.of(25)
            }
        }
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.compilerArgs.add("-parameters")
        }
        dependencies {
            constraints {
                // shortcut: swagger-core 2.2.30 이상은 spec/openapi.json 을 바꾼다(nullable 을 anyOf 대신 type null 로 내는 등).
                // springdoc 3.2.0 이 끌고 오는 2.2.55 를 2.8.6 시절의 2.2.29 로 묶어 스펙을 바이트째 그대로 둔다.
                // 계약 스냅샷을 검토할 때(SOMA-1015) 이 묶음을 풀고 스펙 diff 를 본다.
                for (module in listOf("swagger-annotations-jakarta", "swagger-core-jakarta", "swagger-models-jakarta")) {
                    add("implementation", "io.swagger.core.v3:$module") { version { strictly("2.2.29") } }
                }
                // google-genai 1.68.0 이 끌고 오는 guava 33.4.0 에 보안 경보가 있다(GHSA-xxph-c9ww-hj94). 고친 판으로 올린다.
                add("implementation", "com.google.guava:guava:33.7.2-jre")
            }
        }
    }
}

dependencies {
    // 모듈 전부. 실행 jar 에 모두 실린다.
    for (module in subprojects) {
        implementation(project(module.path))
    }

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.wiremock:wiremock-standalone:3.13.3") // Apache-2.0
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // 패키지 순환과 층 방향을 CI 에서 빨간불로 잡는다 (docs/ARCHITECTURE.md 「api 층 규칙」).
    // 모듈 사이 방향은 컴파일러가 막지만, 한 모듈 안의 층과 기능 사이는 이 검사가 막는다(ADR-042).
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")

    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// CI 는 시험을 러너 둘에서 나눠 돌린다(-PtestHalf=1 과 2, ci.yml 의 api_test). 1 은 아래 도메인이고 2 는 나머지 전부라, 새 패키지가
// 생겨도 빠지지 않는다. 같은 Spring 설정을 쓰는 클래스가 갈리면 기동이 늘어 도메인으로 가른다. 12-25 에 잰 시간의 51% 가 1 이다.
val firstHalf = listOf("account", "coaching", "community").map { "com/acttub/actingapi/$it/**" }
// 저장소 문서만 바뀐 PR 은 그 문서를 읽는 시험만 돌린다(-PtestTag=docs, DocsTagTest).
val testTag = providers.gradleProperty("testTag").orNull

fun JavaForkOptions.configureTestDocker() {
    // testcontainers 가 쓰는 docker-java 는 기본 Docker API 버전이 1.32 인데,
    // 최신 Docker Engine 은 그 버전을 400 으로 거부한다("Could not find a valid Docker environment"
    // 로 보인다). 최소로 올려 준다.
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
}

tasks.register<JavaExec>("regenerateFingerprint") {
    configureTestDocker()
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.acttub.actingapi.flyway.FlywaySupport"
}

tasks.withType<Test>().configureEach {
    configureTestDocker()
    useJUnitPlatform { testTag?.let { includeTags(it) } }
    when (val half = providers.gradleProperty("testHalf").orNull) {
        null -> {}
        "1" -> include(firstHalf)
        "2" -> exclude(firstHalf)
        else -> error("testHalf 는 1 이나 2 다: $half")
    }
    // Spring context가 많은 전체 스위트는 기본 512MB worker에서 후반부 OOM이 재현됐다.
    // CI 정본 명령(./gradlew test)이 추적되지 않는 로컬 init script 없이 완주하게 고정한다.
    // 1g 에서도 블로그 IT 가 더해진 뒤 종료 단계 OOM(memory-worker)이 났다(2026-11-01).
    // 1536m 에서는 저장소 고정 테스트가 300개쯤 더해진 뒤 CI 와 로컬에서 "Java heap space" 로 실행기가 죽었다(2026-11-26).
    // 2g 에서는 띄워 둔 Spring 컨텍스트만 1.8GB 라 끝 무렵 ScriptSplitLongLineTest 에서 다시 죽었다(2026-12-29).
    maxHeapSize = "3g"
    // 설정(@Import·properties)이 다른 클래스마다 Spring 컨텍스트가 새로 떠서 한 줄로 돌면 느리다(SOMA-552).
    // fork 마다 JVM 이 따로라 PostgresContainerSupport 의 컨테이너도 fork 마다 따로 뜬다.
    // 3·4 로 올려도 CI(4코어)에서 빨라지지 않았다. 2 에서 이미 CPU 를 85% 넘게 쓰고, 늘린 fork 마다 컨텍스트가
    // 다시 떠서 일의 합이 늘었다. 4 는 메모리 16GB 중 14.6GB 를 썼다(SOMA-1215, 값마다 5번 잼, 2026-12-02).
    maxParallelForks = 2
    systemProperty("file.encoding", "UTF-8")
    // ValueCheckCatalogIT 가 기능 스펙의 「상태」 표를 읽는다. 스펙만 고쳐도 테스트가 다시 돌게 입력으로 둔다.
    inputs.files(fileTree("../../docs/specs")).withPropertyName("featureSpecs").withPathSensitivity(PathSensitivity.RELATIVE)
    // TableOwnerTest 가 구조 문서의 「테이블 주인」 표와 main 소스 파일을 읽는다. 둘만 고쳐도 다시 돌게 입력으로 둔다.
    inputs.file("../../docs/ARCHITECTURE.md").withPropertyName("architecture").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree("src/main/java"), fileTree("modules") { include("*/src/main/java/**") })
        .withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
    // DomainBoundaryTest 가 모듈 순서와 모듈이 쓰는 모듈을 읽는다.
    inputs.files("settings.gradle.kts", fileTree("modules") { include("*/build.gradle.kts") })
        .withPropertyName("moduleBuildFiles").withPathSensitivity(PathSensitivity.RELATIVE)
    // EnvExampleTest 가 서버 .env 견본과 compose 를 읽는다. 둘만 고쳐도 다시 돌게 입력으로 둔다.
    inputs.file("../../deploy/home/.env.example").withPropertyName("envExample").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("../../deploy/home/compose.yml").withPropertyName("compose").withPathSensitivity(PathSensitivity.RELATIVE)

    // 로컬 .env 를 테스트가 읽지 못하게 막는다(DotenvEnvironmentPostProcessor). 이 가드가
    // 없으면 실 API 키가 흘러들어, 스텁을 쓰는 줄 알았던 테스트가 진짜 호출을 하게 된다.
    systemProperty("acttub.dotenv.enabled", "false")
    // Langfuse 설정은 프로세스 환경에서만 읽는다(LangfuseTelemetry). 셸에 키가 있어도 테스트가 진짜 Langfuse 에 보내거나
    // 기록을 지우지 않게 키를 비운다(BackgroundSchedulesIT 가 지우기 작업을 매초 돌린다).
    environment("LANGFUSE_PUBLIC_KEY", "")
    environment("LANGFUSE_SECRET_KEY", "")

    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// 오디션 공고 수집은 기본이 켜짐이고 기동 2분 뒤 바깥 사이트를 읽는다. 로컬 실행은 끈다. 켜 보려면 환경 변수로 true 를 준다.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    environment("AUDITION_ENABLED", System.getenv("AUDITION_ENABLED") ?: "false")
}

// `./gradlew test jacocoTestReport` → build/reports/jacoco/test/ (html, Sonar 가 읽는 xml).
// 시험은 모두 이 프로젝트에 있으므로 모듈의 클래스도 이 보고서가 함께 센다.
// platform/schema와 operation/schema를 뺀다. 각 기능 패키지에 둔 엔티티는 보고서에 포함한다.
tasks.named<JacocoReport>("jacocoTestReport") {
    reports {
        xml.required = true
        html.required = true
    }
    val mains = listOf(sourceSets.main.get()) + subprojects.map { it.the<SourceSetContainer>()["main"] }
    sourceDirectories.setFrom(mains.map { it.allJava.sourceDirectories })
    classDirectories.setFrom(mains.map { main -> main.output.classesDirs.asFileTree.matching { exclude("**/schema/**") } })
}

// Sonar 가 Java 의 타입을 풀 외부 jar 를 build/sonar 에 모은다(sonar-project.properties 의 sonar.java.libraries·test.libraries).
// 운영 코드: 모듈의 implementation 의존성은 이 프로젝트의 compileClasspath 에 없어서, 실행 jar 에 실리는 runtimeClasspath 를 쓴다.
// 시험: 시험은 모두 이 프로젝트에 있으므로 testCompileClasspath 를 쓴다.
// 각각 한 그래프로 풀리므로 같은 라이브러리는 한 판만 들어간다. 모듈의 클래스는 jar 가 아니라 클래스 폴더를 Sonar 설정이 가리킨다.
tasks.register<Sync>("sonarLibraries") {
    fun externalJars(configuration: String) = configurations[configuration].incoming
        .artifactView { componentFilter { it !is ProjectComponentIdentifier } }.files
    into(layout.buildDirectory.dir("sonar"))
    into("main") { from(externalJars("runtimeClasspath")) }
    into("test") { from(externalJars("testCompileClasspath")) }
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
