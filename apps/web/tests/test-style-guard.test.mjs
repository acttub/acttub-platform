import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

// 테스트는 소스를 글자로 읽어 정규식으로 맞추지 않고, 모듈을 불러 실행한 결과를 단언한다. 글자를 맞춘 테스트는 멀리
// 떨어진 심볼을 우연히 이어 붙이고, 동작이 그대로인 리팩터링에 깨진다. 이 규칙(09-01)이 생긴 뒤에도 그런
// 테스트를 더한 커밋이 일곱 번 있었다. TS 모듈은 ts-module-loader.mjs 를 등록하고 import 한다(TESTING.md 「기본 경계」).
const testsRoot = import.meta.dirname;

const READS_FILE = /\breadFile(?:Sync)?\s*\(/;
// 앱 소스를 가리키는 글자: "src", "src/…", "…/src/…", "….ts", "….tsx", next.config. import 하는 경로와
// 서버 폴더(src/main)는 세지 않는다. 서버 자료와 자바 상수는 웹에서 import 할 수 없다.
const SOURCE_PATH = /["'`](?:src|src\/[^"'`\n]*|[^"'`\n]*\/src(?!\/main\/)(?:\/[^"'`\n]*)?|[^"'`\n]*\.tsx?|[^"'`\n]*next\.config[^"'`\n]*)["'`]/;
const IMPORTS = [/^\s*import\s[^;]*?from\s*["'`][^"'`]+["'`];?/gms, /^\s*import\s*["'`][^"'`]+["'`];?/gm, /\bimport\s*\(\s*["'`][^"'`]+["'`]\s*\)/g];

// 소스 글을 읽는 것이 목적인 테스트. 줄 모양은 [파일, 만료일, 까닭]이다.
const ALLOWED = [
  ["product-language-guard.test.mjs", "2027-06-30", "금지어가 src 전체(주석·변수 이름 포함)에 없는지 훑는다. 동작이 아니라 글자 규칙이다."],
  ["seo-noindex-guard.test.mjs", "2027-06-30", "모든 page.tsx 가 noindex 메타데이터를 내보내는지 본다. 페이지를 하나씩 렌더하지 않고 파일 목록으로 본다."],
  ["v2-module-surface.test.mjs", "2027-06-30", "모듈이 내보내지 않는 내부 심볼이 소스에 있는지 본다. 내보내지 않은 것은 import 로 볼 수 없다."],
];

export function readsSourceText(text) {
  return READS_FILE.test(text) && SOURCE_PATH.test(IMPORTS.reduce((rest, pattern) => rest.replace(pattern, ""), text));
}

test("테스트는 앱 소스를 글자로 읽어 맞추지 않는다", () => {
  const allowed = new Set(ALLOWED.map(([file]) => file));
  const offenders = readdirSync(testsRoot)
    .filter((file) => file.endsWith(".test.mjs") && file !== path.basename(import.meta.filename) && !allowed.has(file))
    .filter((file) => readsSourceText(readFileSync(path.join(testsRoot, file), "utf8")));
  assert.deepEqual(
    offenders,
    [],
    "앱 소스(src·.ts·next.config)를 readFileSync 로 읽는 테스트다. ts-module-loader.mjs 를 등록하고 모듈을 import 해 "
      + "실행 결과를 단언한다(예: tests/web-redirects.test.mjs 는 next.config.ts 의 redirects() 를 부른다).",
  );
});

test("글자를 읽는 예외는 아직 필요하고 만료되지 않았다", () => {
  const today = new Date().toISOString().slice(0, 10);
  for (const [file, expires, reason] of ALLOWED) {
    assert.ok(reason, `${file} 의 까닭이 없다`);
    assert.ok(expires >= today, `${file} 의 예외가 ${expires} 에 만료됐다 — 실행하는 테스트로 바꾸거나 날짜를 미룬다`);
    assert.ok(
      readsSourceText(readFileSync(path.join(testsRoot, file), "utf8")),
      `${file} 은 이제 소스 글을 읽지 않는다 — ALLOWED 에서 지운다`,
    );
  }
});

test("소스 글 읽기를 알아본다", () => {
  assert.ok(readsSourceText('const s = readFileSync(new URL("../next.config.ts", import.meta.url), "utf8");'));
  assert.ok(readsSourceText('readFileSync(path.join(appRoot, "src", "app", "page.tsx"), "utf8")'));
  assert.ok(readsSourceText('const s = readFileSync(join(root, "src/features/x.ts"), "utf8");'));
  assert.ok(!readsSourceText('readFileSync(new URL("../../api/src/main/resources/a.md", import.meta.url), "utf8")'));
  assert.ok(!readsSourceText('readFileSync(new URL("../../api/modules/billing/src/main/java/A.java", import.meta.url), "utf8")'));
  assert.ok(!readsSourceText('readFileSync(new URL("../ANALYTICS.md", import.meta.url), "utf8")'));
  assert.ok(!readsSourceText('readFileSync(path.join(repoRoot, "apps", "mobile", "app.json"), "utf8")'));
  assert.ok(!readsSourceText('await import("../src/lib/x.ts"); readFileSync(new URL("../ANALYTICS.md", import.meta.url));'));
  assert.ok(!readsSourceText('import { x } from "../src/lib/x.ts";\nreadFileSync(new URL("./fixtures/a.json", import.meta.url));'));
});
