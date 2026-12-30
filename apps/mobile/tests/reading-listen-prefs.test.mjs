import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';

import { installGlobalStorage } from './helpers/global-require-storage.mjs';

const state = installGlobalStorage();
const prefs = await import('../lib/reading/listen-prefs.ts');

beforeEach(() => {
  state.items.clear();
  state.broken = false;
});

const DEFAULTS = { advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: false };

test('듣기 설정(SOMA-952·954·1053): 남긴 것이 없으면 목소리로 넘기기·보통 속도·쉬는 시간 2초이고, 고른 값을 다시 읽는다', async () => {
  assert.deepEqual(await prefs.loadListenPrefs(), DEFAULTS);
  for (const advanceMode of ['timed', 'manual', 'voice']) {
    await prefs.saveListenPrefs({ advanceMode, rate: 1.2, pauseSec: 3 });
    assert.deepEqual(await prefs.loadListenPrefs(), { advanceMode, rate: 1.2, pauseSec: 3, directionVoice: false });
    // 앞 판으로 되돌려도 「정한 시간」만 예전 자동 넘김으로 읽히게 handsFree 를 같이 남긴다.
    assert.equal(JSON.parse(state.items.get(prefs.LISTEN_PREFS_KEY)).handsFree, advanceMode === 'timed');
  }
});

test('듣기 설정(SOMA-1053): 예전 판이 남긴 handsFree=true 는 정한 시간, false 는 목소리로 읽는다', async () => {
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ handsFree: true, rate: 1.5, pauseSec: 4 }));
  assert.deepEqual(await prefs.loadListenPrefs(), { advanceMode: 'timed', rate: 1.5, pauseSec: 4, directionVoice: false });
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ handsFree: false, rate: 1, pauseSec: 2 }));
  assert.deepEqual(await prefs.loadListenPrefs(), DEFAULTS);
  // 새 값이 있으면 그쪽을 믿는다.
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ advanceMode: 'manual', handsFree: true, rate: 1, pauseSec: 2 }));
  assert.equal((await prefs.loadListenPrefs()).advanceMode, 'manual');
});

test('듣기 설정: 모르는 속도·깨진 값·못 읽는 저장소는 기본값으로 돌아간다', async () => {
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ advanceMode: 'auto', handsFree: 'yes', rate: 3, pauseSec: 70 }));
  assert.deepEqual(await prefs.loadListenPrefs(), DEFAULTS);
  state.items.set(prefs.LISTEN_PREFS_KEY, '{');
  assert.deepEqual(await prefs.loadListenPrefs(), DEFAULTS);
  state.broken = true;
  assert.deepEqual(await prefs.loadListenPrefs(), DEFAULTS);
  await prefs.saveListenPrefs({ advanceMode: 'timed', rate: 1.5, pauseSec: 2 });
});

test('자동 넘김 쉬는 시간: 적은 글을 초로 읽고(소수 한 자리, 쉼표 허용), 0.5~30초 밖이나 숫자가 아니면 받지 않는다', () => {
  assert.equal(prefs.parsePause('2'), 2);
  assert.equal(prefs.parsePause(' 1.5 '), 1.5);
  assert.equal(prefs.parsePause('2,5'), 2.5);
  assert.equal(prefs.parsePause('1.25'), 1.3);
  assert.equal(prefs.parsePause('0.5'), 0.5);
  assert.equal(prefs.parsePause('30'), 30);
  for (const bad of ['', '0', '0.4', '31', 'abc', '1.2.3', '-1']) assert.equal(prefs.parsePause(bad), null, bad);
  assert.equal(prefs.pauseMsFor(3), 3000);
  assert.equal(prefs.pauseMsFor(1.5), 1500);
  assert.equal(prefs.pauseMsFor(99), 2000);
});

test('속도 칸 숫자: 정수는 소수점 없이', () => {
  assert.deepEqual(prefs.READING_RATES.map(prefs.rateLabel), ['0.8', '1', '1.2', '1.5']);
});

// ── SOMA-1290: 리딩 시작 화면의 한 줄 요약·쉬는 시간 맞추기 ─────────────────────────────────────
const fakeT = (key, p) =>
  ({
    'reading.directionVoiceSummary': '지문 읽기',
    'reading.advanceVoice': '목소리로 넘기기',
    'reading.advanceManual': '[다음]으로만 넘기기',
    'reading.advanceTimedSummary': `정한 시간 ${p?.sec}초`,
    'reading.rateValue': `${p?.rate}배`,
    'reading.maskSummaryOn': '가리기 켬',
    'reading.maskSummaryOff': '가리기 끔',
  })[key] ?? key;

