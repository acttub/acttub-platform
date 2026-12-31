import assert from 'node:assert/strict';
import test from 'node:test';

import { translate } from '../lib/i18n.ts';
import { continueActionFor, continueActionLabel, planFor } from '../lib/practice/resume.ts';

test('practice.resume: 지난 기록·액티에서 다음 테이크를 찍으면 장면은 비어 있다', () => {
  const plan = planFor({ kind: 'group', rootId: 'root-2', practiceId: 'practice-2' });

  assert.deepEqual(plan.scene, { situation: '', character: '', goal: '' });
  assert.deepEqual(plan.continueFrom, { rootId: 'root-2', practiceId: 'practice-2' });
});

test('practice.start: 이어하기가 아니면 빈 준비 화면이고, 빠진 장면 칸은 비워 싣는다', () => {
  assert.deepEqual(planFor(null), { continueFrom: null, scene: { situation: '', character: '', goal: '' } });
  assert.deepEqual(planFor({ kind: 'reading', scene: { situation: '옥상' }, scriptId: 's1' }), {
    continueFrom: null,
    scene: { situation: '옥상', character: '', goal: '' },
    scriptId: 's1',
  });
});

test('practice.resume: 열린 테이크가 있으면 「대화 이어 가기」, 없으면 「다음 테이크 찍기」 하나만 고른다(SOMA-672)', () => {
  assert.deepEqual(continueActionFor({ in_progress_practice_id: 'practice-9' }), { kind: 'resume', practiceId: 'practice-9' });
  assert.deepEqual(continueActionFor({ in_progress_practice_id: null }), { kind: 'nextTake' });
  assert.deepEqual(continueActionFor(null), { kind: 'nextTake' });

  assert.equal(translate(continueActionLabel({ kind: 'resume', practiceId: 'p' })), '대화 이어 가기');
  assert.equal(translate(continueActionLabel({ kind: 'nextTake' })), '다음 테이크 찍기');
});
