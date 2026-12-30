import assert from 'node:assert/strict';
import test from 'node:test';

import { translate } from '../lib/i18n.ts';
import { sceneLabelAt } from '../lib/reading/scenes.ts';
import { turnChip } from '../lib/reading/turn-chip.ts';

const IDS = ['l0', 'l1', 'l2', 'l3'];
const base = { hold: null, paused: false, interrupted: false, myTurn: true, textOnly: false, turnDone: false, turnNote: null, listening: false };

test('차례 칩은 화면과 같은 순서로 정한다 — 시작 전 · 멈춤 · 상대 · 다 말함 · 시트 · 3분 · 듣는 중 · 마이크', () => {
  assert.equal(turnChip({ ...base, hold: 'tip', paused: true }).label, '시작 전');
  assert.deepEqual(turnChip({ ...base, paused: true }), { icon: 'pause', label: '일시정지' });
  assert.deepEqual(turnChip({ ...base, paused: true, interrupted: true }), { icon: 'pause', label: '멈춤' });
  assert.equal(turnChip({ ...base, myTurn: false }).label, '읽는 중');
  assert.equal(turnChip({ ...base, myTurn: false, textOnly: true }).label, '글로 보기');
  assert.equal(turnChip({ ...base, turnDone: true }).label, '다 말했어요');
  assert.equal(turnChip({ ...base, turnDone: true, turnNote: 'limit' }).label, '녹음 3분 끝');
  assert.equal(turnChip({ ...base, hold: 'mask_sheet' }).label, '넘김 멈춤');
  assert.deepEqual(turnChip({ ...base, listening: true }), { icon: 'bars', label: '듣는 중' });
  assert.deepEqual(turnChip(base), { icon: 'mic', label: '마이크 켜는 중' });
});

test('장면 이름은 지금 줄이 든 장면 제목, 제목이 없으면 「장면 N」, 장면 밖이면 대본 제목', () => {
  const scenes = [
    { no: 1, title: '옥상 장면', start_line_id: 'l0', end_line_id: 'l1' },
    { no: 2, title: null, start_line_id: 'l2', end_line_id: 'l2' },
  ];
  assert.equal(sceneLabelAt({ title: '봄날', scenes, lineIds: IDS, index: 1 }, translate), '옥상 장면');
  assert.equal(sceneLabelAt({ title: '봄날', scenes, lineIds: IDS, index: 2 }, translate), '장면 2');
  assert.equal(sceneLabelAt({ title: '봄날', scenes, lineIds: IDS, index: 3 }, translate), '봄날');
});

test('핸즈프리(SOMA-954): 내 차례에는 마이크 대신 「속으로 말해 보세요」, 멈춤·상대 차례는 그대로', () => {
  const base = { hold: null, paused: false, interrupted: false, myTurn: true, textOnly: false, turnDone: false, turnNote: null, listening: false, handsFree: true };
  assert.equal(turnChip(base).icon, 'clock');
  assert.equal(turnChip({ ...base, paused: true }).icon, 'pause');
  assert.equal(turnChip({ ...base, myTurn: false }).icon, 'volume-2');
});

test('독백은 시작 전·멈춤·녹음 중·마이크 여는 중을 구분한다', () => {
  const mono = { ...base, monologue: true, listening: true };
  assert.deepEqual(turnChip({ ...mono, hold: 'tip' }), { icon: 'mic', label: '시작 전' });
  assert.deepEqual(turnChip({ ...mono, paused: true, hold: 'tip' }), { icon: 'pause', label: '시작 전' });
  assert.deepEqual(turnChip({ ...mono, paused: true, interrupted: true }), { icon: 'pause', label: '일시정지' });
  assert.deepEqual(turnChip({ ...mono, hold: 'mask_sheet' }), { icon: 'bars', label: '계속 녹음 중' });
  assert.deepEqual(turnChip({ ...mono, listening: false }), { icon: 'mic', label: '마이크 켜는 중' });
});
