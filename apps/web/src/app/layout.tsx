import type { Metadata } from "next";
import { Analytics } from "@/features/analytics/analytics";
import { ConsentSheetHost } from "@/features/consent/consent-sheet";
import { LoginExpiredNoticeHost } from "@/features/auth/login-expired";
import { APP_DOWNLOAD_BOOTSTRAP } from "@/lib/app-download/bootstrap.generated";
import { buildTeamBeaconGuardScript } from "@/lib/analytics/team-beacon-guard";
import { buildRootMetadata } from "@/lib/seo/site-metadata";
import { PretendardStylesheet } from "./pretendard-stylesheet";
import "./globals.css";

export const metadata: Metadata = buildRootMetadata();

// 인스타 인앱 웹뷰(안드로이드)를 기본 브라우저로 내보낸다.
// iOS는 WKWebView가 커스텀 스킴을 막아 해당 없음.
const INAPP_ESCAPE = `
(function () {
  var ua = navigator.userAgent || "";
  if (!/Instagram|FBAN|FBAV|FB_IAB|Threads/i.test(ua)) return;
  if (!/Android/i.test(ua)) return;
  try {
    if (new URLSearchParams(location.search).get("ib") === "1") return;
  } catch (e) {
    if (/[?&]ib=1(&|$)/.test(location.search)) return;
  }
  if (navigator.webdriver) return;
  location.replace(
    "intent://" + location.href.split("#")[0].replace(/^https?:\\/\\//, "") +
    "#Intent;scheme=https;end"
  );
})();
`;

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="ko" className="h-full antialiased">
      <head>
        <script dangerouslySetInnerHTML={{ __html: INAPP_ESCAPE }} />
        {/* 팀 브라우저(?acttub_team=1)의 Cloudflare 비컨만 막는다 — lib/analytics/team-beacon-guard.ts */}
        <script dangerouslySetInnerHTML={{ __html: buildTeamBeaconGuardScript() }} />
        {/* 링크보다 앞에 둔다 — 누르는 순간 이미 걸려 있어야 스토어로 간다(lib/app-download/bootstrap.ts) */}
        <script dangerouslySetInnerHTML={{ __html: APP_DOWNLOAD_BOOTSTRAP }} />
        <PretendardStylesheet />
      </head>
      <body className="min-h-full flex flex-col">
        {/* 계측이 지켜야 하는 조건(동의 전 쿠키 금지·주소에서 식별자 제거·실서비스 호스트
            한정)은 전부 lib/analytics/ga.ts 주석에 있다. 여기서는 자리만 잡는다. */}
        <Analytics />
        {/* 게스트의 기능별 동의 시트이자 회원의 재동의 시트. 평소에는 아무것도 그리지 않는다(consent-sheet.tsx). */}
        <ConsentSheetHost />
        {/* 웹 회원 로그인이 풀렸을 때만 위에 한 줄 안내를 띄운다(SOMA-834). */}
        <LoginExpiredNoticeHost />
        {children}
      </body>
    </html>
  );
}
