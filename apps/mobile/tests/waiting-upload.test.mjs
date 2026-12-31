import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const storage = memoryStorage();
globalThis.__waitingStorage = storage;
stubModules({ '@react-native-async-storage/async-storage': 'export default globalThis.__waitingStorage;' });
const { waitingUploadStore: store } = await import('../lib/practice/waiting-upload.ts');
beforeEach(() => storage.clear());

const base = {
  owner: 'u1',
  pendingId: 'lib-1',
  requestId: 'r1',
  continueFrom: null,
  scene: { situation: '', character: '', goal: '' },
  blockage: { category: null, detail: null, note: '' },
  savedAt: 1,
};

test('store: 저장·불러오기·지우기, 깨진 기록은 버린다', async () => {
  assert.equal(await store.load('u1'), null);
  await store.save(base);
  assert.deepEqual(await store.load('u1'), base);
  assert.equal(await store.load('u2'), null);
  await store.clear('u1');
  assert.equal(await store.load('u1'), null);
  storage.values.set('acttub.waitingUpload:u1', '{bad');
  assert.equal(await store.load('u1'), null);
  assert.equal(storage.values.size, 0);
  storage.values.set('acttub.waitingUpload:u1', JSON.stringify({ owner: 'u1' }));
  assert.equal(await store.load('u1'), null);
  assert.equal(storage.values.size, 0);
});

test('기기를 읽지 못하면 대기를 보존하고, 다른 계정 값은 현재 계정의 키에서만 버린다', async () => {
  const other = { ...base, owner: 'u2' };
  await store.save(other);
  const key = 'acttub.waitingUpload:u1';
  storage.values.set(key, JSON.stringify(other));
  const getItem = storage.getItem;
  const failure = new Error('읽지 못함');
  storage.getItem = async () => { throw failure; };
  await assert.rejects(store.load('u1'), (error) => error === failure);
  assert.equal(storage.values.has(key), true);

  storage.getItem = getItem;
  assert.equal(await store.load('u1'), null);
  assert.equal(storage.values.has(key), false);
  assert.deepEqual(await store.load('u2'), other);
});
