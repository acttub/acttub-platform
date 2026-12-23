import assert from "node:assert/strict";
import { readdirSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

// 웹은 화면과 /v2/*·/health 프록시만 맡고 API 는 apps/api 가 맡는다. Route Handler 로 API 를 만들면
// 인증·권한·계약 검증이 Next 와 Spring Boot 두 벌로 갈린다(apps/web/CLAUDE.md 「서버 경계」).
const appDir = path.resolve(import.meta.dirname, "..", "src", "app");

function routeHandlers(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const absolutePath = path.join(directory, entry.name);
    if (entry.isDirectory()) return routeHandlers(absolutePath);
    return /^route\.[cm]?[jt]sx?$/.test(entry.name) ? [path.relative(appDir, absolutePath)] : [];
  });
}

test("src/app 에 Route Handler(route.ts)가 없다", () => {
  assert.deepEqual(
    routeHandlers(appDir),
    [],
    "웹에 API 를 만들지 않는다. apps/api 에 엔드포인트를 더하고 화면은 src/lib/api/v2 로 부른다.",
  );
});
