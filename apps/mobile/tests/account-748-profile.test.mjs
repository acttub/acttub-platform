import assert from 'node:assert/strict';
import test from 'node:test';

import { monthPracticeCounts, profileTabCards } from '../lib/profile-month-stats.ts';

const NOW = new Date('2026-10-19T12:00:00+09:00');

test('monthPracticeCounts: 서버가 센 날 가운데 이번 달(한국 시간) 것만 종류별로 더한다', () => {
  const days = [
    { day: '2025-10-05', coaching: 9, reading: 9, challenge: 9 },
    { day: '2026-09-30', coaching: 1, reading: 0, challenge: 0 },
    { day: '2026-10-01', coaching: 1, reading: 1, challenge: 0 },
    { day: '2026-10-18', coaching: 1, reading: 0, challenge: 2 },
  ];
  assert.deepEqual(monthPracticeCounts(days, NOW), { coaching: 2, reading: 1, challenge: 2, total: 5 });
  // 한국은 이미 11월 1일이다.
  assert.equal(monthPracticeCounts(days, new Date('2026-10-31T15:00:00Z')).total, 0);
  assert.deepEqual(monthPracticeCounts([], NOW), { coaching: 0, reading: 0, challenge: 0, total: 0 });
});

test('profileTabCards: 연습 기록 카드는 마지막 연습이 최근인 묶음부터, 숨긴 묶음은 뺀다', () => {
  const cards = profileTabCards([
    { root_id: 'a', hidden_at: null, last_practiced_at: '2026-10-01T00:00:00Z', practices: [] },
    { root_id: 'b', hidden_at: '2026-10-02T00:00:00Z', last_practiced_at: '2026-10-10T00:00:00Z', practices: [] },
    { root_id: 'c', hidden_at: null, last_practiced_at: null, practices: [{ created_at: '2026-10-12T00:00:00Z' }] },
  ]);
  assert.deepEqual(cards.map((card) => card.group.root_id), ['c', 'a']);
  assert.equal(cards[0].at, '2026-10-12T00:00:00Z');
});
