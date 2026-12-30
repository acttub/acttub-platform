import assert from 'node:assert/strict';
import test from 'node:test';

import { stubModules } from './helpers/stub-modules.mjs';

globalThis.__perform = [];
stubModules({ '@/lib/analytics': 'export const logEvent = (...event) => globalThis.__perform.push(event);' });
const { canPerform, detailTitleKey } = await import('../lib/challenge/browse.ts');
const { openChallengeRecording } = await import('../lib/challenge/perform.ts');

const NOW = Date.parse('2026-10-15T12:00:00+09:00');
const ongoing = { ends_at: '2026-10-20T00:00:00+09:00', featured_on: null };
const ended = { ends_at: '2026-10-10T00:00:00+09:00', featured_on: null };

test('challenge: 종료된 챌린지에는 참여할 수 없다 — 서버도 422 challenge_closed 로 막는다(SOMA-712)', () => {
  assert.equal(canPerform(ongoing, NOW), true);
  assert.equal(canPerform(ended, NOW), false);
});

test('challenge: 상세 제목 — 오늘의 챌린지로 뽑힌 진행 중 챌린지만 「오늘의 챌린지」, 나머지는 「챌린지」', () => {
  assert.equal(detailTitleKey({ ...ongoing, featured_on: '2026-10-15' }, NOW), 'challenges.detailTitle');
  assert.equal(detailTitleKey(ongoing, NOW), 'challenges.title');
  assert.equal(detailTitleKey({ ...ended, featured_on: '2026-10-07' }, NOW), 'challenges.title');
  assert.equal(detailTitleKey(null, NOW), 'challenges.title');
});

test('challenge: 연기하기는 그 챌린지의 대사로 카메라를 열고, 끝난 챌린지면 열지 않는다', () => {
  const pushed = [];
  const router = { push: (href) => pushed.push(href) };
  const later = new Date(Date.now() + 86_400_000).toISOString();
  const before = new Date(Date.now() - 86_400_000).toISOString();

  openChallengeRecording(router, { id: 'c1', line: '죽느냐 사느냐', work: '햄릿', ends_at: before });
  assert.deepEqual(pushed, []);
  assert.deepEqual(globalThis.__perform, []);

  openChallengeRecording(router, { id: 'c1', line: '죽느냐 사느냐', work: '햄릿', ends_at: later });
  assert.deepEqual(pushed, [
    { pathname: '/record-video', params: { mode: 'challenge', challengeId: 'c1', line: '죽느냐 사느냐', work: '햄릿' } },
  ]);
  assert.deepEqual(globalThis.__perform, [['challenge_perform_tap', { id: 'c1' }]]);
});
