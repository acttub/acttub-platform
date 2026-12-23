// 운영 콘텐츠. 쓰는 모듈은 settings.gradle.kts 에서 이 모듈보다 앞에 있어야 한다(ADR-042).
dependencies {
    implementation(project(":platform"))
    implementation(project(":integration"))
    implementation(project(":account"))
    implementation(project(":entitlement"))
    implementation(project(":community"))
    // 오디션 공고 목록 페이지의 표 읽기(audition). MIT.
    implementation("org.jsoup:jsoup:1.23.2")
}
