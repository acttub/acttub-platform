// 외부 연동. 배관만 쓴다.

/*
 * openpnp OpenCV 는 모든 플랫폼의 네이티브(약 110MB)를 한 jar 에 싣는다. 운영 서버는 x86_64 리눅스 하나라
 * (.github/workflows/deploy.yml) 그 네이티브만 남긴 jar 를 만들어 쓴다 — 리눅스 .so 는 glibc·libstdc++ 밖에 기대지
 * 않아 이미지에 따로 깔 것이 없다. 로컬에서 앱을 실행할 때 -PopencvAllPlatforms 로 다 남길 수 있다.
 */
val opencvBundle = configurations.create("opencvBundle") { isTransitive = false }
val allPlatforms = findProperty("opencvAllPlatforms") != null
val opencvLinuxJar = tasks.register<Jar>("opencvLinuxJar") {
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

// 가짜 검출기를 쓰는 시험도 실제 OpenCV로 흐린다. 운영 jar의 클래스와 리눅스 파일은 중복해서 싣지 않는다.
if (!allPlatforms && System.getProperty("os.name").startsWith("Mac")) {
    val macNatives = tasks.register<Jar>("opencvMacTestNatives") {
        archiveClassifier.set("opencv-mac-test")
        from({ zipTree(opencvBundle.singleFile) }) { include("nu/pattern/opencv/osx/**") }
    }
    rootProject.dependencies.add("testRuntimeOnly", files(macNatives))
}

dependencies {
    implementation(project(":platform"))
    // 영상 보는 모델(Gemini). 연습 코칭·대본 리딩·챌린지가 요청 모양을 직접 만든다.
    api("com.google.genai:google-genai:1.68.0")
    // JWT. Apple 로그인 서명과 계정 모듈의 토큰 처리에 쓴다.
    api("com.nimbusds:nimbus-jose-jwt:10.10")

    // 대본 원본 파일의 글자 뽑기(reading.script). 둘 다 Apache-2.0. commons-logging 은 spring-jcl 이 같은 API 를 준다.
    // api 인 것은 시험(DocumentTextTest)이 PDF·HWP 파일을 직접 만들어서다.
    api("org.apache.pdfbox:pdfbox:3.0.8") {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    api("kr.dogfoot:hwplib:1.1.11")

    // 챌린지 공개 참여작의 얼굴 찾기(challenge.entry 얼굴 모자이크). OpenCV FaceDetectorYN(YuNet) 을 쓴다.
    // OpenCV 는 Apache-2.0, YuNet 모델은 MIT(resources/models/face/LICENSE-yunet.txt).
    opencvBundle("org.openpnp:opencv:4.9.0-0")
    implementation(files(opencvLinuxJar))
}
