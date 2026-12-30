// app.audition — 오디션 공고 화면(/auditions)의 D-day 이름표, 수집 시각, 찜·봤음 저장. 화면은 auditions-page.test.mjs 가,
// 날짜·분야·검색·필터 계산은 packages/shared/tests/auditions.test.mjs 가 본다.
import assert from "node:assert/strict";
import { test } from "node:test";

import "./ts-module-loader.mjs";

const { collectedAgo, ddayLabel } = await import("../src/features/auditions/audition-list.ts");
const { readMarks, writeMarks } = await import("../src/features/auditions/marks.ts");

const TODAY = "2026-10-08";

const posting = (overrides = {}) => ({
  id: "otr-1",
  title: "[연극] 낭독극 배우 모집",
  category: "theater",
  source: "otr",
  source_name: "OTR",
  pay_text: null,
  apply_start: null,
  apply_end: "2026-10-10",
  status_text: null,
  posted_on: "2026-10-07",
  source_url: "https://otr.co.kr/audition/?vid=1",
  ...overrides,
});

test("D-day 표시: 오늘은 D-DAY, 3일 안 급함, 7일 안 곧, 날짜 없으면 미표기", () => {
  assert.deepEqual(ddayLabel(posting({ apply_end: TODAY }), TODAY), {
    main: "D-DAY",
    sub: "10/8 마감",
    tone: "urgent",
  });
  assert.equal(ddayLabel(posting({ apply_end: "2026-10-11" }), TODAY).tone, "urgent");
  assert.equal(ddayLabel(posting({ apply_end: "2026-10-15" }), TODAY).tone, "soon");
  assert.deepEqual(ddayLabel(posting({ apply_end: "2026-10-20" }), TODAY), {
    main: "D-12",
    sub: "10/20 마감",
    tone: "calm",
  });
  assert.deepEqual(ddayLabel(posting({ apply_end: null }), TODAY), {
    main: "미표기",
    sub: "원문 확인",
    tone: "none",
  });
});

test("D-day 표시: 화면을 연 채 마감일이 지나면 D-day 대신 마감, 날짜는 월/일로 줄인다", () => {
  assert.deepEqual(ddayLabel(posting({ apply_end: "2026-10-07" }), TODAY), {
    main: "마감",
    sub: "10/7 마감",
    tone: "none",
  });
});

test("수집 시각은 지금으로부터 얼마 전인지로 읽는다", () => {
  const now = Date.parse("2026-10-08T10:00:00Z");
  assert.equal(collectedAgo("2026-10-08T09:59:30Z", now), "방금");
  assert.equal(collectedAgo("2026-10-08T09:20:00Z", now), "40분 전");
  assert.equal(collectedAgo("2026-10-08T01:00:00Z", now), "9시간 전");
  assert.equal(collectedAgo("2026-10-05T10:00:00Z", now), "3일 전");
  assert.equal(collectedAgo(null, now), null);
  assert.equal(collectedAgo("엉망", now), null);
});

test("찜·봤음 저장: 읽기 실패는 빈 집합, 쓰기 실패는 조용히 넘긴다", (t) => {
  const store = new Map();
  const use = (localStorage) => (globalThis.window = { localStorage });
  t.after(() => delete globalThis.window);
  use({
    getItem: (key) => store.get(key) ?? null,
    setItem: (key, value) => store.set(key, value),
  });
  writeMarks("starred", new Set(["a", "b"]));
  assert.deepEqual([...readMarks("starred")], ["a", "b"]);
  assert.deepEqual([...readMarks("seen")], []);

  store.set("acttub.auditions.starred", "{깨짐");
  assert.deepEqual([...readMarks("starred")], []);

  use({
    getItem: () => {
      throw new Error("SecurityError");
    },
    setItem: () => {
      throw new Error("QuotaExceeded");
    },
  });
  assert.deepEqual([...readMarks("starred")], []);
  assert.doesNotThrow(() => writeMarks("seen", new Set(["a"])));
  use(null);
  assert.deepEqual([...readMarks("seen")], []);
});

test("/auditions는 sitemap에 없다", async () => {
  delete process.env.NEXT_PUBLIC_SITE_URL;
  const { default: sitemap } = await import("../src/app/sitemap.ts");
  assert.equal(
    (await sitemap()).some(({ url }) => new URL(url).pathname.startsWith("/auditions")),
    false,
  );
});
