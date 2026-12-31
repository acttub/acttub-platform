import assert from 'node:assert/strict';
import test from 'node:test';

import { categoryKey } from '../lib/auditions.ts';

// 날짜·분야·검색·필터 계산은 packages/shared/tests/auditions.test.mjs 가 본다.
test('auditions: categoryKey — 모르는 분야는 other', () => {
  assert.equal(categoryKey('web_drama'), 'web_drama');
  assert.equal(categoryKey('podcast'), 'other');
});
