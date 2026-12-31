import assert from "node:assert/strict";
import { test } from "node:test";

import {
  EMPTY_AUDITION_FILTERS,
  auditionSections,
  daysUntil,
  deadlineBucket,
  filterAuditions,
  groupCounts,
  groupOf,
  hasPay,
  isNewPosting,
  matchesAuditionQuery,
  normalizeAuditions,
  payText,
  shortDate,
} from "../src/auditions.ts";

const TODAY = "2026-10-08";

const posting = (overrides = {}) => ({
  id: "otr-1",
  title: "[연극] 낭독극 배우 모집",
  category: "theater",
  source_name: "OTR",
  pay_text: null,
  apply_end: "2026-10-10",
  posted_on: "2026-10-07",
  ...overrides,
});

test("daysUntil은 오늘 0, 지난 날 음수, 없거나 못 읽으면 null", () => {
  assert.equal(daysUntil("2026-10-08", TODAY), 0);
  assert.equal(daysUntil("2026-10-15", TODAY), 7);
  assert.equal(daysUntil("2026-10-07", TODAY), -1);
  assert.equal(daysUntil(null, TODAY), null);
  assert.equal(daysUntil("모름", TODAY), null);
});

test("분야 칩: 화면·광고 묶음, 모르는 분야는 기타, 0건 칩은 빼되 전체는 남긴다", () => {
  assert.equal(groupOf("web_drama"), "screen");
  assert.equal(groupOf("music_video"), "ad");
  assert.equal(groupOf("short_form"), "shortForm");
  assert.equal(groupOf("agency_open"), "agency");
  assert.equal(groupOf("hologram"), "other");
  assert.deepEqual(
    groupCounts([
      posting({ category: "film" }),
      posting({ category: "drama" }),
      posting({ category: "musical" }),
    ]),
    [
      { key: "all", count: 3 },
      { key: "screen", count: 2 },
      { key: "musical", count: 1 },
    ],
  );
  assert.deepEqual(groupCounts([]), [{ key: "all", count: 0 }]);
});

test("마감 구간: 7일 이하 이번 주, 14일 이하 2주 안, 그 뒤 여유, 날짜 없으면 원문 확인", () => {
  assert.equal(deadlineBucket(posting({ apply_end: "2026-10-15" }), TODAY), "week");
  assert.equal(deadlineBucket(posting({ apply_end: "2026-10-22" }), TODAY), "twoWeeks");
  assert.equal(deadlineBucket(posting({ apply_end: "2026-10-23" }), TODAY), "later");
  assert.equal(deadlineBucket(posting({ apply_end: null }), TODAY), "unknown");
});

test("출연료 명시는 문구가 있고 「협의」로 시작하지 않을 때만", () => {
  assert.equal(hasPay(posting({ pay_text: "회당 30만원" })), true);
  assert.equal(hasPay(posting({ pay_text: "협의 후 결정" })), false);
  assert.equal(hasPay(posting({ pay_text: "  " })), false);
  assert.equal(hasPay(posting({ pay_text: null })), false);
});

test("NEW는 오늘·어제 게시(모바일과 같은 「1일 이내」)", () => {
  assert.equal(isNewPosting(posting({ posted_on: "2026-10-08" }), TODAY), true);
  assert.equal(isNewPosting(posting({ posted_on: "2026-10-07" }), TODAY), true);
  assert.equal(isNewPosting(posting({ posted_on: "2026-10-06" }), TODAY), false);
  assert.equal(isNewPosting(posting({ posted_on: null }), TODAY), false);
});

test("검색은 제목·출연료·출처에서 공백으로 나눈 말이 모두 있어야 남긴다", () => {
  const item = posting({ pay_text: "회당 30만원", source_name: "세종문화회관" });
  assert.equal(matchesAuditionQuery(item, "낭독극 세종"), true);
  assert.equal(matchesAuditionQuery(item, "낭독극 뮤지컬"), false);
  assert.equal(matchesAuditionQuery(item, "  "), true);
  assert.equal(matchesAuditionQuery(posting({ title: "MV Cast" }), "mv"), true);
});

