import assert from 'node:assert/strict';
import test from 'node:test';

import { SAMPLE_SCRIPTS, dialogueCount } from '../lib/reading/sample.ts';

test('예시 대본 세 편의 모양', () => {
  assert.equal(SAMPLE_SCRIPTS.length, 3);
  const cafe = SAMPLE_SCRIPTS[1];
  assert.ok(dialogueCount(cafe) >= 12 && dialogueCount(cafe) <= 16);
  const minji = SAMPLE_SCRIPTS[2];
  assert.equal(dialogueCount(minji), 0);
  const body = minji.text.split('\n').slice(1).filter((l) => l.trim() && !l.trim().startsWith('('));
  assert.equal(body.join(' ').split(/(?<=[.?!])\s+/).length >= 6, true);
});
