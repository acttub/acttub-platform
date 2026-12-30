import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import "./ts-module-loader.mjs";

const { ACTING_COACHING } = await import(
  "../src/features/keyword-pages/content/acting-coaching.ts"
);
const { AI_ACTING_COACHING } = await import(
  "../src/features/keyword-pages/content/ai-acting-coaching.ts"
);
const { GUIDES, findGuide, guideSlug } = await import(
  "../src/features/keyword-pages/content/guide/index.ts"
);

test("가이드 레지스트리는 여덟 글의 경로와 필수 내용을 보장한다", () => {
  assert.equal(GUIDES.length, 8);

  const slugs = GUIDES.map(guideSlug);
  assert.equal(new Set(slugs).size, GUIDES.length);

  for (const guide of GUIDES) {
    assert.match(guide.path, /^\/blog\//);
    assert.match(guide.updatedAt, /^\d{4}-\d{2}-\d{2}$/);
    assert.notEqual(guide.faq.length, 0);
    assert.equal(findGuide(guideSlug(guide)), guide);
  }

  assert.equal(findGuide("missing-guide"), null);
});

test("필러와 가이드의 관련 링크는 실제 공개 경로만 가리킨다", () => {
  const allowedPaths = new Set([
    "/",
    "/app",
    "/pricing",
    "/terms",
    "/admissions",
    "/ai-acting-coaching",
    "/acting-coaching",
    "/blog",
    ...GUIDES.map((guide) => guide.path),
  ]);

  for (const content of [AI_ACTING_COACHING, ACTING_COACHING, ...GUIDES]) {
    for (const related of content.related) {
      assert.equal(
        allowedPaths.has(related.href),
        true,
        `${content.path}: ${related.href}`,
      );
    }
  }
});

// 웹 연습은 없앴고 무료 횟수에는 한도가 있다. 이런 약속이 글과 검색 자료(FAQ JSON-LD, llms.txt)에 다시 들어오면 막는다.
const STALE_PROMISES = [
  /웹[은에](?:서)? ?(?:로그인 없이|바로)/,
  /로그인 없이/,
  /모두 무료/,
  /(?:Acttub|액터브)[^.]*무료(?:예요|입니다)/,
  /웹에서[^.]*무료로/,
  /횟수 제한 없/,
  /몇 번이든/,
  /웹에서 한 연습/,
];

function strings(value) {
  if (typeof value === "string") return [value];
  if (value && typeof value === "object") return Object.values(value).flatMap(strings);
  return [];
}

const stalePromises = (texts) =>
  texts.flatMap((text) => STALE_PROMISES.filter((rule) => rule.test(text)).map((rule) => `${rule}: ${text}`));

test("검색용 글과 llms.txt는 없앤 웹 연습과 무제한 무료를 약속하지 않는다", () => {
  const llms = readFileSync(new URL("../public/llms.txt", import.meta.url), "utf8").split("\n");

  assert.deepEqual(stalePromises([...strings([AI_ACTING_COACHING, ACTING_COACHING, GUIDES]), ...llms]), []);
});

test("옛 글의 약속을 다시 넣으면 걸린다", () => {
  for (const old of [
    "네. Acttub은 iOS 앱, Android 앱, 웹 모두 무료로 쓸 수 있어요.",
    "웹은 로그인 없이 바로 써 볼 수 있고, 웹에서 한 연습은 코드 하나로 옮겨요.",
    "돈: Acttub은 무료예요.",
    "웹과 앱 모두 무료예요.",
    "횟수 제한 없이 오늘 찍은 테이크에 질문을 받아요.",
    "연습한 그 자리에서, 몇 번이든 쓸 수 있어요.",
    "iOS, Android, 웹에서 무료로 쓸 수 있어요.",
  ]) {
    assert.notDeepEqual(stalePromises([old]), [], old);
  }
});

test("입시요강 상세의 가이드 바로가기는 실제 가이드 글만 가리킨다", async () => {
  const { ADMISSIONS_GUIDE_LINKS } = await import("../src/features/keyword-pages/guide-links.ts");
  const guidePaths = new Set(GUIDES.map((guide) => guide.path));

  assert.notEqual(ADMISSIONS_GUIDE_LINKS.length, 0);
  assert.equal(new Set(ADMISSIONS_GUIDE_LINKS.map((link) => link.href)).size, ADMISSIONS_GUIDE_LINKS.length);
  for (const link of ADMISSIONS_GUIDE_LINKS) {
    assert.equal(guidePaths.has(link.href), true, link.href);
    assert.notEqual(link.label.trim(), "");
  }
});
