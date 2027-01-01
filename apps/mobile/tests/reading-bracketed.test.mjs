import assert from 'node:assert/strict';
import test from 'node:test';

import { replaceBracketed } from '../lib/reading/bracketed.ts';
import { guessLanguage } from '../lib/reading/line-language.ts';
import { similarity } from '../lib/reading/monologue.ts';
import { speakableText } from '../lib/reading/tts/speakable.ts';

const OWN_CLOSER = { '(': ')', '[': ']' };

test('괄호 묶음은 여는 괄호부터 첫 닫는 괄호까지다 — 종류가 달라도, 안에 여는 괄호가 또 있어도 하나다. 짝이 없으면 그대로 둔다', () => {
  assert.equal(replaceBracketed('(가(나) 다) 라', '_'), '_ 다) 라');
  assert.equal(replaceBracketed('[가）나', '_'), '_나');
  assert.equal(replaceBracketed('()가', '_'), '_가');
  assert.equal(replaceBracketed('가) 나 (다', '_'), '가) 나 (다');
  assert.equal(replaceBracketed('', '_'), '');
});

test('닫는 글자를 적어 부르면 여는 괄호는 제 짝으로만 닫힌다 — 적지 않은 괄호와 짝이 없는 괄호는 그대로 둔다', () => {
  assert.equal(replaceBracketed('(가] 나) 다 [라', '_', OWN_CLOSER), '_ 다 [라');
  assert.equal(replaceBracketed('[가 (나) 다', '_', OWN_CLOSER), '[가 _ 다');
  assert.equal(replaceBracketed('（가） (나)', '_', OWN_CLOSER), '（가） _');
});

test('무작위 글에서 같은 뜻의 정규식과 한 글자도 다르지 않다', () => {
  const letters = '()[]（）【】가나 a\n"$\\';
  let seed = 1449;
  const pick = (below) => {
    seed = Math.imul(seed ^ (seed >>> 15), 0x2c1b3c6d) + 0x6d2b79f5;
    return (seed >>> 8) % below;
  };
  for (let round = 0; round < 20_000; round += 1) {
    const text = Array.from({ length: pick(40) }, () => letters[pick(letters.length)]).join('');
    for (const by of [' ', '']) {
      assert.equal(replaceBracketed(text, by), text.replace(/[(（[【][^)）\]】]*[)）\]】]/g, by), text);
      assert.equal(replaceBracketed(text, by, OWN_CLOSER), text.replace(/\([^)]*\)|\[[^\]]*\]/g, by), text);
    }
  }
});

test('시간은 글 길이에 비례한다', () => {
  for (const unit of ['(', '(가', ')(', '()']) {
    const text = unit.repeat(200_000);
    for (const read of [speakableText, guessLanguage, (said) => similarity(said, '')]) {
      const started = performance.now();
      read(text);
      const took = performance.now() - started;
      assert.ok(took < 3_000, `${unit} 를 되풀이한 글이 ${Math.round(took)}ms 걸렸다`);
    }
  }
});
