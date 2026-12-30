import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { memoryStorage } from './helpers/stub-modules.mjs';

import {
  HOME_SNAPSHOT_MAX_AGE_MS,
  HOME_SNAPSHOT_PREFIX,
  readHomeBoard,
  readHomeSnapshot,
  usableSnapshot,
  writeHomeBoard,
  writeHomeSnapshot,
} from '../lib/home-snapshot.ts';

// 앱에서 쓰는 저장소 모듈만 바꾼다. 저장 시각과 계정, 지울 키는 실제 함수가 정한다.
let store;
globalThis.require = (name) => {
  assert.equal(name, '@react-native-async-storage/async-storage');
  return { default: store };
};
beforeEach(() => {
  store = memoryStorage();
});

const base = { owner: 'u1', groups: [{ id: 'g' }], scripts: [], counts: [{ day: '2026-11-03', coaching: 1, reading: 0, challenge: 0 }], activityDays: [{ created_at: '2026-11-03T00:00:00Z' }] };

test('남긴 홈은 같은 계정이 7일 안에 열 때만 다시 쓴다', async () => {
  const now = Date.parse('2026-11-03T05:00:00Z');
  await writeHomeSnapshot(base, now);
  assert.deepEqual(JSON.parse(store.values.get('acttub.homeSnapshot.u1')), { ...base, savedAt: now });
  assert.deepEqual((await readHomeSnapshot('u1', now + 1000))?.counts, base.counts);
  // 다른 계정은 남의 홈을 보지 않는다.
  assert.equal(await readHomeSnapshot('u2', now), null);
  assert.equal(store.values.size, 1);
  // 오래된 홈은 버리고 기기에서도 지운다.
  assert.equal(await readHomeSnapshot('u1', now + HOME_SNAPSHOT_MAX_AGE_MS + 1), null);
  assert.equal(store.values.size, 0);
});

test('모양이 깨졌거나 저장소가 없으면 없는 것으로 본다', async () => {
  assert.equal(usableSnapshot({ ...base, savedAt: 1, groups: 'x' }, 'u1', 2), null);
  // 횟수 칸이 생기기 전에 남긴 홈.
  assert.equal(usableSnapshot({ ...base, savedAt: 1, counts: undefined }, 'u1', 2), null);
  assert.equal(usableSnapshot(null, 'u1', 2), null);
  store = null;
  assert.equal(await readHomeSnapshot('u1'), null);
  store = { getItem: async () => '{not json' };
  assert.equal(await readHomeSnapshot('u1'), null);
});

test('홈 게시판 글도 같은 계정이 7일 안에 열 때만 다시 쓰고, 로그아웃 때 함께 지워지는 자리에 남긴다', async () => {
  const now = Date.parse('2026-11-03T05:00:00Z');
  await writeHomeBoard('u1', [{ id: 'p1' }], now);
  assert.deepEqual(JSON.parse(store.values.get('acttub.homeSnapshot.u1.board')), { savedAt: now, posts: [{ id: 'p1' }] });
  assert.deepEqual(await readHomeBoard('u1', now + HOME_SNAPSHOT_MAX_AGE_MS), [{ id: 'p1' }]);
  assert.equal(await readHomeBoard('u1', now + HOME_SNAPSHOT_MAX_AGE_MS + 1), null);
  assert.equal(await readHomeBoard('u2', now), null);
  assert.ok([...store.values.keys()].every((key) => key.startsWith(HOME_SNAPSHOT_PREFIX)));
});

test('홈 게시판 글의 모양이 깨졌거나 저장소가 말을 듣지 않으면 없는 것으로 본다', async () => {
  for (const raw of ['{not json', JSON.stringify({ savedAt: Date.now(), posts: 'x' })]) {
    store = { getItem: async () => raw };
    assert.equal(await readHomeBoard('u1'), null);
  }
  store = null;
  assert.equal(await readHomeBoard('u1'), null);
  store = { setItem: async () => Promise.reject(new Error('full')) };
  await writeHomeBoard('u1', []);
});

test('같은 키에 남의 기록이나 1분보다 먼 미래 기록이 있으면 기록만 지운다', async () => {
  const now = Date.parse('2026-12-01T12:00:00Z');
  const key = HOME_SNAPSHOT_PREFIX + 'u1';
  await writeHomeBoard('u1', [{ id: 'post' }], now);
  await writeHomeSnapshot(base, now + 60_000);
  assert.equal((await readHomeSnapshot('u1', now))?.owner, 'u1');
  for (const bad of [{ ...base, owner: 'u2', savedAt: now }, { ...base, savedAt: now + 60_001 }]) {
    await store.setItem(key, JSON.stringify(bad));
    assert.equal(await readHomeSnapshot('u1', now), null);
    assert.equal(store.values.has(key), false);
    assert.deepEqual(await readHomeBoard('u1', now), [{ id: 'post' }]);
  }
});
