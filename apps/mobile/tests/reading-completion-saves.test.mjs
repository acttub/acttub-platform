import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { ApiError, NetworkError } from '../lib/api-request.ts';
import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const DAY = 86_400_000;
const state = { storage: memoryStorage(), user: { id: 'a' }, sent: [], fail: null };
globalThis.__completion = state;
stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.__completion.storage;',
  '@/lib/token-store': 'export const getStoredUser = () => globalThis.__completion.user;',
  '@/lib/reading/store': `const s = globalThis.__completion;
    export async function saveProgress(id, body) { if (s.fail) throw s.fail; s.sent.push([id, body.progress_seq]); return { progress_seq: 99 }; }`,
});
const { COMPLETION_SAVES_KEY, completionSaveOf, flushCompletionSaves } = await import('../lib/reading/completion-saves.ts');

const settle = async () => { for (let i = 0; i < 20; i++) await new Promise((r) => setImmediate(r)); };
const saved = () => JSON.parse(state.storage.values.get(COMPLETION_SAVES_KEY) ?? '[]');
const keep = async (id, seq = 5) => { completionSaveOf(id).keep({ progress_seq: seq, complete: true, line_results: [] }); await settle(); };

beforeEach(() => {
  state.storage.values.clear();
  Object.assign(state, { user: { id: 'a' }, sent: [], fail: null });
});

test('끊긴 채 끝낸 회차의 완료 저장은 앱을 다시 켜면 보내고, 서버가 무시해도 다시 보내지 않는다', async () => {
  await keep('r1');
  state.fail = new NetworkError();
  await flushCompletionSaves();
  assert.equal(saved().length, 1);

  state.fail = null;
  await flushCompletionSaves();
  await flushCompletionSaves();
  assert.deepEqual(state.sent, [['r1', 5]]);
  assert.deepEqual(saved(), []);
});

test('이미 끝난 회차라 거절되면 버리고, 회차마다 마지막 것 하나만 둔다', async () => {
  await keep('r1', 5);
  await keep('r1', 6);
  await keep('r2', 2);
  assert.deepEqual(saved().map((s) => [s.sessionId, s.body.progress_seq]), [['r1', 6], ['r2', 2]]);
  completionSaveOf('r2').clear();
  await settle();
  state.fail = new ApiError(409, '닫힘', 'session_closed');
  await flushCompletionSaves();
  assert.deepEqual(saved(), []);
});

test('다른 계정의 완료 저장은 보내지 않고 두고, 7일 지난 것은 버린다', async () => {
  await keep('r1');
  state.user = { id: 'b' };
  await flushCompletionSaves();
  assert.deepEqual(state.sent, []);
  assert.equal(saved().length, 1);

  state.storage.values.set(COMPLETION_SAVES_KEY, JSON.stringify(saved().map((s) => ({ ...s, createdAt: Date.now() - 7 * DAY - 1 }))));
  state.user = { id: 'a' };
  await flushCompletionSaves();
  assert.deepEqual(state.sent, []);
  assert.deepEqual(saved(), []);
});
