import assert from 'node:assert/strict';
import test from 'node:test';

import { recommendedVoice, shownVoices, switchGender, voiceChoice } from '../lib/reading/voices.ts';

const ch = (id, gender, voice_preset, voice) => ({ id, name: id, order: 0, gender, voice_preset, voice, dialogue_count: 1 });
const PAIR = [ch('seoyeon', 'f', null, 'F1'), ch('junho', 'm', null, 'M1')];

test('reading.cast: 남녀를 바꾸면 그 성별의 추천 목소리가 골라진다(10-27)', () => {
  assert.deepEqual(switchGender(PAIR, {}, 'junho'), { junho: 'F2' }, '서연이 쓰는 F1을 건너뛴 여자 자리 2');
  assert.deepEqual(switchGender(PAIR, {}, 'seoyeon'), { seoyeon: 'M2' }, '준호가 쓰는 M1을 건너뛴 남자 자리 2');
});

test('reading.cast: 원래 성별로 되돌리면 자동 목소리(null)로 돌아간다', () => {
  assert.deepEqual(switchGender(PAIR, { junho: 'F2' }, 'junho'), { junho: null });
});

test('reading.cast: 남녀를 바꿔도 다른 배역이 듣던 목소리는 그대로다 — 밀릴 배역은 지금 목소리로 고정한다', () => {
  const two = [ch('a', 'f', null, 'F1'), ch('b', 'f', null, 'F2')];
  const patch = switchGender(two, {}, 'a');
  assert.deepEqual(patch, { a: 'M1', b: 'F2' });
  assert.deepEqual(shownVoices(two, patch), { a: 'M1', b: 'F2' });
});

test('reading.cast: 추천은 다른 배역이 지금 보이는 자리를 건너뛰고, 다 쓰였으면 자리 1이다', () => {
  const fixed = [ch('seoyeon', 'f', 'F1', 'F1'), ch('junho', 'm', null, 'M1')];
  assert.equal(recommendedVoice(fixed, {}, 'junho', 'f'), 'F2');
  assert.equal(recommendedVoice(fixed, { seoyeon: 'F2' }, 'junho', 'f'), 'F1');
  const full = ['F1', 'F2', 'F3', 'F4', 'F5'].map((v, i) => ch(`w${i}`, 'f', v, v));
  assert.equal(recommendedVoice([...full, ch('x', 'm', null, 'M1')], {}, 'x', 'f'), 'F1');
});

test('reading.cast: 메뉴에서 자동과 같은 목소리를 고르면 자동으로 둔다', () => {
  assert.deepEqual(voiceChoice(PAIR, {}, 'seoyeon', 'F1'), { seoyeon: null });
  assert.deepEqual(voiceChoice(PAIR, {}, 'seoyeon', 'F2'), { seoyeon: 'F2' });
});
