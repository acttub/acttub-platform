import assert from 'node:assert/strict';
import test from 'node:test';

import {
  firstTimeStateFrom,
  firstUserHasPracticeInProgress,
  getFirstTimeState,
  getFirstUserInProgress,
  setFirstUserInProgress,
  setFirstTimeState,
  shouldRememberGraduation,
  subscribeFirstTimeState,
} from '../lib/practice/first-time.ts';

const base = { loaded: true, partial: false, groups: [], scripts: [], practicedDays: 0 };

test('홈 「뭐부터 해 볼까요?」와 같은 기준 — 끝낸 연습이 하나도 없어야 첫 사용자다', () => {
  assert.equal(firstTimeStateFrom(base), 'first');
});

test('연습 1회를 끝내야 첫 사용자가 아니다 — 시작만 하고 나간 사람은 계속 첫 사용자(SOMA-827)', () => {
  assert.equal(firstTimeStateFrom({ ...base, practicedDays: 1 }), 'practiced');
  // 노트 전에 나간 코칭 묶음, 넣기만 한 대본은 아직 첫 사용자다.
  assert.equal(firstTimeStateFrom({ ...base, groups: [{ root_id: 'r1', practices: [{ note: null }] }] }), 'first');
  assert.equal(firstTimeStateFrom({ ...base, scripts: [{ id: 's1', status: 'reading' }] }), 'first');
  // 노트가 생긴 코칭·끝까지 읽은 대본은 끝낸 연습이다.
  assert.equal(firstTimeStateFrom({ ...base, groups: [{ root_id: 'r1', practices: [{ note: { id: 'n' } }] }] }), 'practiced');
  assert.equal(firstTimeStateFrom({ ...base, scripts: [{ id: 's1', status: 'completed' }] }), 'practiced');
  // 지운(숨긴) 묶음이라도 노트가 생겼으면 끝낸 연습이다.
  assert.equal(firstTimeStateFrom({ ...base, groups: [{ root_id: 'r1', hidden_at: '2026-10-11T00:00:00Z', practices: [{ note: { id: 'n' } }] }] }), 'practiced');
  // 묶음을 못 받아도 끝낸 대본·연습한 날이 보이면 첫 사용자가 아니다.
  assert.equal(firstTimeStateFrom({ ...base, partial: true, scripts: [{ id: 's1', status: 'completed' }] }), 'practiced');
});

test('기록을 아직 다 못 받았거나 묶음을 못 받았으면 모른다 — 함부로 첫 사용자로 보지 않는다', () => {
  assert.equal(firstTimeStateFrom({ ...base, loaded: false }), 'unknown');
  assert.equal(firstTimeStateFrom({ ...base, partial: true }), 'unknown');
});

test('첫 사용자 상태는 한 곳에 두고 바뀌면 구독자에게 알린다', () => {
  assert.equal(getFirstTimeState(), 'unknown');
  let calls = 0;
  const off = subscribeFirstTimeState(() => {
    calls += 1;
  });
  setFirstTimeState('first');
  setFirstTimeState('first');
  assert.equal(getFirstTimeState(), 'first');
  assert.equal(calls, 1);
  setFirstTimeState('practiced');
  assert.equal(calls, 2);
  off();
  setFirstTimeState('unknown');
  assert.equal(calls, 2);
});

test('대본 목록·리딩 회차·참여작을 못 받았으면 첫 사용자로 보지 않는다(11/2)', () => {
  assert.equal(firstTimeStateFrom({ ...base, partial: true }), 'unknown');
  // 받은 것만으로도 끝낸 연습이 보이면 그대로 기존 사용자다.
  assert.equal(firstTimeStateFrom({ ...base, partial: true, practicedDays: 2 }), 'practiced');
});

test('기록으로 첫 사용자를 벗어나면 졸업 표시를 남긴다 — 다시 읽기 시작해도 첫 홈으로 돌아가지 않게(11/2)', () => {
  assert.equal(shouldRememberGraduation('practiced', false), true);
  // 이미 남겼거나 아직 표시를 못 읽었으면(null) 남기지 않는다.
  assert.equal(shouldRememberGraduation('practiced', true), false);
  assert.equal(shouldRememberGraduation('practiced', null), false);
  assert.equal(shouldRememberGraduation('first', false), false);
  assert.equal(shouldRememberGraduation('unknown', false), false);
  // 졸업 표시가 있으면 서버 기록이 「연습 중」 대본뿐이어도 기존 사용자다.
  assert.equal(firstTimeStateFrom({ ...base, scripts: [{ id: 's1', status: 'reading' }], graduated: true }), 'practiced');
});

test('첫 사용자라도 진행 중인 연습(끝내지 않은 대본, 노트 전 코칭 묶음)이 있으면 하단바를 보인다 — 연습 탭으로 돌아갈 길(PR #1780 리뷰)', () => {
  const none = { groups: [], scripts: [] };
  assert.equal(firstUserHasPracticeInProgress(none), false);
  // 나눈 대본(아직 끝내지 않은)
  assert.equal(firstUserHasPracticeInProgress({ ...none, scripts: [{ id: 's1', status: 'reading' }] }), true);
  assert.equal(firstUserHasPracticeInProgress({ ...none, scripts: [{ id: 's1', status: 'no_cast' }] }), true);
  // 노트 전에 나간 코칭 묶음 — 숨긴 묶음은 연습 탭에도 없으니 세지 않는다.
  assert.equal(firstUserHasPracticeInProgress({ ...none, groups: [{ hidden_at: null, practices: [{ note: null }] }] }), true);
  assert.equal(firstUserHasPracticeInProgress({ ...none, groups: [{ hidden_at: '2026-12-01T00:00:00Z', practices: [{ note: null }] }] }), false);
});

test('진행 중 여부는 한 곳에 두고 바뀌면 구독자에게 알린다', () => {
  assert.equal(getFirstUserInProgress(), false);
  let calls = 0;
  const off = subscribeFirstTimeState(() => {
    calls += 1;
  });
  setFirstUserInProgress(true);
  setFirstUserInProgress(true);
  assert.equal(getFirstUserInProgress(), true);
  assert.equal(calls, 1);
  setFirstUserInProgress(false);
  assert.equal(calls, 2);
  off();
});