test('SOMA-1290 요약: 배역을 나눠 읽으면 넘기기 · 속도 · 가리기 순으로 한 줄이다', () => {
  assert.equal(prefs.listenSummary({ scope: 'full', prefs: DEFAULTS, masked: false }, fakeT), '목소리로 넘기기 · 1배 · 가리기 끔');
  assert.equal(
    prefs.listenSummary({ scope: 'full', prefs: { advanceMode: 'manual', rate: 1.2, pauseSec: 2 }, masked: true }, fakeT),
    '[다음]으로만 넘기기 · 1.2배 · 가리기 켬',
  );
});

test('SOMA-1290 요약: 정한 시간 넘기기는 쉬는 초를 같이 보인다', () => {
  assert.equal(
    prefs.listenSummary({ scope: 'full', prefs: { advanceMode: 'timed', rate: 1, pauseSec: 2 }, masked: true }, fakeT),
    '정한 시간 2초 · 1배 · 가리기 켬',
  );
  assert.equal(
    prefs.listenSummary({ scope: 'full', prefs: { advanceMode: 'timed', rate: 0.8, pauseSec: 3.5 }, masked: false }, fakeT),
    '정한 시간 3.5초 · 0.8배 · 가리기 끔',
  );
});

test('SOMA-1290 요약: 전체 듣기는 속도만, 독백은 속도·가리기만 보인다', () => {
  const timed = { advanceMode: 'timed', rate: 1.5, pauseSec: 4 };
  assert.equal(prefs.listenSummary({ scope: 'listenAll', prefs: timed, masked: true }, fakeT), '1.5배');
  assert.equal(prefs.listenSummary({ scope: 'mono', prefs: timed, masked: true }, fakeT), '1.5배 · 가리기 켬');
});

test('SOMA-1290 쉬는 시간 맞추기: 숫자면 0.5~30초 안으로 당기고, 숫자가 아니면 null', () => {
  assert.equal(prefs.clampPause('3.5'), 3.5);
  assert.equal(prefs.clampPause('40'), 30);
  assert.equal(prefs.clampPause('0'), 0.5);
  assert.equal(prefs.clampPause('0.2'), 0.5);
  assert.equal(prefs.clampPause('30.04'), 30);
  assert.equal(prefs.clampPause(' 1,25 '), 1.3);
  assert.equal(prefs.clampPause(''), null);
  assert.equal(prefs.clampPause('abc'), null);
  assert.equal(prefs.clampPause('-3'), null);
});

test('SOMA-1117 지문 읽어 주기: 기본은 끔이고, 켠 값은 다시 읽히며 true 가 아닌 값은 끔으로 읽는다', async () => {
  assert.equal((await prefs.loadListenPrefs()).directionVoice, false);
  await prefs.saveListenPrefs({ advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: true });
  assert.deepEqual(await prefs.loadListenPrefs(), { ...DEFAULTS, directionVoice: true });
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: 'yes' }));
  assert.equal((await prefs.loadListenPrefs()).directionVoice, false);
  // 이 판 전에 남긴 값(directionVoice 없음)도 끔으로 읽는다.
  state.items.set(prefs.LISTEN_PREFS_KEY, JSON.stringify({ advanceMode: 'manual', rate: 1.2, pauseSec: 3 }));
  assert.deepEqual(await prefs.loadListenPrefs(), { advanceMode: 'manual', rate: 1.2, pauseSec: 3, directionVoice: false });
});

test('SOMA-1117 요약: 지문 읽어 주기는 켰을 때만 끝에 붙고, 독백 요약에는 붙지 않는다', () => {
  const on = { ...DEFAULTS, directionVoice: true };
  assert.equal(prefs.listenSummary({ scope: 'full', prefs: on, masked: false }, fakeT), '목소리로 넘기기 · 1배 · 가리기 끔 · 지문 읽기');
  assert.equal(prefs.listenSummary({ scope: 'listenAll', prefs: on, masked: false }, fakeT), '1배 · 지문 읽기');
  assert.equal(prefs.listenSummary({ scope: 'mono', prefs: on, masked: false }, fakeT), '1배 · 가리기 끔');
  assert.equal(prefs.listenSummary({ scope: 'full', prefs: DEFAULTS, masked: false }, fakeT), '목소리로 넘기기 · 1배 · 가리기 끔');
});
