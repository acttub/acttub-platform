import assert from 'node:assert/strict';
import { test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const storage = memoryStorage();
globalThis.__introStore = storage;
stubModules({
  './device-storage.ts': `export function deviceStorage() {
    if (!globalThis.__introStore) throw new Error('native module missing');
    return globalThis.__introStore;
  }`,
});
const { hasBrowsedChallenges, markChallengesBrowsed, hasFinishedFirstChallenge, markFirstChallengeFinished } = await import('../lib/challenge/intro-state.ts');

test('「챌린지 둘러보기」를 고른 기기는 기억하고, 저장소를 못 쓰면 안 고른 것으로 친다(SOMA-827)', async () => {
  storage.values.clear();
  assert.equal(await hasBrowsedChallenges(), false);
  await markChallengesBrowsed();
  assert.equal(await hasBrowsedChallenges(), true);
  assert.equal(storage.values.get('acttub.challenge.browsed'), '1');

  storage.values.clear();
  globalThis.__introStore = null;
  assert.equal(await hasBrowsedChallenges(), false);
  await markChallengesBrowsed();
  globalThis.__introStore = storage;
  assert.equal(await hasBrowsedChallenges(), false);
});

test('둘러보기와 첫 참여는 각 키에 1로 따로 적고 읽거나 쓰기 실패 시 안내를 남긴다', async (t) => {
  storage.values.clear();
  await markChallengesBrowsed();
  assert.equal(await hasFinishedFirstChallenge(), false);
  await markFirstChallengeFinished();
  assert.equal(await hasFinishedFirstChallenge(), true);
  assert.deepEqual([...storage.values], [
    ['acttub.challenge.browsed', '1'],
    ['acttub.challenge.firstEntryDone', '1'],
  ]);
  const broken = async () => { throw new Error('disk'); };
  t.mock.method(storage, 'getItem', broken);
  t.mock.method(storage, 'setItem', broken);
  assert.equal(await hasFinishedFirstChallenge(), false);
  await markFirstChallengeFinished();
});
