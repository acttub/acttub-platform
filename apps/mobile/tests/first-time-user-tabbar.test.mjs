import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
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

const read = (rel) => readFileSync(new URL(`../${rel}`, import.meta.url), 'utf8');

const base = { loaded: true, groupsFailed: false, groups: [], scripts: [], practicedDays: 0 };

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
  // 묶음을 못 받아도 끝낸 대본·연습한 날이 보이면 첫 사용자가 아니다.
  assert.equal(firstTimeStateFrom({ ...base, groupsFailed: true, scripts: [{ id: 's1', status: 'completed' }] }), 'practiced');
});

test('기록을 아직 다 못 받았거나 묶음을 못 받았으면 모른다 — 함부로 첫 사용자로 보지 않는다', () => {
  assert.equal(firstTimeStateFrom({ ...base, loaded: false }), 'unknown');
  assert.equal(firstTimeStateFrom({ ...base, groupsFailed: true }), 'unknown');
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

test('홈이 첫 사용자를 한 판단으로 정해 적는다', () => {
  const records = read('app/(tabs)/index.tsx');
  assert.match(records, /const firstTime = firstTimeStateFrom\(/);
  assert.match(records, /setFirstTimeState\(firstTime\)/);
});

test('첫 사용자 판단은 isFirstUser 를 그대로 쓴다', () => {
  assert.match(read('lib/practice/first-time.ts'), /isFirstUser\(/);
});

test('첫 사용자는 코칭·대본 첫 화면에서도 설정으로 갈 수 있다 — 로그아웃·탈퇴가 막히면 안 된다', () => {
  // 연습 탭은 한 페이지(components/practice/reading-pane)라 머리의 설정 길도 한 곳이다 — 코칭 구역은 머리를 갖지 않는다.
  const reading = read('components/practice/reading-pane.tsx');
  assert.match(reading, /phLabel="reading_first_settings"/);
  assert.match(reading, /router\.push\('\/settings'\)/);
});

test('대본 목록·리딩 회차·참여작을 못 받았으면 첫 사용자로 보지 않는다(11/2)', () => {
  assert.equal(firstTimeStateFrom({ ...base, recordsFailed: true }), 'unknown');
  // 받은 것만으로도 끝낸 연습이 보이면 그대로 기존 사용자다.
  assert.equal(firstTimeStateFrom({ ...base, recordsFailed: true, practicedDays: 2 }), 'practiced');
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

test('홈은 첫 사용자 판정을 기기에 남기고, 오래전에 읽은 대본과 못 받은 목록도 따진다(11/2)', () => {
  const src = read('app/(tabs)/index.tsx');
  assert.match(src, /shouldRememberGraduation\(firstTime, graduated\)/);
  assert.match(src, /olderPracticedScripts\(scriptList\)/);
  assert.match(src, /setRecordsFailed\(readFailed\)/);
  assert.match(src, /recordsFailed,\n\s+groups,/);
});

test('첫 사용자라도 진행 중인 연습(나누는 중·나눈 대본, 노트 전 코칭 묶음)이 있으면 하단바를 보인다 — 연습 탭으로 돌아갈 길(PR #1780 리뷰)', () => {
  const none = { groups: [], scripts: [], splitJobs: 0 };
  assert.equal(firstUserHasPracticeInProgress(none), false);
  // 나누는 중인 대본(기기 나누기 작업 기록)
  assert.equal(firstUserHasPracticeInProgress({ ...none, splitJobs: 1 }), true);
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

test('홈이 나누기 작업 기록까지 읽어 진행 중 여부를 적는다', () => {
  const src = read('app/(tabs)/index.tsx');
  assert.match(src, /readSplitJobs\(\)/);
  assert.match(src, /setFirstUserInProgress\(/);
  assert.match(src, /firstUserHasPracticeInProgress\(/);
});
