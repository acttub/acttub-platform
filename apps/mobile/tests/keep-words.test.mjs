import assert from 'node:assert/strict';
import test from 'node:test';
import { keepWords } from '../lib/text/keep-words.ts';

test('띄어쓰기와 줄바꿈은 두고 단어 안 글자 사이에만 이음표를 넣는다', () => {
  assert.equal(keepWords('다시 읽기'), '다\u2060시 읽\u2060기');
  assert.equal(keepWords('가\n나다'), '가\n나\u2060다');
  assert.equal(keepWords('').length, 0);
});
