import assert from 'node:assert/strict';
import { test } from 'node:test';

import { practiceSuggestion } from '../lib/practice/practice-suggest.ts';

test('권유 — 기록이 없으면 새 대본으로 시작하자고 한다', () => {
  assert.deepEqual(practiceSuggestion(null), {
    kind: 'start',
    message: 'practiceTab.suggestStart',
    params: {},
    action: 'practiceTab.suggestStartGo',
  });
});

test('권유 — 리딩 중이면 읽은 줄까지 말하고 이어 읽자고 한다, 진행을 모르면 줄 수 없이', () => {
  const withProgress = practiceSuggestion({ title: '옥상 장면', step: 'reading', progress: { done: 3, total: 9 }, readCount: 0 });
  assert.equal(withProgress.kind, 'reading');
  assert.equal(withProgress.message, 'practiceTab.suggestReadingProgress');
  assert.deepEqual(withProgress.params, { title: '옥상 장면', done: 3, total: 9 });
  assert.equal(withProgress.action, 'practiceTab.suggestReadingGo');

  const noProgress = practiceSuggestion({ title: '옥상 장면', step: 'reading', progress: null, readCount: 0 });
  assert.equal(noProgress.message, 'practiceTab.suggestReading');
  assert.deepEqual(noProgress.params, { title: '옥상 장면' });
});

test('권유 — 리딩을 끝냈으면 끝낸 횟수와 함께 찍자고 한다, 횟수를 모르면 횟수 없이', () => {
  const counted = practiceSuggestion({ title: '옥상 장면', step: 'read', progress: null, readCount: 2 });
  assert.equal(counted.kind, 'read');
  assert.equal(counted.message, 'practiceTab.suggestRead');
  assert.deepEqual(counted.params, { title: '옥상 장면', count: 2 });
  assert.equal(counted.action, 'practiceTab.rowGoShoot');

  const uncounted = practiceSuggestion({ title: '옥상 장면', step: 'read', progress: null, readCount: 0 });
  assert.equal(uncounted.message, 'practiceTab.suggestReadDone');
  assert.deepEqual(uncounted.params, { title: '옥상 장면' });
});

test('권유 — 찍었으면 코칭, 코칭 받았으면 다시 읽기', () => {
  const shot = practiceSuggestion({ title: '편의점 앞', step: 'shot', progress: null, readCount: 1 });
  assert.deepEqual(shot, { kind: 'shot', message: 'practiceTab.suggestShot', params: { title: '편의점 앞' }, action: 'practiceTab.rowGoCoach' });
  const coached = practiceSuggestion({ title: '편의점 앞', step: 'coached', progress: null, readCount: 1 });
  assert.deepEqual(coached, { kind: 'coached', message: 'practiceTab.suggestCoached', params: { title: '편의점 앞' }, action: 'practiceTab.rowGoAgain' });
});
