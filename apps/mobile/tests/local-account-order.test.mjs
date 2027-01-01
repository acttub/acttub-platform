import assert from 'node:assert/strict';
import { test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const storage = memoryStorage();
const calls = [];
let fail;
function record(step, ...args) {
  calls.push([step, ...args]);
  if (step === fail) throw new Error('기기 오류');
}

for (const method of ['getItem', 'getAllKeys', 'multiRemove']) {
  const run = storage[method];
  storage[method] = async (...args) => {
    record(method, ...args);
    return run(...args);
  };
}
globalThis.__wipe = { storage, record };
stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.__wipe.storage;',
  '@/lib/account-files': `const { record } = globalThis.__wipe;
    export async function listAccountCacheFiles() {
      record('list');
      return ['file:///cache/speech.wav'];
    }
    export const purgeDeviceFiles = async () => record('ledger');
    export const purgeLibraryFiles = async () => record('library');
    export const deleteDeviceFile = async uri => record('file', uri);`,
  'expo-image': `const { record } = globalThis.__wipe;
    export const Image = {
      clearMemoryCache: async () => record('memory'),
      clearDiskCache: async () => record('disk'),
    };`,
  'expo-secure-store': 'export const deleteItemAsync = async key => globalThis.__wipe.record("secure", key);',
});
const { clearAccountCache, clearLocalAccountData } = await import('../lib/local-account-data.ts');

const cache = ['acttub.consentPrefs', 'acttub.profilePhotoUri', 'acttub.profileBio', 'acttub.push.settings', 'acttub.skeletonHints'];
const snapshots = ['acttub.homeSnapshot.u1', 'acttub.homeSnapshot.u2', 'acttub.homeSnapshot.u2.board'];
const history = ['acttub.practiceDays.v2.u2', 'acttub.firstUse.graduated.u2', 'acttub.reading.scripts'];
const outside = ['device.pendingTokenClear', 'device.pendingPushTokenDeletions', 'device.lastLoginProvider', 'other.acttub.homeSnapshot.u2'];
const secured = [['secure', 'acttub.userName'], ['secure', 'acttub.passedGate']];
const all = [...cache, ...snapshots, ...history, ...outside];

function start(failure) {
  storage.values.clear();
  for (const key of all) storage.values.set(key, key);
  storage.values.set('acttub.reading.scripts', JSON.stringify([{ recordings: [{ uri: 'file:///cache/line.m4a' }] }]));
  calls.length = 0;
  fail = failure;
}

function remaining(keys) {
  assert.deepEqual([...storage.values.keys()], keys);
  for (const key of outside) assert.equal(storage.values.get(key), key);
}

for (const failure of [null, 'multiRemove', 'getAllKeys', 'secure']) {
  test(`로그아웃은 캐시·모든 홈 사본만 지우고 다른 계정의 연습일·졸업 기록을 남긴다 (${failure ?? '성공'})`, async () => {
    start(failure);
    await clearAccountCache();
    assert.deepEqual(calls, [
      ['multiRemove', cache], ['getAllKeys'], ...secured,
      ...(failure === 'getAllKeys' ? [] : [['multiRemove', snapshots]]),
    ]);
    if (failure === 'multiRemove') remaining(all);
    else if (failure === 'getAllKeys') remaining([...snapshots, ...history, ...outside]);
    else remaining([...history, ...outside]);
  });
}

for (const failure of [null, 'getItem', 'list', 'ledger', 'memory', 'disk', 'library', 'file', 'getAllKeys', 'multiRemove', 'secure']) {
  test(`탈퇴는 녹음·파일을 먼저 찾고 acttub. 키를 비우며 접두사 밖의 값은 그대로 둔다 (${failure ?? '성공'})`, async () => {
    start(failure);
    await clearLocalAccountData();
    assert.deepEqual(calls, [
      ['getItem', 'acttub.reading.scripts'], ['list'], ['ledger'], ['memory'], ['disk'], ['library'],
      ...(failure === 'getItem' ? [] : [['file', 'file:///cache/line.m4a']]),
      ...(failure === 'list' ? [] : [['file', 'file:///cache/speech.wav']]),
      ['getAllKeys'], ...secured,
      ...(failure === 'getAllKeys' ? [] : [['multiRemove', [...cache, ...snapshots, ...history]]]),
    ]);
    remaining(failure === 'getAllKeys' || failure === 'multiRemove' ? all : outside);
  });
}
