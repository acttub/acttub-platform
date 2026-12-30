import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { memoryStorage, stubModules } from './helpers/stub-modules.mjs';

const state = { storage: memoryStorage(), calls: [], events: [], group: async () => null };
globalThis.__startSession = state;
stubModules({
  '@react-native-async-storage/async-storage': 'export default globalThis.__startSession.storage;',
  '@/lib/analytics': 'export const logEvent = (name, params) => globalThis.__startSession.events.push([name, params]);',
  '@/lib/api': `const s = globalThis.__startSession;
    const made = (ordinal) => ({ id: 'p1', root_id: 'root-1', ordinal, created_at: '2026-12-25T00:00:00Z' });
    export const api = {
      createPractice: async (body) => { s.calls.push(['create', body]); if (s.fail) throw s.fail; return made(1); },
      continuePractice: async (id, body) => { s.calls.push(['continue', id, body]); if (s.fail) throw s.fail; return made(3); },
      getPracticeGroup: async (rootId) => { s.calls.push(['group', rootId]); return s.group(); },
    };`,
});
const { ApiError, NetworkError } = await import('../lib/api-request.ts');
const { resolveStartFailure, startWithVideo, startWithoutVideo } = await import('../lib/practice/start-session.ts');
const { emptyBlockageDraft, emptySceneDraft } = await import('../lib/practice/start.ts');
const { hasAgreedRights, rememberAgreedRights } = await import('../lib/practice/rights-memory.ts');
const { loadSceneTakes, resetSceneTakesForTest } = await import('../lib/practice/scene-takes.ts');
const { getPractice } = await import('../lib/practice/session-state.ts');

const start = { continueFrom: null, scene: emptySceneDraft, blockage: emptyBlockageDraft };
const refuse = (status, code) => new ApiError(status, code, code, code, { detail: code });

beforeEach(() => {
  state.storage.values.clear();
  resetSceneTakesForTest();
  Object.assign(state, { calls: [], events: [], fail: null, group: async () => null });
});

test('새 연습은 새 묶음을, 이어하기는 그 회차에 잇는 회차를 만들고 권리 동의를 기억한다', async () => {
  const request = { requestId: 'r', videoId: 'v' };
  await startWithVideo('u1', request, { ...start, title: '햄릿' });
  assert.equal(state.calls[0][0], 'create');
  assert.deepEqual([state.calls[0][1].request_id, state.calls[0][1].video_id, state.calls[0][1].title], ['r', 'v', '햄릿']);
  await startWithVideo('u1', request, { ...start, continueFrom: { rootId: 'root-1', practiceId: 'p0' } });
  assert.deepEqual(state.calls[1].slice(0, 2), ['continue', 'p0']);
  assert.deepEqual(state.events, [
    ['practice_start', { ordinal: 1, continued: false }],
    ['practice_start', { ordinal: 3, continued: true }],
  ]);
  assert.equal(await hasAgreedRights('u1'), true);
});

test('권리 동의는 계정별로만 남고 계정을 모르면 읽거나 적지 않는다', async () => {
  await rememberAgreedRights('u1');
  await rememberAgreedRights(null);
  assert.deepEqual([...state.storage.values], [['acttub.practice.rightsAgreed:u1', '1']]);
  assert.equal(await hasAgreedRights('u2'), false);
  assert.equal(await hasAgreedRights(null), false);
});

test('기기 설정을 읽거나 적지 못해도 동의했다고 보지 않고 진행한다', async () => {
  const broken = { getItem: () => { throw new Error('읽기'); }, setItem: async () => { throw new Error('저장'); } };
  await rememberAgreedRights('u1', broken);
  assert.equal(await hasAgreedRights('u1', broken), false);
});

test('대본에서 왔으면 시작한 뒤에만 「코칭 받음」으로 적는다', async () => {
  const request = { requestId: 'r', videoId: 'v' };
  state.fail = new NetworkError();
  await assert.rejects(startWithVideo('u1', request, { ...start, scriptId: 's1' }));
  assert.deepEqual(await loadSceneTakes('u1'), {});
  assert.deepEqual(state.events, []);

  state.fail = null;
  await startWithVideo('u1', request, { ...start, scriptId: 's1' });
  await new Promise((r) => setImmediate(r));
  assert.equal((await loadSceneTakes('u1')).s1.coachRootId, 'root-1');
});

test('영상 없이 시작하면 코치 화면이 쓸 회차를 들려 준다', async () => {
  await startWithoutVideo({ request_id: 'r', session_purpose: 'concern' });
  assert.equal(getPractice().practiceId, 'p1');
  await startWithoutVideo({ request_id: 'r', session_purpose: 'reading', reading_session_id: 'rs' });
  assert.deepEqual(state.events.map(([, params]) => Boolean(params.from_reading)), [false, true]);
});

test('묶음에 열린 회차가 있으면(409) 그 묶음에서 찾아 그 대화로 보낸다. 못 찾으면 먼저 마치라고 한다', async () => {
  const busy = refuse(409, 'practice_in_progress');
  state.group = async () => ({ in_progress_practice_id: 'p9' });
  assert.deepEqual(await resolveStartFailure(busy, 'root-1'), { go: 'coach', practiceId: 'p9' });
  assert.deepEqual(state.calls, [['group', 'root-1']]);
  for (const group of [async () => ({ in_progress_practice_id: null }), async () => { throw new NetworkError(); }]) {
    state.group = group;
    assert.equal((await resolveStartFailure(busy, 'root-1')).go, 'message');
  }
});

test('그 밖의 실패는 한도 안내나 까닭 문구다', async () => {
  assert.deepEqual(await resolveStartFailure(refuse(429, 'free_daily_coaching_limit'), null), { go: 'pro' });
  const text = async (error, fallback) => (await resolveStartFailure(error, null, fallback)).text;
  assert.match(await text(refuse(422, 'video_not_ready')), /지워져/);
  const daily = await text(refuse(429, 'guest_daily_analysis_limit'));
  assert.equal(await text(new ApiError(429, 'x')), daily);
  assert.notEqual(await text(new NetworkError()), daily);
  assert.equal(await text(new ApiError(503, 'upstream')), await text(new NetworkError()));
  assert.equal(await text(refuse(404, 'not_found'), '코칭을 시작하지 못했어요'), '코칭을 시작하지 못했어요');
  assert.equal(/not_found/.test(await text(refuse(404, 'not_found'))), false);
});
