import assert from 'node:assert/strict';
import { after, beforeEach, mock, test } from 'node:test';

import { ANALYSIS_SCHEMA_VERSION } from '../lib/pending-analysis.ts';
import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const storage = memoryStorage();
globalThis.__pendingStorage = storage;
stubModules({ '@react-native-async-storage/async-storage': 'export default globalThis.__pendingStorage;' });

// 부를 때마다 1초씩 가는 시계로 어느 대기가 더 최근인지 고정한다.
let at = 1_000_000;
const clock = mock.method(Date, 'now', () => (at += 1_000));
after(() => clock.mock.restore());
const { pendingAnalysisStore: store } = await import('../lib/analysis-storage.ts');
beforeEach(() => storage.clear());

test('E3: 앞 연습의 늦은 지우기가 새 연습의 기록을 지우지 않는다', async () => {
  const old = await store.save('user-1', 'practice-old');
  const next = await store.save('user-1', 'practice-new');

  await store.remove(old);

  assert.equal(storage.values.has(old.key), false);
  assert.deepEqual(await store.loadForOwner('user-1'), next);
});

test('Q3: 다른 계정으로 로그인해도 앞 계정의 기록이 남아 다시 로그인하면 돌아온다', async () => {
  const ownerA = await store.save('user-a', 'practice-a');
  const ownerB = await store.save('user-b', 'practice-b');
  const invalid = 'acttub.pendingAnalysis:user-b:x:x';
  storage.values.set(invalid, JSON.stringify({ schemaVersion: 999, owner: 'user-b', practice_id: 'x' }));

  assert.deepEqual(await store.loadForOwner('user-b'), ownerB);
  assert.equal(storage.values.has(invalid), false);
  assert.deepEqual(await store.loadForOwner('user-a'), ownerA);
});

test('M5: 여러 개가 남았으면 회차 id 와 상관없이 마지막에 기다린 연습으로 돌아간다', async () => {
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
  const old = { schemaVersion: ANALYSIS_SCHEMA_VERSION, owner: 'user-1', practice_id: 'zzz' };
  storage.values.set('acttub.pendingAnalysis:user-1:zzz:zzz', JSON.stringify(old));
  assert.deepEqual((await store.loadForOwner('user-1')).record, old);

  const next = await store.save('user-1', 'aaa');
  assert.deepEqual(await store.loadForOwner('user-1'), next);
  // 같은 연습을 새로 저장하면 옛 기록을 덮어쓴다.
  assert.equal((await store.save('user-1', 'zzz')).key, 'acttub.pendingAnalysis:user-1:zzz:zzz');
});

test('깨진 대기는 걷고, 읽다가 실패하면 지우기 전에 멈춘다', async () => {
  const dirty = ['{', 'null', '[]', '"문자"', '{"schemaVersion":2,"owner":"me"}'];
  dirty.forEach((raw, index) => storage.values.set('acttub.pendingAnalysis:bad-' + index, raw));
  const current = await store.save('me', 'p/1');
  const other = await store.save('you', 'p/2');
  const getItem = storage.getItem;
  const failure = new Error('읽지 못함');
  storage.getItem = (key) => key === current.key ? Promise.reject(failure) : getItem(key);
  await assert.rejects(store.loadForOwner('me'), (error) => error === failure);
  assert.equal(storage.values.size, dirty.length + 2);

  storage.getItem = getItem;
  assert.deepEqual(await store.loadForOwner('me'), current);
  assert.deepEqual([...storage.values.keys()], [current.key, other.key]);
  assert.deepEqual(await store.loadForOwner('you'), other);
});
