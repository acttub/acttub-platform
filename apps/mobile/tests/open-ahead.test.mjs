import assert from 'node:assert/strict';
import test from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

const calls = (globalThis.__openAhead = []);
stubModules({
  './screen-api': `
    const kept = (how) => new Proxy({}, { get: (_, name) => (...args) => { globalThis.__openAhead.push([how, name, ...args]); return Promise.reject(new Error('끊김')); } });
    export const screenApi = kept('screen'); export const aheadApi = kept('ahead');`,
});
const { openAhead, pressAhead } = await import('../lib/open-ahead.ts');

test('손가락이 40ms 머물면 다음 화면의 답을 미리 받고, 밀려고 댄 손가락에는 받지 않는다', (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let ran = 0;
  const { onPressIn, onPressOut } = pressAhead(() => (ran += 1));
  onPressIn();
  t.mock.timers.tick(39);
  onPressOut();
  t.mock.timers.tick(100);
  assert.equal(ran, 0);
  onPressIn();
  t.mock.timers.tick(40);
  onPressOut();
  assert.equal(ran, 1);
});

test('미리 받기는 다음 화면이 처음 부를 답과 같은 것을 부르고, 실패해도 조용하다', async () => {
  const asked = (run) => {
    calls.length = 0;
    run();
    return calls.map(([how, name, ...args]) => [how, name, ...args]);
  };
  assert.deepEqual(asked(() => openAhead.post('p1')), [['screen', 'communityPost', 'p1'], ['screen', 'communityComments', 'p1']]);
  assert.deepEqual(asked(() => openAhead.challenge('c1')), [['screen', 'getChallenge', 'c1'], ['screen', 'listChallengeEntries', 'c1', { sort: 'likes' }]]);
  const coach = [['ahead', 'getConversation', 'v1'], ['ahead', 'getPracticeAnalysis', 'r1']];
  assert.deepEqual(asked(() => openAhead.coach('r1', 'v1', false)), coach);
  assert.deepEqual(asked(() => openAhead.coach('r1', 'v1', true)), [...coach, ['ahead', 'getPracticeNote', 'r1']], '끝난 대화는 노트도 보인다');
  await new Promise((resolve) => setImmediate(resolve));
});
