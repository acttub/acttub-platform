import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { DEFAULT_APP_CONFIG } from '../lib/app-config.ts';
import { saidEnough, spokenCoverage, stableAdvanceDelay } from '../lib/reading/line-coverage.ts';

test('기준을 넘긴 글만 stableAdvanceMs 뒤 넘김을 건다 — 촬영 프롬프터는 이 규칙, 리딩은 끝까지 말하면 더 빠른 fullAdvanceDelay(SOMA-1421)', () => {
  assert.equal(stableAdvanceDelay('가나다라마바사아자차', '가나다라마바사아자'), DEFAULT_APP_CONFIG.reading.stableAdvanceMs);
  assert.equal(stableAdvanceDelay('가나다라마바사아자차', '가나다라마바사아'), null);
  const play = readFileSync(new URL('../app/reading/play.tsx', import.meta.url), 'utf8');
  assert.match(play, /const ms = fullAdvanceDelay\(turnText, saidRef\.current\);/);
  const voice = readFileSync(new URL('../hooks/use-prompt-voice.ts', import.meta.url), 'utf8');
  assert.match(voice, /const ms = stableAdvanceDelay\(line, now\);/);
});

test('SOMA-804: 글자 수는 띄어쓰기·문장부호·괄호 안 지시·낱자모를 빼고 센다', () => {
  assert.equal(DEFAULT_APP_CONFIG.reading.advanceCoverage, 0.9);
  // 원문 10자(괄호 지시 빼고), 말한 글 10자
  assert.equal(spokenCoverage('(웃으며) 나는 정말 몰랐어, 진짜야!', '나는정말 몰랐어 진짜야'), 1);
  assert.equal(spokenCoverage('나는 정말 몰랐어', 'ㅋㅋ 나는'), 2 / 7);
});

test('SOMA-804: 대본 글자 수의 90% 이상 말했을 때만 넘길 만하다', () => {
  // 원문 10자: 9자 말하면 넘기고 8자면 기다린다
  assert.equal(saidEnough('가나다라마바사아자차', '가나다라마바사아자'), true);
  assert.equal(saidEnough('가나다라마바사아자차', '가나다라마바사아'), false);
  assert.equal(saidEnough('가나다라마바사아자차', ''), false);
  // 더 말한 것도 넘긴다
  assert.equal(saidEnough('안녕', '안녕하세요 반가워요'), true);
  // 셀 글자가 없는 줄(괄호 지시뿐)은 막지 않는다
  assert.equal(saidEnough('(한숨)', ''), true);
});

test('SOMA-804: 받아쓰기가 켜진 내 차례는 충분히 말했을 때만 침묵으로 넘긴다', () => {
  const src = readFileSync(new URL('../app/reading/play.tsx', import.meta.url), 'utf8');
  assert.match(src, /const short = sttActive\.current && !sttGaveUp\(\) && !saidEnough\(turnText, saidRef\.current\);/);
  assert.match(src, /if \(short\) \{\n\s*shortAtEnd = true;\n\s*return;/);
  // 말 끝 뒤에 늦게 온 글이 기준을 넘으면 다시 말하지 않아도 넘긴다.
  assert.match(src, /if \(shortAtEnd && session\.advance === 'silence' && saidEnough\(turnText, text\)\) armLate\(/);
  assert.match(src, /const sttGaveUp = \(\) => sttStopped \|\| stt\.failed\(\) \|\| !saidRef\.current\.trim\(\);/);
});

test('SOMA-727: 대사 속 괄호 지문 자리에서 멈춰도 지문 앞까지만 말했으면 침묵으로 넘기지 않는다', () => {
  const line = '관장님!!(지선은 관장을 따라 들어와 매달려 조른다) 관장님! 저 빨리 권투 가르쳐 주세요!';
  assert.equal(saidEnough(line, '관장님'), false);
  assert.equal(saidEnough(line, '관장님 관장님 저 빨리 권투 가르쳐 주세요'), true);
});

test('괄호가 닫히지 않은 내 줄도 글자를 센다 — 0자로 세면 첫 침묵에 바로 넘어갔다(11/5 제보)', () => {
  assert.equal(spokenCoverage('(문을 열며 그래 들어와', ''), 0);
  assert.ok(spokenCoverage('(문을 열며 그래 들어와', '그래') < 0.5);
});
