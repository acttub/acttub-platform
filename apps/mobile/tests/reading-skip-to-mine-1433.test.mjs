import assert from 'node:assert/strict';
import test from 'node:test';

import { advance, canSkipToMine, createRun, nextMineIndex, pause, progressOf, resumeRun, setAiMine, skipToMine } from '../lib/reading/session-run.ts';

const D = (role, text) => ({ type: 'dialogue', role, text });
const N = (text) => ({ type: 'direction', text });
const S = (text) => ({ type: 'scene', text });
// 0 태오 · 1 지문 · 2 태오 · 3 서연 · 4 장면 · 5 윤서(내 줄) · 6 태오 · 7 「윤서, 태오」(함께 말하는 줄) · 8 태오
const LINES = [D('태오', '0'), N('(불이 꺼진다)'), D('태오', '2'), D('서연', '3'), S('#2 밤'), D('윤서', '5'), D('태오', '6'), D('윤서, 태오', '7'), D('태오', '8')];
const IDS = LINES.map((_, i) => `l${i}`);
const MY_ROLES = ['윤서', '윤서, 태오'];
const run = (over = {}) => createRun({ lines: LINES, lineIds: IDS, myRoles: MY_ROLES, startIndex: 0, endIndex: 8, ...over });

test('상대 줄에서 사이의 상대 대사·지문을 건너뛰고 다음 내 대사로 간다(SOMA-1433)', () => {
  const r = run();
  assert.equal(r.status, 'partner');
  assert.equal(nextMineIndex(r), 5);
  assert.equal(canSkipToMine(r), true);
  const skipped = skipToMine(r);
  assert.equal(skipped.index, 5);
  assert.equal(skipped.status, 'mine');
  // 건너뛴 대사는 [다음]으로 넘긴 것처럼 지난 대사로 센다.
  assert.equal(progressOf(skipped).done, 3);
});

test('내 배역이 든 함께 말하는 줄도 내 대사로 친다', () => {
  const atPartner = advance(skipToMine(run()));
  assert.equal(atPartner.index, 6);
  assert.equal(nextMineIndex(atPartner), 7);
  const shared = skipToMine(atPartner);
  assert.equal(shared.index, 7);
  assert.equal(shared.status, 'mine');
});

test('뒤에 내 대사가 없으면 -1 이고 건너뛰지 않는다', () => {
  const last = advance(skipToMine(advance(skipToMine(run()))));
  assert.equal(last.index, 8);
  assert.equal(nextMineIndex(last), -1);
  assert.equal(canSkipToMine(last), false);
  assert.equal(skipToMine(last), last);
  // 고른 구간 끝 뒤의 내 대사는 세지 않는다.
  const short = run({ endIndex: 4 });
  assert.equal(short.status, 'partner');
  assert.equal(nextMineIndex(short), -1);
  assert.equal(canSkipToMine(short), false);
});

test('내 차례·멈춤·끝난 실행에서는 받지 않는다', () => {
  const mine = skipToMine(run());
  assert.equal(canSkipToMine(mine), false);
  assert.equal(skipToMine(mine), mine);
  const paused = pause(run());
  assert.equal(canSkipToMine(paused), false);
  assert.equal(skipToMine(paused), paused);
  const done = { ...run(), status: 'done', index: 9 };
  assert.equal(nextMineIndex(done), -1);
  assert.equal(skipToMine(done), done);
});

test('「내 대사 AI로」를 켰어도 다음 내 대사로 가고, 그 줄은 앱이 읽는다. 앱이 내 줄을 읽는 중에는 두지 않는다', () => {
  const on = setAiMine(run(), true);
  const skipped = skipToMine(on);
  assert.equal(skipped.index, 5);
  assert.equal(skipped.status, 'partner');
  assert.equal(canSkipToMine(skipped), false);
});

test('이어하기의 앞 상대 대사를 지나가면 저장을 막던 leadIn 을 푼다', () => {
  const resumed = resumeRun(run(), 'l5');
  assert.equal(resumed.index, 3);
  assert.equal(resumed.leadInUntil, 5);
  const skipped = skipToMine(resumed);
  assert.equal(skipped.index, 5);
  assert.equal(skipped.leadInUntil, null);
});
