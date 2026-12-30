import assert from 'node:assert/strict';
import test from 'node:test';

import { createRecordingQueue, RECORDING_QUEUE_TTL_MS } from '../lib/reading/recording-queue.ts';
import { dropStale, storedList } from '../lib/stored-queue.ts';

const NOW = 10_000_000_000;

function memory() {
  const items = new Map();
  return {
    items,
    getItem: async (k) => items.get(k) ?? null,
    setItem: async (k, v) => void items.set(k, v),
    removeItem: async (k) => void items.delete(k),
  };
}

test('dropStale: 경계 시각보다 먼저 들어온 것만, 고른 것만 파일을 지우고 뺀다 — 파일 지우기가 실패해도 뺀다', async () => {
  const deleted = [];
  const list = [
    { uri: 'old', createdAt: 99 },
    { uri: 'edge', createdAt: 100 },
    { uri: 'other', createdAt: 1, skip: true },
    { uri: 'broken', createdAt: 5 },
  ];
  const { stale, fresh } = await dropStale(list, 100, async (uri) => {
    deleted.push(uri);
    if (uri === 'broken') throw new Error('io');
  }, (e) => !e.skip);
  assert.deepEqual(stale.map((e) => e.uri), ['old', 'broken']);
  assert.deepEqual(fresh.map((e) => e.uri), ['edge', 'other']);
  assert.deepEqual(deleted, ['old', 'broken']);
});

test('storedList: 깨진 값은 빈 목록이고, 비면 칸을 지운다', async () => {
  const storage = memory();
  let changes = 0;
  const q = storedList(storage, 'k', () => (changes += 1));
  storage.items.set('k', '{not json');
  assert.deepEqual(await q.read(), []);
  await q.change(() => [{ a: 1 }]);
  assert.equal(storage.items.get('k'), '[{"a":1}]');
  await q.change(() => []);
  assert.equal(storage.items.has('k'), false);
  assert.equal(changes, 2);
});

test('storedList: 겹쳐 부른 바꾸기 50개가 하나도 사라지지 않는다', async () => {
  const items = new Map();
  const later = () => new Promise((resolve) => setTimeout(resolve, 1));
  const storage = {
    getItem: async (k) => (await later(), items.get(k) ?? null),
    setItem: async (k, v) => (await later(), void items.set(k, v)),
    removeItem: async (k) => (await later(), void items.delete(k)),
  };
  const q = storedList(storage, 'k');
  await Promise.all(Array.from({ length: 50 }, (_, n) => q.change((list) => [...list, n])));
  assert.deepEqual(await q.read(), Array.from({ length: 50 }, (_, n) => n));
  // 넣기와 빼기가 겹쳐도 각자 고른 것만 바뀐다.
  await Promise.all([q.change((list) => list.filter((n) => n > 0)), q.change((list) => [...list, 50])]);
  assert.deepEqual(await q.read(), Array.from({ length: 50 }, (_, n) => n + 1));
});

test('storedList: 그대로 돌려주면 쓰지 않고, 저장소가 실패하면 목록을 덮지 않고 던지며 다음 바꾸기는 이어진다', async () => {
  const storage = memory();
  let changes = 0;
  const q = storedList(storage, 'k', () => (changes += 1));
  await q.change((list) => [...list, 'a']);
  assert.deepEqual(await q.change((list) => list), ['a']);
  assert.equal(changes, 1);

  const getItem = storage.getItem;
  storage.getItem = async () => { throw new Error('io'); };
  await assert.rejects(q.change((list) => [...list, 'b']), /io/);
  assert.deepEqual(await q.read(), []);
  storage.getItem = getItem;
  assert.deepEqual(await q.change((list) => [...list, 'c']), ['a', 'c']);
});

test('녹음 큐: 7일이 막 지난 녹음만 지우고, 딱 7일 된 것은 올린다', async () => {
  const storage = memory();
  const deleted = [];
  const sent = [];
  const queue = createRecordingQueue({
    storage,
    now: () => NOW,
    upload: async (e) => void sent.push(e.uri),
    deleteFile: async (uri) => void deleted.push(uri),
  });
  const entry = (uri, createdAt) => ({ requestId: uri, sessionId: 's', lineId: uri, attemptNo: 1, uri, contentType: 'audio/m4a', durationMs: 1, transcript: null, transcriptSource: 'none', createdAt });
  await queue.enqueue(entry('stale', NOW - RECORDING_QUEUE_TTL_MS - 1));
  await queue.enqueue(entry('edge', NOW - RECORDING_QUEUE_TTL_MS));
  assert.deepEqual(await queue.flush(), { sent: 1, dropped: 1, failed: 0 });
  assert.deepEqual(sent, ['edge']);
  // 버린 녹음과 올린 녹음의 기기 파일이 지워진다.
  assert.deepEqual(deleted, ['stale', 'edge']);
});