test("필터: 지난 마감은 늘 빼고, 7일·출연료·찜·분야를 함께 건다", () => {
  const items = [
    posting({ id: "a", apply_end: "2026-10-07" }),
    posting({ id: "b", apply_end: "2026-10-12", pay_text: "50만원" }),
    posting({ id: "c", apply_end: "2026-11-30", category: "film" }),
    posting({ id: "d", apply_end: null }),
  ];
  const ids = (filters, starred = new Set()) =>
    filterAuditions(items, { ...EMPTY_AUDITION_FILTERS, ...filters }, TODAY, starred).map(
      ({ id }) => id,
    );
  assert.deepEqual(ids({}), ["b", "c", "d"]);
  assert.deepEqual(ids({ week: true }), ["b"]);
  assert.deepEqual(ids({ paid: true }), ["b"]);
  assert.deepEqual(ids({ group: "screen" }), ["c"]);
  assert.deepEqual(ids({ starred: true }, new Set(["d"])), ["d"]);
});

test("구간은 화면 순서대로, 빈 구간 없이, 안에서는 마감 빠른 순·같으면 최근 게시 순", () => {
  const sections = auditionSections(
    [
      posting({ id: "late", apply_end: "2026-12-01" }),
      posting({ id: "x", apply_end: "2026-10-10", posted_on: "2026-10-01" }),
      posting({ id: "y", apply_end: "2026-10-10", posted_on: "2026-10-05" }),
      posting({ id: "w", apply_end: "2026-10-09" }),
      posting({ id: "none", apply_end: null }),
    ],
    TODAY,
  );
  assert.deepEqual(
    sections.map(({ bucket, data }) => [bucket, data.map(({ id }) => id)]),
    [
      ["week", ["w", "y", "x"]],
      ["later", ["late"]],
      ["unknown", ["none"]],
    ],
  );
});

test("구간 안은 마감 빠른 순이고, 마감일 원문 확인 구간은 최근 게시 순·게시일 없는 공고는 맨 뒤다", () => {
  const sections = auditionSections(
    [
      posting({ id: "d09", apply_end: "2026-10-09" }),
      posting({ id: "d12", apply_end: "2026-10-12" }),
      posting({ id: "old", apply_end: null, posted_on: "2026-10-01" }),
      posting({ id: "undated", apply_end: null, posted_on: null }),
      posting({ id: "new", apply_end: null, posted_on: "2026-10-07" }),
    ],
    TODAY,
  );
  assert.deepEqual(
    sections.map(({ bucket, data }) => [bucket, data.map(({ id }) => id)]),
    [
      ["week", ["d09", "d12"]],
      ["unknown", ["new", "old", "undated"]],
    ],
  );
});

test("기능이 꺼진 서버·빠진 키도 빈 목록으로 받는다", () => {
  assert.deepEqual(normalizeAuditions({}), { items: [], collected_at: null });
  assert.deepEqual(normalizeAuditions(null), { items: [], collected_at: null });
  assert.deepEqual(normalizeAuditions({ items: null, collected_at: "2026-10-08T07:00:00+09:00" }), {
    items: [],
    collected_at: "2026-10-08T07:00:00+09:00",
  });
});

test("출연료 글에 글자·숫자가 없으면(수집 때 남은 부호) 보이지 않고 「출연료 명시」로도 세지 않는다", () => {
  assert.equal(payText({ pay_text: "." }), null);
  assert.equal(payText({ pay_text: " - " }), null);
  assert.equal(payText({ pay_text: " 회당 30만원 " }), "회당 30만원");
  assert.equal(hasPay(posting({ pay_text: "." })), false);
});

test("날짜는 월/일로 줄이고 못 읽으면 비운다", () => {
  assert.equal(shortDate("2026-01-05"), "1/5");
  assert.equal(shortDate(null), "");
  assert.equal(shortDate("10월 5일"), "");
});
