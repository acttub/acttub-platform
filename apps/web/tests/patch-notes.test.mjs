import assert from "node:assert/strict";
import { test } from "node:test";

import "./ts-module-loader.mjs";

const { RELEASES } = await import("../src/features/patch-notes/releases.ts");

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
