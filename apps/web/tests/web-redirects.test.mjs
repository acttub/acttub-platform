// 웹의 코칭·리딩·연습 기능은 없앴다(SOMA-1087 뒤 코드까지 삭제). 옛 연습 주소는 /app 으로 영구 이동하고,
// /guide 는 블로그로 옮긴다. 리딩 전용이던 교차 출처 격리 헤더도 함께 없앴다.
import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { test } from "node:test";

import "./ts-module-loader.mjs";

const { default: config } = await import("../next.config.ts");
const redirects = await config.redirects();

test("연습·리딩·보관함과 없앤 웹 체험의 설치 주소는 /app 으로 영구 이동하고, 가이드는 블로그로 옮긴다", () => {
  const toApp = redirects.filter((redirect) => redirect.destination === "/app");
  assert.deepEqual(
    toApp.map((redirect) => redirect.source).sort(),
    ["/go/:os/:surface(trial_bar|trial_done)/:source*", "/home", "/library", "/library/:path*", "/memory", "/practice", "/practice/:path*", "/reading", "/reading/:path*"],
  );
  assert.ok(toApp.every((redirect) => redirect.permanent === true));
  assert.deepEqual(
    redirects.filter((redirect) => redirect.source.startsWith("/guide")),
    [
      { source: "/guide", destination: "/blog", permanent: true },
      { source: "/guide/:slug", destination: "/blog/:slug", permanent: true },
    ],
  );
});

test("옛 연습 주소의 화면 파일과 리딩 전용 헤더·rewrite 는 남아 있지 않다", async () => {
  for (const route of ["home", "library", "memory", "practice", "reading"]) {
    assert.equal(existsSync(new URL(`../src/app/${route}`, import.meta.url)), false, route);
  }
  const headerKeys = (await config.headers()).flatMap((rule) => rule.headers.map((header) => header.key));
  assert.ok(!headerKeys.some((key) => /^Cross-Origin-(Opener|Embedder)-Policy$/.test(key)), headerKeys.join(", "));
  const rewrites = await config.rewrites();
  const rules = Array.isArray(rewrites) ? rewrites : Object.values(rewrites).flat();
  assert.ok(!rules.some((rule) => /^\/(reading\/scripts|library)/.test(rule.destination)));
});

test("모든 경로가 다른 사이트의 화면 속에 들어가지 않고, 적힌 종류로만 읽힌다", async () => {
  const everywhere = (await config.headers()).find((rule) => rule.source === "/:path*");
  assert.deepEqual(everywhere?.headers, [
    { key: "Content-Security-Policy", value: "frame-ancestors 'none'" },
    { key: "X-Content-Type-Options", value: "nosniff" },
  ]);
});
