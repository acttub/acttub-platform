import assert from 'node:assert/strict';
import test from 'node:test';

import { aheadWindow, partnerLines } from '../lib/reading/tts/ahead-window.ts';

const lines = Array.from({ length: 40 }, (_, i) => `줄${i + 1}`);

const dialogue = (text, role = '상대') => ({ type: 'dialogue', role, text });
const runOf = (lines) => ({ lines, startIndex: 0, endIndex: lines.length - 1, index: 0, myRoles: ['나'] });

function aheadTexts(texts, cloud) {
  const run = runOf(texts.map((text) => dialogue(text)));
  return aheadWindow(run, cloud).map((i) => run.lines[i].text);
}

test('고품질 목소리는 지금 줄부터 5줄, 폰 안의 앱 목소리는 10줄만 미리 만든다(SOMA-1000)', () => {
  assert.deepEqual(aheadTexts(lines, true), ['줄1', '줄2', '줄3', '줄4', '줄5']);
  assert.deepEqual(aheadTexts(lines, false), lines.slice(0, 10));
  assert.deepEqual(aheadTexts(lines.slice(0, 3), true), ['줄1', '줄2', '줄3']);
  assert.deepEqual(aheadTexts([], false), []);
});

test('지금부터 지문과 내 대사는 빼고, 내 대사 AI를 켰을 때만 내 줄도 미리 만든다', () => {
  const script = [dialogue('밖'), dialogue('앞'), { type: 'direction' }, dialogue('내 줄', '나'), dialogue('뒤'), dialogue('밖')];
  const run = { ...runOf(script), startIndex: 1, endIndex: 4, index: 2 };
  assert.deepEqual(partnerLines(run), [1, 4]);
  assert.deepEqual(aheadWindow(run, true), [4]);
  assert.deepEqual(aheadWindow({ ...run, aiMine: true }, true), [3, 4]);
});

test('상대역 유무와 미리 만들 줄은 필요한 개수를 찾으면 대본의 나머지를 읽지 않는다', () => {
  const run = runOf(lines.map((text) => dialogue(text)));
  function limit(n) {
    Object.defineProperty(run.lines, n, { get() { assert.fail(n + '줄을 넘겨 읽었다'); } });
  }
  limit(10);
  assert.equal(aheadWindow(run, false).length, 10);
  limit(5);
  assert.equal(aheadWindow(run, true).length, 5);
  limit(1);
  assert.deepEqual(partnerLines(run, { limit: 1 }), [0]);
});
