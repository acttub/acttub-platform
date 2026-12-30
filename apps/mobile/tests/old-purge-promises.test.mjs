import assert from 'node:assert/strict';
import { test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

// 옛 앱이 기기에만 적어 둔 「분석 끝나면 영상 바로 지우기」 약속.
const KEY = 'acttub.practice.purgeAfterAnalysis';
const state = { storage: memoryStorage(), practices: {}, purged: [], purgeFails: false };
globalThis.__oldPromises = state;
stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.__oldPromises.storage;',
  '@/lib/api': `const s = globalThis.__oldPromises;
    export const api = {
      getPractice: async (id) => { if (!s.practices[id]) throw new Error('404'); return s.practices[id]; },
      purgeVideoFile: async (id) => { if (s.purgeFails) throw new Error('down'); s.purged.push(id); },
    };`,
});
const { keepOldPurgePromises } = await import('../lib/practice/old-purge-promises.ts');
const left = () => JSON.parse(state.storage.values.get(KEY) ?? 'null');

test('대화가 닫혔거나 하루가 지난 회차의 영상만 파기하고, 못 지킨 약속은 남긴다', async () => {
  await keepOldPurgePromises();
  assert.deepEqual(state.purged, []);

  const now = new Date().toISOString();
  state.practices = {
    closed: { conversation_status: 'closed', created_at: now },
    dayOld: { conversation_status: 'open', created_at: new Date(Date.now() - 86_400_001).toISOString() },
    open: { conversation_status: 'open', created_at: now },
  };
  state.storage.values.set(KEY, JSON.stringify({ closed: 'v1', dayOld: 'v2', open: 'v3', unknown: 'v4' }));

  state.purgeFails = true;
  await keepOldPurgePromises();
  assert.deepEqual(left(), { closed: 'v1', dayOld: 'v2', open: 'v3', unknown: 'v4' });

  state.purgeFails = false;
  await keepOldPurgePromises();
  assert.deepEqual(state.purged, ['v1', 'v2']);
  assert.deepEqual(left(), { open: 'v3', unknown: 'v4' });
});

test('다 지키면 기록을 지운다', async () => {
  state.practices = { closed: { conversation_status: 'closed', created_at: new Date().toISOString() } };
  state.storage.values.set(KEY, JSON.stringify({ closed: 'v1' }));
  await keepOldPurgePromises();
  assert.equal(left(), null);
});
