import assert from 'node:assert/strict';
import test from 'node:test';

import { monologueChunks } from '../lib/reading/monologue.ts';

// SOMA-934 — 독백은 구간 대사를 10줄씩 말풍선으로 끊고, 10줄을 다 읽으면 다음 말풍선으로 넘어간다.
const d = (n) => ({ id: `d${n}`, type: 'dialogue', role: '하윤', text: `대사 ${n}` });
const dir = (n) => ({ id: `x${n}`, type: 'direction', text: `지문 ${n}` });

test('대사 10줄마다 말풍선을 끊고, 남은 줄은 마지막 말풍선에 담는다', () => {
  const lines = Array.from({ length: 25 }, (_, i) => d(i + 1));
  assert.deepEqual(monologueChunks(lines, 0, 24), [
    { start: 0, end: 9 },
    { start: 10, end: 19 },
    { start: 20, end: 24 },
  ]);
});

test('지문은 다음 대사가 든 말풍선에 붙고, 맨 끝 지문은 마지막 말풍선에 남는다', () => {
  // 지문, 대사 1~10, 지문, 대사 11, 지문
  const lines = [dir(0), ...Array.from({ length: 10 }, (_, i) => d(i + 1)), dir(1), d(11), dir(2)];
  assert.deepEqual(monologueChunks(lines, 0, lines.length - 1), [
    { start: 0, end: 10 },
    { start: 11, end: 13 },
  ]);
});

test('구간 안만 나누고, 10줄 이하면 말풍선 하나다', () => {
  const lines = Array.from({ length: 30 }, (_, i) => d(i + 1));
  assert.deepEqual(monologueChunks(lines, 5, 12), [{ start: 5, end: 12 }]);
  assert.deepEqual(monologueChunks(lines, 0, 9), [{ start: 0, end: 9 }]);
});

test('일반 대본 — 같은 배역이 연달아 말하는 줄은 한 말풍선으로 묶되, 10줄을 넘으면 10줄씩 끊는다', async () => {
  const { lineGroups } = await import('../lib/reading/line-groups.ts');
  const lines = [...Array.from({ length: 11 }, () => d(0)), { id: 'u', type: 'dialogue', role: '우영', text: '안녕' }, ...Array.from({ length: 10 }, () => d(0))];
  assert.deepEqual(lineGroups(lines, { monologue: false }), [
    { start: 0, end: 9 },
    { start: 10, end: 10 },
    { start: 11, end: 11 },
    { start: 12, end: 21 },
  ]);
});
