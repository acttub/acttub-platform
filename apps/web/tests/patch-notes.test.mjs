import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import "./ts-module-loader.mjs";
import "./dom-setup.mjs";
import "./fixtures/features-next-shims.mjs";

const { cleanup, render, screen, within } = await import("@testing-library/react");
const { RELEASES } = await import("../src/features/patch-notes/releases.ts");
const { PatchNotes } = await import("../src/features/patch-notes/patch-notes.tsx");
const route = await import("../src/app/patch-notes/page.tsx");

afterEach(cleanup);

test("패치노트는 버전과 날짜가 새것부터이고, 버전마다 바뀐 점이 있다", () => {
  const rank = (version) => version.split(".").reduce((sum, part) => sum * 1000 + Number(part), 0);
  RELEASES.forEach((release, index) => {
    assert.match(release.version, /^\d+\.\d+\.\d+$/);
    assert.equal(new Date(release.date).toISOString().slice(0, 10), release.date);
    assert.ok([release.added, release.improved, release.fixed].some((items) => items?.length), release.version);
    const older = RELEASES[index + 1];
    if (!older) return;
    assert.ok(rank(release.version) > rank(older.version), release.version);
    assert.ok(release.date >= older.date, release.version);
  });
});

test("패치노트 화면은 모든 버전을 새것부터 보이고, 바뀐 점이 있는 갈래만 제목을 단다", () => {
  render(PatchNotes());
  const articles = screen.getAllByRole("article");
  assert.deepEqual(articles.map((article) => within(article).getByRole("heading", { level: 2 }).textContent), RELEASES.map(({ title }) => title));

  RELEASES.forEach((release, index) => {
    const article = within(articles[index]);
    const [year, month, day] = release.date.split("-").map(Number);
    article.getByText(`${year}년 ${month}월 ${day}일`);
    assert.equal(article.getByRole("link", { name: release.version }).getAttribute("href"), `#v${release.version}`);
    const groups = [["새 기능", release.added], ["개선", release.improved], ["수정", release.fixed]].filter(([, items]) => items);
    assert.deepEqual(article.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent), groups.map(([label]) => label));
    assert.deepEqual(article.getAllByRole("listitem").map((item) => item.textContent), groups.flatMap(([, items]) => items));
  });
});

test("앱 받기 링크와 「최신」 표시는 가장 새 버전에만 있다", () => {
  render(PatchNotes());
  const [latest, ...older] = screen.getAllByRole("article");
  assert.equal(within(latest).getByRole("link", { name: "최신 버전 받기" }).getAttribute("href"), "/app");
  within(latest).getByText("최신");
  for (const article of older) {
    assert.equal(within(article).queryByRole("link", { name: "최신 버전 받기" }), null);
    assert.equal(within(article).queryByText("최신"), null);
  }
});

test("/patch-notes 는 검색에 쓸 제목·주소와 함께 패치노트를 보인다", () => {
  assert.match(JSON.stringify(route.metadata.title), /패치노트/);
  assert.match(String(route.metadata.alternates.canonical), /\/patch-notes$/);
  render(route.default());
  screen.getByRole("heading", { level: 1, name: "패치노트" });
});
