import assert from 'node:assert/strict';
import test from 'node:test';

import {
  MEMORY_VALUE_MAX,
  memoryFields,
  memoryValueTooLong,
} from '../lib/practice/memory.ts';
import { translate } from '../lib/i18n.ts';

test('practice.memory: 코치가 쓰는 다섯 칸을 보이고, 옛 말투 칸은 값이 있을 때만 뒤에 붙는다', () => {
  const current = ['goal', 'blockage', 'wants', 'habits', 'avoid'];
  assert.deepEqual(memoryFields([]), current);
  assert.deepEqual(memoryFields(['goal', 'habits']), current);
  assert.deepEqual(memoryFields(['speech_actual']), [...current, 'speech_actual']);
  // 성별·나이와 말투(tone)는 서버가 잘못 내려보내도 칸으로 보이지 않는다.
  assert.deepEqual(memoryFields(['gender', 'age', 'tone']), current);
  // 성별·나이 자리에는 프로필 안내가 대신 선다.
  assert.match(translate('memory.profileNotice'), /프로필|profile/i);
});

test('practice.memory: 1,000자는 저장하고 1,001자는 화면이 먼저 막는다', () => {
  assert.equal(MEMORY_VALUE_MAX, 1_000);
  assert.equal(memoryValueTooLong('가'.repeat(1_000)), false);
  assert.equal(memoryValueTooLong('가'.repeat(1_001)), true);
});
