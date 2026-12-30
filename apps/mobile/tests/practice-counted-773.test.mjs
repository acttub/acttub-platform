import assert from 'node:assert/strict';
import test from 'node:test';

import { countedPractices, readingStopCounted } from '../lib/practice/counted.ts';
import { readDialogueCount as readMyDialogueCount } from '../lib/reading/session-results.ts';

const note = { id: 'n', title: null, kind: 'focus' };

test('연습 1회: 코칭은 노트가 생긴 회차, 챌린지는 올린 참여작', () => {
  const counted = countedPractices({
    groups: [
      { practices: [{ created_at: '2026-10-01T00:00:00Z', note }, { created_at: '2026-10-02T00:00:00Z', note: null }] },
      { practices: [{ created_at: '2026-10-03T00:00:00Z', note: null }] },
    ],
    entries: [{ created_at: '2026-10-06T00:00:00Z' }, { created_at: '2026-10-06T01:00:00Z' }],
  });
  assert.deepEqual(counted, [
    { kind: 'coaching', at: '2026-10-01T00:00:00Z' },
    { kind: 'challenge', at: '2026-10-06T00:00:00Z' },
    { kind: 'challenge', at: '2026-10-06T01:00:00Z' },
  ]);
  assert.deepEqual(countedPractices({}), []);
});

test('리딩: 「그만하기」로 끝내도 내 대사를 한 줄이라도 읽었으면 센다 — 상대 대사만 지났으면 안 센다(10/29)', () => {
  const lines = [
    { type: 'dialogue', role: '상대', text: '왔어?' },
    { type: 'direction', text: '문을 연다' },
    { type: 'dialogue', role: '나', text: '응' },
    { type: 'dialogue', role: '상대', text: '앉아' },
  ];
  assert.equal(readMyDialogueCount(lines, 0, 1, ['나']), 0);
  assert.equal(readMyDialogueCount(lines, 0, 3, ['나']), 1);
  assert.equal(readMyDialogueCount(lines, 0, -1, ['나']), 0);
  assert.equal(readingStopCounted(0), false);
  assert.equal(readingStopCounted(1), true);
});
