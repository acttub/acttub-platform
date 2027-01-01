import assert from 'node:assert/strict';
import test from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const store = memoryStorage();
globalThis.__secured = store;
stubModules({
  'expo-secure-store': `
    export const getItemAsync = key => globalThis.__secured.getItem(key);
    export const setItemAsync = (key, value) => globalThis.__secured.setItem(key, value);
    export const deleteItemAsync = key => globalThis.__secured.removeItem(key);`,
});
const { forgetPassedGate, readPassedGate, rememberPassedGate } = await import('../lib/passed-gate.ts');

const DAY = 86_400_000;
const me = { id: 'u1', profile_complete: true, profile: { name: '민지' } };

test('7일 안에 동의와 프로필 확인을 통과했으면 그 사람을 준다', async () => {
  await rememberPassedGate(me, 0);
  assert.deepEqual(await readPassedGate(7 * DAY - 1), me);
  assert.equal(await readPassedGate(7 * DAY), null, '7일이 지났다');

  await forgetPassedGate();
  assert.equal(await readPassedGate(1), null);
});

test('프로필을 다 채우지 않았거나 남은 값을 못 읽으면 보통 때처럼 확인부터 한다', async () => {
  await rememberPassedGate({ ...me, profile_complete: false }, 0);
  assert.equal(await readPassedGate(1), null);
  const [key] = store.values.keys();
  for (const broken of ['{', '{}']) {
    store.values.set(key, broken);
    assert.equal(await readPassedGate(1), null, broken);
  }
  await rememberPassedGate(me, 0);
  store.getItem = async () => { throw new Error('locked'); };
  assert.equal(await readPassedGate(1), null, '잠긴 저장소');
});
