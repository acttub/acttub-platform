rootProject.name = "acting-api"

// 모듈(ADR-042). 앞에 있을수록 아래이고, 모듈은 앞의 모듈만 쓴다. 모듈이 쓰는 모듈은 각 모듈의 build.gradle.kts 에 있다.
// 이 프로젝트(apps/api)가 실행 모듈이다. 모듈을 모두 쓰고 jar 하나를 만든다.
val modules = listOf(
    "platform", // 배관
    "integration", // 외부 연동
    "account", // 계정
    "entitlement", // 권한
    "library", // 영상 보관함
    "coaching", // 연습 코칭
    "reading", // 대본 리딩
    "notification", // 알림
    "community", // 챌린지·커뮤니티
    "content", // 운영 콘텐츠
    "billing", // 결제·권한
)
for (module in modules) {
    include(module)
    project(":$module").projectDir = file("modules/$module")
}
