import assert from 'node:assert/strict';
import test from 'node:test';

import { aheadWindow } from '../lib/reading/tts/ahead-window.ts';

const lines = Array.from({ length: 40 }, (_, i) => `줄${i + 1}`);

test('고품질 목소리는 지금 줄부터 5줄, 폰 안의 앱 목소리는 10줄만 미리 만든다(SOMA-1000)', () => {
  assert.deepEqual(aheadWindow(lines, true), ['줄1', '줄2', '줄3', '줄4', '줄5']);
  assert.deepEqual(aheadWindow(lines, false), lines.slice(0, 10));
  assert.deepEqual(aheadWindow(lines.slice(0, 3), true), ['줄1', '줄2', '줄3']);
  assert.deepEqual(aheadWindow([], false), []);
});
