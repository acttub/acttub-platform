import { AuthFlow } from "@/features/auth/auth-flow";
import { AuthShell } from "@/features/auth/auth-shell";
import { buildNoindexMetadata } from "@/lib/seo/site-metadata";

// 웹 카카오 로그인이 돌아오는 자리(SOMA-1448). 카카오 앱 로그인은 SDK 라 이 주소를 쓰지 않는다.
export const metadata = buildNoindexMetadata("카카오 로그인");

export default function KakaoWebCallbackPage() {
  return (
    <AuthShell>
      <AuthFlow mode="login" callback="kakao" />
    </AuthShell>
  );
}
