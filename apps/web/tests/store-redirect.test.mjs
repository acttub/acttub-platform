// /go/<os>/<surface>[/<source>]: 배지 클릭을 Cloudflare 가 센 뒤 스토어로 넘기는 중간 페이지. JS 가 안 돌아도
// 막다른 길이 되지 않게 "바로 이동하기" 링크가 같은 스토어 주소를 갖는다.
import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import "./mount-probe.mjs";
import "./fixtures/features-next-shims.mjs";

const { cleanup, render, screen } = await import("@testing-library/react");
const goPage = await import("../src/app/go/[os]/[surface]/[[...source]]/page.tsx");
const { STORE_LINK_SOURCES, STORE_LINK_SURFACES } = await import("../src/lib/app-download/store-links.ts");

afterEach(() => {
  cleanup();
  window.history.replaceState(null, "", "/");
});

async function renderGo(params, search = "") {
  window.history.replaceState(null, "", `/go/${params.os}/${params.surface}${search}`);
  render(await goPage.default({ params: Promise.resolve(params) }));
  return screen.getByRole("link", { name: "바로 이동하기" });
}

test("아이폰 배지는 App Store 캠페인 링크로, 캠페인 이름에 누른 자리를 싣는다", async () => {
  const link = await renderGo({ os: "ios", surface: "landing_hero" });

  assert.equal(screen.getByText("스토어로 이동 중이에요.").textContent, "스토어로 이동 중이에요.");
  assert.equal(
    link.getAttribute("href"),
    "https://apps.apple.com/app/apple-store/id6793056855?pt=127135371&ct=acttub_web_landing_hero&mt=8",
  );
  // 하이드레이션 전에도 루트 레이아웃의 스크립트가 같은 주소로 보내도록 표식이 있다.
  assert.equal(link.getAttribute("data-app-download"), "landing_hero");
  assert.equal(link.getAttribute("data-app-download-final-store"), "app_store");
});

test("안드로이드 배지는 지금 주소의 UTM 을 Google Play 설치 리퍼러로 넘긴다", async () => {
  const link = await renderGo(
    { os: "android", surface: "app_page", source: ["instagram_ad"] },
    "?utm_source=instagram&utm_medium=paid_social&fbclid=abc",
  );

  assert.equal(
    link.getAttribute("href"),
    "https://play.google.com/store/apps/details?id=com.acttub.app&referrer=utm_source%3Dinstagram%26utm_medium%3Dpaid_social",
  );
});

test("배지가 보내는 주소는 모두 열리고, 목록에 없는 기기·자리·출처는 404 다", async () => {
  const open = (params) => goPage.default({ params: Promise.resolve(params) });

  for (const os of ["ios", "android"]) {
    for (const surface of STORE_LINK_SURFACES) {
      await assert.doesNotReject(open({ os, surface }));
      for (const source of STORE_LINK_SOURCES) {
        await assert.doesNotReject(open({ os, surface, source: [source] }));
      }
    }
  }

  const notFound = { digest: "NEXT_HTTP_ERROR_FALLBACK;404" };
  await assert.rejects(open({ os: "windows", surface: "landing_hero" }), notFound);
  await assert.rejects(open({ os: "ios", surface: "trial_done" }), notFound);
  await assert.rejects(open({ os: "ios", surface: "landing_hero", source: ["unknown"] }), notFound);
  await assert.rejects(open({ os: "ios", surface: "landing_hero", source: ["naver", "naver"] }), notFound);
});
