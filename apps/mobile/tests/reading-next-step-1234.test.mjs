import assert from 'node:assert/strict';
import test from 'node:test';

import { coversWholeScript, notifyStateOf, pickNextStep } from '../lib/reading/next-step.ts';

// 지문 · 장면1(대사 2) · 장면2(대사 2)
const lines = [
  { type: 'direction', text: '옥상, 밤' },
  { type: 'dialogue', role: '태오', text: '가' },
  { type: 'dialogue', role: '지수', text: '나' },
  { type: 'dialogue', role: '태오', text: '다' },
  { type: 'dialogue', role: '지수', text: '라' },
];
const lineIds = ['l0', 'l1', 'l2', 'l3', 'l4'];
const scenes = [
  { no: 1, title: null, start_line_id: 'l1', end_line_id: 'l2' },
  { no: 2, title: '2막 1장', start_line_id: 'l3', end_line_id: 'l4' },
];
const t = (key, params) => (key === 'reading.rangeScene' ? `장면 ${params.n}` : key);
const pick = (over) => pickNextStep({ lines, lineIds, scenes, startIndex: 0, endIndex: 4, maskMode: 'none', t, ...over });

test('대본 전체를 읽었는지는 첫 대사부터 마지막 줄까지인가로 본다', () => {
  assert.equal(coversWholeScript(lines, 0, 4), true);
  assert.equal(coversWholeScript(lines, 1, 4), true, '앞 지문은 건너뛰어도 전체다');
  assert.equal(coversWholeScript(lines, 1, 2), false);
  assert.equal(coversWholeScript(lines, 3, 4), false);
});

test('일부 구간만 읽었고 뒤에 다른 장면이 있으면 그 장면부터 이어 읽기를 권한다', () => {
  const step = pick({ startIndex: 1, endIndex: 2 });
  assert.deepEqual(step, { kind: 'next_scene', titleKey: 'reading.nextStepSceneTitle', bodyKey: 'reading.nextStepSceneBody', scene: '2막 1장' });
});

test('이을 장면에 제목이 없으면 「장면 N」으로 부른다', () => {
  const step = pickNextStep({
    lines,
    lineIds,
    scenes: [scenes[0], { ...scenes[1], title: null }],
    startIndex: 1,
    endIndex: 2,
    maskMode: 'mine',
    t,
  });
  assert.equal(step.kind, 'next_scene', '가리고 읽었어도 이어 읽기가 먼저다');
  assert.equal(step.scene, '장면 2');
});

test('장면 중간에서 멈췄거나 장면 정보가 없으면 「읽던 곳 다음부터」로 떨어뜨린다', () => {
  const mid = pick({ startIndex: 3, endIndex: 3 });
  assert.equal(mid.kind, 'next_scene');
  assert.equal(mid.bodyKey, 'reading.nextStepContinueBody');
  assert.equal(mid.scene, null);

  const noScenes = pick({ scenes: [], startIndex: 1, endIndex: 2 });
  assert.equal(noScenes.bodyKey, 'reading.nextStepContinueBody');
  assert.equal(noScenes.scene, null);
});

test('뒤에 읽을 대사가 없으면 일부 구간이어도 가리기 규칙으로 간다', () => {
  assert.equal(pick({ startIndex: 3, endIndex: 4 }).kind, 'mask');
});

test('가리지 않고 읽었으면 내 대사 가리기, 이미 가렸으면 혼자 처음부터를 권한다', () => {
  assert.deepEqual(pick({ maskMode: 'none' }), { kind: 'mask', titleKey: 'reading.nextStepMaskTitle', bodyKey: 'reading.nextStepMaskBody', scene: null });
  assert.equal(pick({ maskMode: 'mine' }).kind, 'solo');
  assert.equal(pick({ maskMode: 'all' }).kind, 'solo');
  assert.equal(pick({ maskMode: 'all' }).titleKey, 'reading.nextStepSoloTitle');
});

test('알림 행: 회원이 아니거나 토큰을 올릴 수 없는 기기면 숨긴다', () => {
  const status = { granted: true, canAskAgain: true, eveningReminder: true };
  assert.equal(notifyStateOf({ member: false, status }), 'hidden');
  assert.equal(notifyStateOf({ member: true, status: null }), 'hidden');
});

test('알림 행: 권한과 저녁 리마인드 토글로 모양을 고른다', () => {
  const of = (granted, canAskAgain, eveningReminder) => notifyStateOf({ member: true, status: { granted, canAskAgain, eveningReminder } });
  assert.equal(of(false, true, true), 'ask');
  assert.equal(of(false, true, false), 'ask', '권한을 물을 수 있으면 토글이 꺼져 있어도 한 번에 켠다');
  assert.equal(of(false, false, true), 'denied');
  assert.equal(of(true, false, true), 'on');
  assert.equal(of(true, true, false), 'off_setting');
});
