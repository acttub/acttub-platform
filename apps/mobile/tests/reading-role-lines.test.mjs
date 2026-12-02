import assert from 'node:assert/strict';
import test from 'node:test';

import { roleLineIndexes } from '../lib/reading/role-lines.ts';

const D = (role, text) => ({ type: 'dialogue', role, text });
const X = (text) => ({ type: 'direction', text });

const LINES = [D('철수', '야'), X('(철수 퇴장)'), D('영희', '싫어'), D('철수', '왜'), D('철수, 영희', '같이')];

test('배역 이름이 같은 대사 줄만 대본 순서대로 고른다', () => {
  assert.deepEqual(roleLineIndexes(LINES, '철수'), [0, 3]);
  assert.deepEqual(roleLineIndexes(LINES, '영희'), [2]);
});

test('지문은 배역 이름과 상관없이 빼고, 대사가 없으면 빈 목록이다', () => {
  assert.deepEqual(roleLineIndexes([X('철수')], '철수'), []);
  assert.deepEqual(roleLineIndexes(LINES, '민재'), []);
});

test('묶음 배역은 그 이름 그대로만 맞는다', () => {
  assert.deepEqual(roleLineIndexes(LINES, '철수, 영희'), [4]);
});
