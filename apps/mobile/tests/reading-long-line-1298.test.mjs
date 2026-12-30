import assert from 'node:assert/strict';
import test from 'node:test';

import { DEFAULT_APP_CONFIG, setAppConfig } from '../lib/app-config.ts';
import {
  LONG_LINE_RATIO,
  isLongLine,
  liveSentence,
  longCardHeight,
  nextSentence,
  sentenceOverflows,
  splitSentences,
  turnSentences,
  windowStart,
} from '../lib/reading/long-line.ts';

// SOMA-1298 — 카드가 대사 영역 높이의 60%를 넘으면 「긴 대사」다. 글자 수가 아니라 잰 높이로 본다.

test('긴 대사는 카드 높이가 대사 영역의 60%를 넘을 때다', () => {
  assert.equal(LONG_LINE_RATIO, 0.6);
  assert.equal(isLongLine(300, 500), false); // 딱 60%는 아니다
  assert.equal(isLongLine(301, 500), true);
  assert.equal(isLongLine(120, 500), false);
});

test('대사 영역을 아직 재지 못했으면(0) 긴 대사로 보지 않는다', () => {
  assert.equal(isLongLine(900, 0), false);
  assert.equal(isLongLine(0, 500), false);
});

test('긴 대사 카드 높이는 대사 영역의 60%로 늘 같다', () => {
  assert.equal(longCardHeight(500), 300);
  assert.equal(longCardHeight(501), 301);
});

test('문장은 마침표·물음표·느낌표·말줄임 뒤 띄어쓰기에서 나누고 부호는 문장에 남긴다', () => {
  assert.deepEqual(splitSentences('너 그거 알아? 나 그날 서 있었어. 비가 오는데… 근데 넌 안 왔잖아!'), [
    '너 그거 알아?',
    '나 그날 서 있었어.',
    '비가 오는데…',
    '근데 넌 안 왔잖아!',
  ]);
});

test('닫는 따옴표·괄호는 앞 문장에 붙이고, 끝 부호가 없으면 한 문장이다', () => {
  assert.deepEqual(splitSentences('“가지 마.” 그래도 갔어'), ['“가지 마.”', '그래도 갔어']);
  assert.deepEqual(splitSentences('  부호 없는 한 문장  '), ['부호 없는 한 문장']);
  assert.deepEqual(splitSentences('   '), []);
});

test('한 차례에 묶인 여러 줄은 줄 순서대로 문장을 잇고 몇째 줄인지 남긴다', () => {
  assert.deepEqual(turnSentences(['안녕. 잘 지냈어?', '응.']), [
    { line: 0, text: '안녕.' },
    { line: 0, text: '잘 지냈어?' },
    { line: 1, text: '응.' },
  ]);
});

test('보이는 창은 지금 문장 바로 앞 한 문장부터 시작한다', () => {
  assert.equal(windowStart(0), 0);
  assert.equal(windowStart(1), 0);
  assert.equal(windowStart(4), 3);
});

test('다음 문장은 마지막 문장에서 멈춘다', () => {
  assert.equal(nextSentence(0, 3), 1);
  assert.equal(nextSentence(2, 3), 2);
  assert.equal(nextSentence(0, 0), 0);
});

test('받아쓴 말이 지금 문장을 거의 다 읽으면 다음 문장으로 옮기고, 뒤로 가지 않는다', () => {
  setAppConfig(DEFAULT_APP_CONFIG);
  const sentences = ['너 그거 알아?', '나 그날 너 기다리느라 세 시간이나 거기 서 있었어.', '비가 오는데 우산도 없이.'];
  assert.equal(liveSentence(sentences, '', 0), 0);
  assert.equal(liveSentence(sentences, '너 그거 알아', 0), 1);
  assert.equal(liveSentence(sentences, '너 그거 알아 나 그날 너 기다리느라 세 시간이나 거기 서 있었어', 1), 2);
  // 받아쓰기가 고쳐 쓰며 잠깐 줄어도 강조가 되돌아가지 않는다.
  assert.equal(liveSentence(sentences, '너', 2), 2);
});

// SOMA-1411 — 지금 문장의 끝이 창 아래 흐림에 닿으면 밀어서 봐야 한다. 앞 문장이 위에 남아 있으면 그만큼 내려온 끝으로 본다.
test('지금 문장의 끝이 창에서 아래 흐림을 뺀 높이를 넘으면 넘친 문장이다', () => {
  assert.equal(sentenceOverflows(168, 200, 32), false);
  assert.equal(sentenceOverflows(169, 200, 32), true);
});

test('창 높이를 아직 재지 못했으면(0) 넘쳤다고 보지 않는다', () => {
  assert.equal(sentenceOverflows(300, 0, 32), false);
});
