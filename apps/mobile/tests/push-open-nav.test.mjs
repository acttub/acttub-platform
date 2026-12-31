import assert from 'node:assert/strict';
import { test } from 'node:test';

import { openPushTarget } from '../lib/push-open-nav.ts';

function fakeRouter() {
  const calls = [];
  return { calls, push: (h) => calls.push(['push', h]), dismissTo: (h) => calls.push(['dismissTo', h]) };
}

test('알림 화면은 홈 위에 올린다 — 뒤로가기가 앱을 닫지 않는다(11/2 폰 QA)', () => {
  const r = fakeRouter();
  openPushTarget(r, '/reminder-open?kind=script_ready&id=x');
  assert.deepEqual(r.calls, [['dismissTo', '/(tabs)'], ['push', '/reminder-open?kind=script_ready&id=x']]);
});

test('대상이 탭이면 그 탭으로만 간다', () => {
  for (const tab of ['/(tabs)', '/practice?mode=reading', '/practice?mode=coaching']) {
    const r = fakeRouter();
    openPushTarget(r, tab);
    assert.deepEqual(r.calls, [['dismissTo', tab]]);
  }
});
