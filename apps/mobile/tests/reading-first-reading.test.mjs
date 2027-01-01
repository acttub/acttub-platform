import assert from 'node:assert/strict';
import { beforeEach, mock, test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const store = memoryStorage();
const list = mock.fn();
globalThis.firstReading = { store, api: { listReadingScripts: list } };
const device = 'export const deviceStorage = () => globalThis.firstReading.store;';
stubModules({
  './device-storage.ts': device,
  '../device-storage.ts': device,
  '@/lib/api': 'export const api = globalThis.firstReading.api;',
});

const { finishedFromScripts, hasFinishedReading, markReadingFinished, setFirstReadingSession, isFirstReadingSession } = await import('../lib/reading/first-reading.ts');
const { setFirstUseOwner } = await import('../lib/practice/first-use-graduation.ts');

beforeEach(() => {
  list.mock.resetCalls();
  store.values.clear();
});

test('첫 리딩 판단: 마지막 회차가 완료인 대본이 하나라도 있으면 끝까지 읽어 본 사람이다', () => {
  assert.equal(finishedFromScripts([]), false);
  assert.equal(finishedFromScripts([{ status: 'reading' }, { status: 'no_cast' }]), false);
  assert.equal(finishedFromScripts([{ status: 'reading' }, { status: 'completed' }]), true);
});

test('첫 리딩 판단: 이 기기 표시 → 서버 목록 순으로 보고, 서버에서 확인되면 표시를 남긴다', async () => {
  setFirstUseOwner('u1');
  list.mock.mockImplementation(async () => ({ scripts: [{ status: 'reading' }] }));
  assert.equal(await hasFinishedReading(), false);
  list.mock.mockImplementation(async () => ({ scripts: [{ status: 'completed' }] }));
  assert.equal(await hasFinishedReading(), true);
  assert.equal(store.values.get('acttub.reading.finishedOnce.u1'), '1');
  // 표시가 있으면 서버를 묻지 않는다.
  assert.equal(await hasFinishedReading(), true);
  assert.equal(list.mock.callCount(), 2);
});

test('첫 리딩 판단: 서버를 못 물으면 끝낸 사람으로 보고 기존 흐름을 쓴다', async () => {
  setFirstUseOwner('u2');
  list.mock.mockImplementation(async () => { throw new Error('offline'); });
  assert.equal(await hasFinishedReading(), true);
});

test('첫 리딩: 끝까지 읽은 순간 계정별로 표시를 남긴다', async () => {
  setFirstUseOwner('u3');
  await markReadingFinished();
  assert.equal(store.values.get('acttub.reading.finishedOnce.u3'), '1');
});

test('첫 리딩 회차는 배역 고르기에서 적은 그 회차만 맞다', () => {
  setFirstReadingSession('r1');
  assert.equal(isFirstReadingSession('r1'), true);
  assert.equal(isFirstReadingSession('r2'), false);
  assert.equal(isFirstReadingSession(null), false);
  setFirstReadingSession(null);
  assert.equal(isFirstReadingSession('r1'), false);
});

test('기기 표시를 읽거나 쓸 수 없어도 서버에서 첫 리딩을 판단하고 끝낸다', async (t) => {
  setFirstUseOwner('u4');
  t.mock.method(store, 'getItem', async () => { throw new Error('locked'); });
  t.mock.method(store, 'setItem', async () => { throw new Error('full'); });
  list.mock.mockImplementation(async () => ({ scripts: [] }));
  assert.equal(await hasFinishedReading(), false);
  list.mock.mockImplementation(async () => ({ scripts: [{ status: 'completed' }] }));
  assert.equal(await hasFinishedReading(), true);
  await markReadingFinished();
  assert.equal(store.values.size, 0);
});
