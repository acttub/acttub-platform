import assert from 'node:assert/strict';
import { test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

globalThis.__analysisStorage = memoryStorage();
stubModules({ '@react-native-async-storage/async-storage': 'export default globalThis.__analysisStorage;' });
const { pendingAnalysisStore } = await import('../lib/analysis-storage.ts');

test('기다리던 분석을 기기에 적었다가 그 계정으로 다시 찾는다', async () => {
  const handle = await pendingAnalysisStore.save('u1', 'p1');
  assert.equal((await pendingAnalysisStore.loadForOwner('u1')).record.practice_id, 'p1');
  assert.equal(await pendingAnalysisStore.loadForOwner('u2'), null);

  await pendingAnalysisStore.remove(handle);
  assert.equal(await pendingAnalysisStore.loadForOwner('u1'), null);
});
