import assert from 'node:assert/strict';
import { afterEach, test } from 'node:test';

import { DEFAULT_APP_CONFIG, parseAppConfig, setAppConfig } from '../lib/app-config.ts';
import { endsMatch, fullAdvanceDelay, stableAdvanceDelay } from '../lib/reading/line-coverage.ts';

// 끝까지 말했으면 빨리 넘긴다(SOMA-1421). 리딩만 쓰고, 촬영 프롬프터의 stableAdvanceDelay 는 그대로다.
afterEach(() => setAppConfig(DEFAULT_APP_CONFIG));

const LINE = '잠시만요, 제가 설명할게요. 이것 좀 놓고';

test('endsMatch: 대본 끝 두 글자가 받아쓴 글 뒤쪽에 있으면 참', () => {
  assert.equal(endsMatch(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), true);
  // 인식기가 끝에 한두 글자를 더 붙여도 참
  assert.equal(endsMatch(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고요'), true);
});

test('endsMatch: 끝 단어를 아직 말하지 않았으면 거짓', () => {
  assert.equal(endsMatch(LINE, '잠시만요 제가 설명할게요 이것 좀'), false);
  // 앞쪽 절반에만 끝 글자가 있으면 우연으로 본다
  assert.equal(endsMatch('놓고 가요 그냥 여기 두고 가요 좀', '놓고 가요 그냥 여기 두고 가요'), false);
});

test('endsMatch: 괄호 지문·문장부호·공백은 빼고 본다', () => {
  assert.equal(endsMatch('그래, 들어와. (문을 연다)', '그래 들어와'), true);
  assert.equal(endsMatch('응!', '응'), true);
  assert.equal(endsMatch('...', ''), true);
  assert.equal(endsMatch('괜찮아.', ''), false);
});

test('fullAdvanceDelay: 끝까지 말했으면 0.6초, 90%는 넘었지만 끝이 안 맞으면 1.8초, 90% 미만이면 걸지 않는다', () => {
  assert.equal(fullAdvanceDelay(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), 600);
  assert.equal(fullAdvanceDelay('오늘 왔구나.', '가'.repeat(400)), 1800);
  assert.equal(fullAdvanceDelay(LINE, '잠시만요'), null);
});

test('fullAdvanceDelay: full_advance_ms 0 이면 빠른 넘김만 끄고, stable_advance_ms 0 이면 둘 다 끈다', () => {
  setAppConfig(parseAppConfig({ reading: { full_advance_ms: 0 } }));
  assert.equal(fullAdvanceDelay(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), 1800);
  setAppConfig(parseAppConfig({ reading: { stable_advance_ms: 0 } }));
  assert.equal(fullAdvanceDelay(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), null);
});

test('fullAdvanceDelay: 빠른 대기가 보조 넘김보다 길게 설정돼도 보조 넘김보다 늦지 않다', () => {
  setAppConfig(parseAppConfig({ reading: { full_advance_ms: 5000 } }));
  assert.equal(fullAdvanceDelay(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), 1800);
});

test('stableAdvanceDelay(촬영 프롬프터)는 끝까지 말해도 그대로 1.8초다', () => {
  assert.equal(stableAdvanceDelay(LINE, '잠시만요 제가 설명할게요 이것 좀 놓고'), 1800);
});
