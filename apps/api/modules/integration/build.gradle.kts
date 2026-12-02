// 외부 연동. 배관만 쓴다.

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
    implementation(project(":platform"))
    // 영상 보는 모델(Gemini). 연습 코칭·대본 리딩·챌린지가 요청 모양을 직접 만든다.
    api("com.google.genai:google-genai:1.68.0")
    // JWT. 계정·운영 콘텐츠도 직접 서명·검증한다.
    api("com.nimbusds:nimbus-jose-jwt:10.10")
    implementation("com.networknt:json-schema-validator:3.0.9")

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
