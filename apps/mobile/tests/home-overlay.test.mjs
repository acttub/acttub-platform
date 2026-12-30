import assert from 'node:assert/strict';
import test from 'node:test';

import { nextHomeOverlay } from '../lib/home-overlay.ts';

const base = { ready: true, celebrating: false, streakChecked: true, guide: 'seen', guideAllowed: true };
const next = (over) => nextHomeOverlay({ ...base, ...over });

test('재동의 창이 닫히기 전에는 아무것도 띄우지 않는다', () => {
  assert.equal(next({ ready: false, celebrating: true, guide: 'open' }), null);
  assert.equal(next({ ready: false }), null);
});

test('불꽃 축하가 가장 먼저이고, 축하하는 동안 안내와 포스터는 기다린다', () => {
  assert.equal(next({ celebrating: true, guide: 'open' }), 'streak');
  assert.equal(next({ celebrating: true }), 'streak');
});

test('첫 연습 안내는 축하할지 따져 본 뒤에, 띄워도 되는 사람에게만 뜬다', () => {
  assert.equal(next({ guide: 'open' }), 'guide');
  assert.equal(next({ guide: 'open', streakChecked: false }), null);
  assert.equal(next({ guide: 'open', guideAllowed: false }), null);
});

test('포스터는 안내를 전에 본 방문에만 뜬다 — 확인하기 전이거나 이번에 막 봤으면 다음으로 미룬다', () => {
  assert.equal(next({ guide: 'seen' }), 'poster');
  assert.equal(next({ guide: 'unknown' }), null);
  assert.equal(next({ guide: 'shown' }), null);
});
