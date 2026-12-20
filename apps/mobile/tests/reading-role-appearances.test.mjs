import assert from 'node:assert/strict';
import test from 'node:test';

import { LEAD_MAX, appearances, clampLead, extendStart, parseLead } from '../lib/reading/role-appearances.ts';

const d = (role, text = '…') => ({ type: 'dialogue', role, text });
const dir = (text) => ({ type: 'direction', text });
const scene = (text) => ({ type: 'scene', text });

const characters = [
  { id: 'c1', name: '민재' },
  { id: 'c2', name: '서연' },
  { id: 'c3', name: '태오' },
  { id: 'g1', name: '모두', member_ids: ['c1', 'c2'] },
];

const lines = [
  scene('1장'), // 0
  d('민재'), // 1
  dir('서연 등장.'), // 2
  d('서연'), // 3
  d('민재'), // 4
  d('서연'), // 5
  scene('2장'), // 6
  d('태오'), // 7
  d('서연'), // 8
  d('모두'), // 9
  d('태오'), // 10
  scene('3장'), // 11
  d('태오'), // 12
];
const scenes = [
  { no: 1, title: '1장', startIndex: 1, endIndex: 5 },
  { no: 2, title: null, startIndex: 7, endIndex: 10 },
  { no: 3, title: '3장', startIndex: 12, endIndex: 12 },
];

test('SOMA-1117 인물이 나오는 곳: 장면마다 그 인물의 첫 대사~마지막 대사, 대사가 없는 장면은 뺀다', () => {
  assert.deepEqual(appearances(lines, scenes, 'c2', characters), [
    { scene: scenes[0], startIndex: 3, endIndex: 5, count: 2 },
    // 함께 말하는 줄(모두)에 든 인물이면 그 줄도 그 인물의 대사로 센다(turnRoles 와 같다).
    { scene: scenes[1], startIndex: 8, endIndex: 9, count: 2 },
  ]);
  assert.deepEqual(appearances(lines, scenes, 'c3', characters), [
    { scene: scenes[1], startIndex: 7, endIndex: 10, count: 2 },
    { scene: scenes[2], startIndex: 12, endIndex: 12, count: 1 },
  ]);
});

test('SOMA-1117 인물이 나오는 곳: 장면 나눔이 없으면 대본 전체 한 묶음, 대사가 없거나 모르는 인물은 빈 목록', () => {
  assert.deepEqual(appearances(lines, [], 'c1', characters), [{ scene: null, startIndex: 1, endIndex: 9, count: 3 }]);
  assert.deepEqual(appearances(lines, scenes, 'nobody', characters), []);
  assert.deepEqual(appearances([dir('침묵')], [], 'c1', characters), []);
});

test('SOMA-1117 앞에서 N 대사 먼저: 대사만 세고(지문·장면은 세지 않음) 대본 처음을 넘지 않는다', () => {
  assert.equal(extendStart(lines, 8, 0), 8);
  assert.equal(extendStart(lines, 8, 1), 7);
  // 장면 머리(6)를 건너 앞 장면 대사까지 간다.
  assert.equal(extendStart(lines, 8, 2), 5);
  // 지문(2)은 세지 않는다.
  assert.equal(extendStart(lines, 4, 1), 3);
  assert.equal(extendStart(lines, 4, 2), 1);
  assert.equal(extendStart(lines, 4, 10), 1);
  assert.equal(extendStart(lines, 1, 3), 1);
});

test('SOMA-1117 앞에서 N 대사 먼저 칸: 0~10 정수만 받고, 떠날 때는 범위 안으로 당기며 숫자가 아니면 null', () => {
  assert.equal(parseLead('3'), 3);
  assert.equal(parseLead(' 0 '), 0);
  for (const bad of ['', '11', '-1', '1.5', 'abc']) assert.equal(parseLead(bad), null, bad);
  assert.equal(clampLead('40'), LEAD_MAX);
  assert.equal(clampLead('007'), 7);
  assert.equal(clampLead('x'), null);
  assert.equal(clampLead(''), null);
});
