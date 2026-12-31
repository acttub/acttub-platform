import assert from 'node:assert/strict';
import test from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

const api = {};
globalThis.__examples = api;
stubModules({ '@/lib/api': 'export const api = globalThis.__examples;' });
const { loadExampleUrl } = await import('../lib/challenge/example-pick.ts');

const entry = (rank, url) => ({ rank, playback_url: url });
const load = (map, lastWeekId = 'last') => {
  api.listChallengeEntries = async (id, options) => {
    assert.deepEqual(options, { sort: 'likes' });
    if (map[id] instanceof Error) throw map[id];
    return { entries: map[id] ?? [], next_cursor: null, ranking_state: null };
  };
  return loadExampleUrl({ lastWeekId, featuredId: 'now' });
};

test('지난주 선정작(3위 안)의 재생 주소를 쓴다', async () => {
  const url = await load({ last: [entry(1, null), entry(2, 'L2'), entry(5, 'L5')], now: [entry(null, 'N1')] });
  assert.equal(url, 'L2');
});

test('선정작이 없거나 주소가 없으면 이번 주 좋아요 순 첫 재생 가능 참여작', async () => {
  const run = (last) => load({ last, now: [entry(null, null), entry(null, 'N2')] });
  assert.equal(await run([entry(null, 'X'), entry(4, 'Y')]), 'N2');
  assert.equal(await run([entry(1, null)]), 'N2');
});

test('지난주 조회가 실패하거나 지난주 챌린지가 없으면 이번 주로 넘어간다', async () => {
  const now = [entry(null, 'N1')];
  assert.equal(await load({ last: new Error('x'), now }), 'N1');
  assert.equal(await load({ now }, null), 'N1');
});

test('후보가 전혀 없으면 null', async () => {
  assert.equal(await load({ now: [entry(null, null)] }, null), null);
});
