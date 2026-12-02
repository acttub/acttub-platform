// 챌린지·커뮤니티. 쓰는 모듈은 settings.gradle.kts 에서 이 모듈보다 앞에 있어야 한다(ADR-042).
dependencies {
    implementation(project(":platform"))
    implementation(project(":integration"))
    implementation(project(":account"))
    implementation(project(":library"))
    implementation(project(":notification"))
}
