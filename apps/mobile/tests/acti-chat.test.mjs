import assert from 'node:assert/strict';
import test from 'node:test';

import {
  ACTI_CHAT_TEXT_MAX,
  bubbleSegments,
  canSendText,
  chatRows,
  dayLabel,
  failureNotice,
  mergeChat,
  quoteContext,
  sendFailure,
  visibleChoices,
} from '../lib/acti-chat/chat.ts';
import { ApiError } from '../lib/api-request.ts';

function message(overrides = {}) {
  return {
    id: 'm1',
    role: 'acti',
    text: '긴장은 나쁜 게 아니에요.',
    bubbles: ['긴장은 나쁜 게 아니에요.'],
    choices: [],
    quotes: [],
    script_id: null,
    script_title: null,
    reply_to_line_id: null,
    request_id: 'r1',
    created_at: '2026-12-26T03:00:00.000Z',
    ...overrides,
  };
}

function pending(overrides = {}) {
  return {
    key: 'pending-r9',
    requestId: 'r9',
    text: '오디션만 가면 떨려요',
    scriptId: null,
    sentAt: '2026-12-26T04:00:00.000Z',
    status: 'sending',
    ...overrides,
  };
}

test('reading.acti-chat: 보낼 글은 앞뒤 공백을 뺀 1~1000자다', () => {
  assert.equal(canSendText('  안녕 '), true);
  assert.equal(canSendText('   '), false);
  assert.equal(canSendText('가'.repeat(ACTI_CHAT_TEXT_MAX)), true);
  assert.equal(canSendText('가'.repeat(ACTI_CHAT_TEXT_MAX + 1)), false);
});

test('reading.acti-chat: 합치면 id 하나만 남고, 같은 시각·같은 요청이면 내 말이 먼저다', () => {
  const answer = message({ id: 'b', role: 'acti', request_id: 'r2', created_at: '2026-12-26T03:05:00.000Z' });
  const question = message({ id: 'z', role: 'actor', request_id: 'r2', created_at: '2026-12-26T03:05:00.000Z' });
  const older = message({ id: 'a', created_at: '2026-12-26T03:00:00.000Z' });
  const merged = mergeChat([answer, older], [question, { ...answer, text: '바뀐 답' }]);
  assert.deepEqual(merged.map((m) => m.id), ['a', 'z', 'b']);
  assert.equal(merged[2].text, '바뀐 답');
});

test('reading.acti-chat: 날짜 줄은 날이 바뀔 때만 들어가고, 기다리는 내 말은 맨 아래다', () => {
  const now = new Date(2026, 11, 26, 15, 0);
  const yesterday = new Date(2026, 11, 25, 9, 0).toISOString();
  const today = new Date(2026, 11, 26, 9, 0).toISOString();
  const rows = chatRows(
    [message({ id: 'a', created_at: yesterday }), message({ id: 'b', created_at: today }), message({ id: 'c', created_at: today })],
    [pending({ sentAt: new Date(2026, 11, 26, 10, 0).toISOString() })],
    now,
  );
  assert.deepEqual(
    rows.map((row) => (row.kind === 'day' ? `day:${row.label}` : row.key)),
    ['day:어제', 'a', 'day:오늘', 'b', 'c', 'pending-r9'],
  );
  assert.equal(dayLabel(new Date(2026, 11, 20, 9, 0).toISOString(), now), '12월 20일');
  assert.equal(dayLabel(new Date(2025, 0, 3, 9, 0).toISOString(), now), '2025년 1월 3일');
  assert.equal(dayLabel('아님', now), '');
});

test('reading.acti-chat: 보기는 마지막이 액티 답이고 기다리는 말이 없을 때만 보인다', () => {
  const answer = message({ choices: ['더 알려줘', ' ', '다른 방법'] });
  assert.deepEqual(visibleChoices([answer], []), ['더 알려줘', '다른 방법']);
  assert.deepEqual(visibleChoices([answer], [pending()]), []);
  assert.deepEqual(visibleChoices([answer, message({ id: 'q', role: 'actor' })], []), []);
  assert.deepEqual(visibleChoices([], []), []);
});

