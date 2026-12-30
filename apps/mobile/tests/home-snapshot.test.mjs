import assert from 'node:assert/strict';
import test from 'node:test';

import {
  HOME_SNAPSHOT_MAX_AGE_MS,
  HOME_SNAPSHOT_PREFIX,
  readHomeBoard,
  readHomeSnapshot,
  usableSnapshot,
  writeHomeBoard,
  writeHomeSnapshot,
} from '../lib/home-snapshot.ts';

const memory = () => {
  const m = new Map();
  return { items: m, getItem: async (k) => m.get(k) ?? null, setItem: async (k, v) => void m.set(k, v), removeItem: async (k) => void m.delete(k) };
};
const base = { owner: 'u1', groups: [{ id: 'g' }], scripts: [], counts: [{ day: '2026-11-03', coaching: 1, reading: 0, challenge: 0 }], activityDays: [{ created_at: '2026-11-03T00:00:00Z' }] };

test('남긴 홈은 같은 계정이 7일 안에 열 때만 다시 쓴다', async () => {
  const store = memory();
  const now = Date.parse('2026-11-03T05:00:00Z');
  await writeHomeSnapshot(base, store, now);
  assert.deepEqual((await readHomeSnapshot('u1', store, now + 1000))?.counts, base.counts);
  // 다른 계정은 남의 홈을 보지 않는다.
  assert.equal(await readHomeSnapshot('u2', store, now), null);
  assert.equal(store.items.size, 1);
  // 오래된 홈은 버리고 기기에서도 지운다.
  assert.equal(await readHomeSnapshot('u1', store, now + HOME_SNAPSHOT_MAX_AGE_MS + 1), null);
  assert.equal(store.items.size, 0);
});

test('모양이 깨졌거나 저장소가 없으면 없는 것으로 본다', async () => {
  assert.equal(usableSnapshot({ ...base, savedAt: 1, groups: 'x' }, 'u1', 2), null);
  // 횟수 칸이 생기기 전에 남긴 홈.
  assert.equal(usableSnapshot({ ...base, savedAt: 1, counts: undefined }, 'u1', 2), null);
  assert.equal(usableSnapshot(null, 'u1', 2), null);
  assert.equal(await readHomeSnapshot('u1', null), null);
  const broken = { getItem: async () => '{not json', setItem: async () => undefined };
  assert.equal(await readHomeSnapshot('u1', broken), null);
});

test('홈 게시판 글도 같은 계정이 7일 안에 열 때만 다시 쓰고, 로그아웃 때 함께 지워지는 자리에 남긴다', async () => {
  const store = memory();
  const now = Date.parse('2026-11-03T05:00:00Z');
  await writeHomeBoard('u1', [{ id: 'p1' }], store, now);
  assert.deepEqual(await readHomeBoard('u1', store, now + HOME_SNAPSHOT_MAX_AGE_MS), [{ id: 'p1' }]);
  assert.equal(await readHomeBoard('u1', store, now + HOME_SNAPSHOT_MAX_AGE_MS + 1), null);
  assert.equal(await readHomeBoard('u2', store, now), null);
  assert.ok([...store.items.keys()].every((key) => key.startsWith(HOME_SNAPSHOT_PREFIX)));
});

test('홈 게시판 글의 모양이 깨졌거나 저장소가 말을 듣지 않으면 없는 것으로 본다', async () => {
  const holding = (text) => ({ getItem: async () => text, setItem: async () => undefined });
  assert.equal(await readHomeBoard('u1', holding('{not json')), null);
  assert.equal(await readHomeBoard('u1', holding(JSON.stringify({ savedAt: Date.now(), posts: 'x' }))), null);
  assert.equal(await readHomeBoard('u1', null), null);
  await writeHomeBoard('u1', [], { getItem: async () => null, setItem: async () => Promise.reject(new Error('full')) });
});
