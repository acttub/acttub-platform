import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { diffWords } from '../lib/reading/word-diff.ts';

const marked = (target, said) => diffWords(target, said).filter((w) => w.differs).map((w) => w.text);

// 서버 WordDiffTest 가 같은 파일을 읽는다 — 리딩 중 표시(앱)와 완료 화면 표시(서버)가 갈리지 않게.
const cases = JSON.parse(readFileSync(new URL('../../api/src/test/resources/reading/word-diff-cases.json', import.meta.url), 'utf8'));
for (const { name, target, said, differs } of cases) {
  test(`reading.session(SOMA-785): 서버와 같은 예 — ${name}`, () => {
    assert.deepEqual(marked(target, said), differs);
  });
}

test('reading.session(SOMA-785): 원문 어절을 순서대로 모두 돌려준다', () => {
  assert.deepEqual(diffWords('  오늘   왔구나. ', '오늘'), [
    { text: '오늘', differs: false },
    { text: '왔구나.', differs: true },
  ]);
});

test('reading.session(SOMA-785): 너무 긴 글은 표시 없이 어절만 돌려준다', () => {
  const long = '가'.repeat(1001);
  assert.deepEqual(diffWords(long, '나'), [{ text: long, differs: false }]);
});