test('reading.acti-chat: 말풍선은 그 말풍선의 인용만 파란 조각으로 자르고, 못 찾은 인용은 글자로 둔다', () => {
  const hit = { bubble: 1, text: '제 집입니다.', line_id: 'l2', line_index: 2 };
  const other = { bubble: 0, text: '제 집입니다.', line_id: 'l2', line_index: 2 };
  const missing = { bubble: 1, text: '없는 대사', line_id: 'l9', line_index: 9 };
  const segments = bubbleSegments('「제 집입니다.」 (p.1) 는 단호하게요.', 1, [hit, other, missing]);
  assert.deepEqual(segments, [
    { kind: 'quote', text: '「제 집입니다.」', quote: hit },
    { kind: 'text', text: ' (p.1) 는 단호하게요.' },
  ]);
  assert.deepEqual(bubbleSegments('인용 없음', 0, []), [{ kind: 'text', text: '인용 없음' }]);
});

test('reading.acti-chat: 같은 인용이 두 번 나오면 두 번째 등장을 따로 찾는다', () => {
  const first = { bubble: 0, text: '가', line_id: 'l1', line_index: 0 };
  const second = { bubble: 0, text: '가', line_id: 'l1', line_index: 0 };
  const segments = bubbleSegments('「가」와 「가」', 0, [first, second]);
  assert.deepEqual(segments.map((s) => s.kind), ['quote', 'text', 'quote']);
});

test('reading.acti-chat: 인용 카드는 줄 id 로 앞뒤 두 줄을 펼치고, id 가 없으면 줄 순서로 찾는다', () => {
  const script = {
    lines: [
      { type: 'scene', text: '1장 현관' },
      { type: 'direction', text: '문을 연다' },
      { type: 'dialogue', role: '지민', text: '제 집입니다.' },
      { type: 'dialogue', role: '손님', text: '잠깐만요.' },
      { type: 'dialogue', role: '지민', text: '나가세요.' },
      { type: 'direction', text: '문이 닫힌다' },
    ],
    lineIds: ['l0', 'l1', 'l2', 'l3', 'l4', 'l5'],
  };
  const around = quoteContext(script, { line_id: 'l2', line_index: 99 });
  assert.deepEqual(around.map((line) => [line.index, line.hit]), [[0, false], [1, false], [2, true], [3, false], [4, false]]);
  assert.equal(around[2].role, '지민');
  assert.equal(around[1].role, null);
  const edge = quoteContext(script, { line_id: 'l5', line_index: 5 });
  assert.deepEqual(edge.map((line) => line.index), [3, 4, 5]);
  assert.deepEqual(quoteContext({ lines: script.lines, lineIds: [] }, { line_id: 'x', line_index: 3 }).map((l) => l.index), [1, 2, 3, 4, 5]);
  assert.equal(quoteContext(script, { line_id: 'x', line_index: 40 }), null);
});

test('reading.acti-chat: 실패는 오류 코드로 가르고, 모르는 실패는 같은 요청으로 다시 보낸다', () => {
  assert.equal(sendFailure(new ApiError(429, '', 'free_acti_chat_daily_limit')), 'free_limit');
  assert.equal(sendFailure(new ApiError(429, '', 'acti_chat_daily_limit')), 'daily_limit');
  assert.equal(sendFailure(new ApiError(404, '', 'script_not_found')), 'script_gone');
  assert.equal(sendFailure(new ApiError(409, '', 'acti_chat_in_progress')), 'in_progress');
  assert.equal(sendFailure(new ApiError(422, '', 'acti_chat_invalid_message')), 'invalid');
  assert.equal(sendFailure(new ApiError(502, '', 'acti_chat_failed')), 'retry');
  assert.equal(sendFailure(new Error('network')), 'retry');
  assert.equal(failureNotice('retry'), null);
  assert.equal(failureNotice('free_limit'), null);
  assert.equal(failureNotice('script_gone'), '붙인 대본이 없어져서 뗐어요. 다시 보내 주세요');
});
