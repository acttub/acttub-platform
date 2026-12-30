import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const read = (p) => readFileSync(new URL(`../${p}`, import.meta.url), 'utf8');

test('연습 탭 리딩은 큰 제목 머리(공통 부품)와 예시 대본 줄을 둔다', () => {
  const reading = read('components/practice/reading-pane.tsx');
  assert.match(reading, /<NavHeader\s+large/);
  assert.match(reading, /reading\.entrySample/);
  assert.match(reading, /router\.push\('\/reading\/sample'\)/);
});
