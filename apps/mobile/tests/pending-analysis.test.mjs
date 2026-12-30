import assert from 'node:assert/strict';
import test from 'node:test';

import {
  ANALYSIS_SCHEMA_VERSION,
  createPendingAnalysisStore,
} from '../lib/pending-analysis.ts';

function createMemoryStorage() {
  const values = new Map();
  return {
    async getAllKeys() {
      return [...values.keys()];
    },
    async getItem(key) {
      return values.get(key) ?? null;
    },
    async setItem(key, value) {
      values.set(key, value);
    },
    async removeItem(key) {
      values.delete(key);
    },
    values,
  };
}

/** 부를 때마다 1초씩 가는 시계. */
function clock(at = 1_000_000) {
  return () => (at += 1_000);
}

test('E3: 앞 연습의 늦은 지우기가 새 연습의 기록을 지우지 않는다', async () => {
  const storage = createMemoryStorage();
  const store = createPendingAnalysisStore(storage, clock());
  const old = await store.save('user-1', 'practice-old');
  const next = await store.save('user-1', 'practice-new');

  await store.remove(old);

  assert.equal(storage.values.has(old.key), false);
  assert.deepEqual(await store.loadForOwner('user-1'), next);
});

test('Q3: 다른 계정으로 로그인해도 앞 계정의 기록이 남아 다시 로그인하면 돌아온다', async () => {
  const storage = createMemoryStorage();
  const store = createPendingAnalysisStore(storage, clock());
  const ownerA = await store.save('user-a', 'practice-a');
  const ownerB = await store.save('user-b', 'practice-b');
  const invalid = 'acttub.pendingAnalysis:user-b:x:x';
  storage.values.set(invalid, JSON.stringify({ schemaVersion: 999, owner: 'user-b', practice_id: 'x' }));

  assert.deepEqual(await store.loadForOwner('user-b'), ownerB);
  assert.equal(storage.values.has(invalid), false);
  assert.deepEqual(await store.loadForOwner('user-a'), ownerA);
});

test('M5: 여러 개가 남았으면 회차 id 와 상관없이 마지막에 기다린 연습으로 돌아간다', async () => {
  const storage = createMemoryStorage();
  const store = createPendingAnalysisStore(storage, clock());
  const first = await store.save('user-1', 'zzz');
  const second = await store.save('user-1', 'aaa');

  assert.deepEqual(await store.loadForOwner('user-1'), second);
  assert.equal(storage.values.has(first.key), false);

  // 앞 연습을 다시 열어 기다리면 그것이 마지막이다.
  await store.save('user-1', 'bbb');
  const again = await store.save('user-1', 'aaa');
  assert.deepEqual(await store.loadForOwner('user-1'), again);
});

test('시각 없이 저장한 옛 기록은 새 기록에 밀리고, 혼자 남았으면 그것으로 돌아간다', async () => {
  const storage = createMemoryStorage();
  const store = createPendingAnalysisStore(storage, clock());
  const old = { schemaVersion: ANALYSIS_SCHEMA_VERSION, owner: 'user-1', practice_id: 'zzz' };
  storage.values.set('acttub.pendingAnalysis:user-1:zzz:zzz', JSON.stringify(old));
  assert.deepEqual((await store.loadForOwner('user-1')).record, old);

  const next = await store.save('user-1', 'aaa');
  assert.deepEqual(await store.loadForOwner('user-1'), next);
  // 같은 연습을 새로 저장하면 옛 기록을 덮어쓴다.
  assert.equal((await store.save('user-1', 'zzz')).key, 'acttub.pendingAnalysis:user-1:zzz:zzz');
});
