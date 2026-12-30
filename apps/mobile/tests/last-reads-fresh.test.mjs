import assert from 'node:assert/strict';
import test from 'node:test';

import { FRESH_MS, createFreshGate, noteWrite, resetLastReads } from '../lib/last-reads.ts';

test('방금 받은 답은 30초 동안, 그사이 쓰기와 로그아웃이 없을 때만 새 것으로 친다', (t) => {
  t.mock.timers.enable({ apis: ['Date'], now: 1_000 });
  const gate = createFreshGate();
  const receive = () => gate.begin()();
  assert.equal(gate.isFresh(), false, '받은 적이 없다');

  receive();
  assert.equal(gate.isFresh(), true);
  t.mock.timers.tick(FRESH_MS);
  assert.equal(gate.isFresh(), false, '30초가 지났다');

  receive();
  noteWrite();
  assert.equal(gate.isFresh(), false, '앱이 서버를 바꿨다');

  receive();
  resetLastReads();
  assert.equal(gate.isFresh(), false, '계정이 바뀌었다');
});

test('받는 사이에 쓰기가 끝났으면 받은 답이 옛것일 수 있어 새 것으로 치지 않는다', () => {
  const gate = createFreshGate();
  const received = gate.begin();
  noteWrite();
  received();
  assert.equal(gate.isFresh(), false);
});
