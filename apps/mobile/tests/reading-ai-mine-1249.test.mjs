import assert from 'node:assert/strict';
import test from 'node:test';

import { advance, aiReadsCurrent, createRun, pause, resume, setAiMine } from '../lib/reading/session-run.ts';

const D = (role, text) => ({ type: 'dialogue', role, text });
const LINES = [D('윤서', '1'), D('태오', '2'), D('윤서', '3'), D('태오', '4'), D('윤서', '5')];
const IDS = LINES.map((_, i) => `l${i}`);
const run = () => createRun({ lines: LINES, lineIds: IDS, myRoles: ['윤서'], startIndex: 0, endIndex: 4 });

test('켜면 지금 내 차례도 바로 앱이 읽는 차례가 되고, 다음 내 대사도 앱이 읽는다(SOMA-1249)', () => {
  const on = setAiMine(run(), true);
  assert.equal(on.index, 0);
  assert.equal(on.status, 'partner');
  assert.equal(aiReadsCurrent(on), true);
  const partner = advance(on);
  assert.equal(partner.status, 'partner');
  assert.equal(aiReadsCurrent(partner), false);
  const mine = advance(partner);
  assert.equal(mine.index, 2);
  assert.equal(mine.status, 'partner');
  assert.equal(aiReadsCurrent(mine), true);
});

test('끄면 지금 읽는 줄은 그대로 두고 다음 내 대사부터 내가 읽는다(SOMA-1249)', () => {
  const reading = setAiMine(run(), true);
  const off = setAiMine(reading, false);
  assert.equal(off.index, 0);
  assert.equal(off.status, 'partner');
  const next = advance(advance(off));
  assert.equal(next.index, 2);
  assert.equal(next.status, 'mine');
});

test('내 차례를 닫는 중(keepTurn)에 켜면 그 줄은 그대로 마무리하고 다음 내 대사부터 앱이 읽는다', () => {
  const on = setAiMine(run(), true, { keepTurn: true });
  assert.equal(on.status, 'mine');
  assert.equal(advance(advance(on)).status, 'partner');
});

test('멈춘 동안 바꾸면 이어서가 그 줄의 차례를 새로 정한다', () => {
  const paused = pause(run());
  assert.equal(resume(setAiMine(paused, true)).status, 'partner');
  const pausedOn = pause(setAiMine(run(), true));
  assert.equal(resume(setAiMine(pausedOn, false)).status, 'mine');
});

test('같은 값으로 바꾸거나 끝난 실행은 그대로 둔다', () => {
  const r = run();
  assert.equal(setAiMine(r, false), r);
  const done = { ...r, status: 'done' };
  assert.equal(setAiMine(done, true), done);
});
