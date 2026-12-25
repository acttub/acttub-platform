import { getAppConfig } from '../app-config.ts';

/**
 * 내 대사를 얼마나 말했는지(SOMA-804). 받아쓴 글자 수가 대본 글자 수의 90% 이상이 된 뒤의 침묵만 줄 끝으로 친다 —
 * 대사 중간의 긴 사이에 다음 줄로 넘어가 버리는 일을 막는다. 글자는 {@link diffWords} 와 같은 규칙으로 센다
 * (띄어쓰기·문장부호·괄호 안 지시·낱자모 빼고). 90%는 기본값이고, 판정은 서버 설정을 쓰는 순간 읽는다(SOMA-939).
 */

const OPEN = /[(（[【]/;
const CLOSE = /[)）\]】]/;
const COMPARABLE = /[\p{L}\p{N}]/u;
const JAMO = /[ㄱ-ㆎ]/;

const comparable = (c: string) => COMPARABLE.test(c) && !JAMO.test(c);

/**
 * 괄호 지문 밖의 글자들. 닫힌 괄호 안만 지문으로 뺀다 — 닫히지 않은 여는 괄호 뒤를 모두 지문으로 보면, 지문이 다음 줄로
 * 넘어간 대본(「(문을 열며 그래, 들어와」)에서 상대 대사가 통째로 소리 없이 넘어가고 내 줄은 0자로 세어졌다(11/5 제보).
 */
function outsideDirections(text: string): string[] {
  const chars = [...text];
  const inside = new Array<boolean>(chars.length).fill(false);
  const opens: number[] = [];
  chars.forEach((c, i) => {
    if (OPEN.test(c)) opens.push(i);
    else if (CLOSE.test(c) && opens.length > 0) inside.fill(true, opens.pop()!, i + 1);
  });
  return chars.filter((c, i) => !inside[i] && !OPEN.test(c) && !CLOSE.test(c));
}

function lineChars(target: string): number {
  return outsideDirections(target).filter(comparable).length;
}

/**
 * 소리 낼 글자가 하나도 없는 줄(「...」「…」「—」, 괄호 지문뿐)인가(SOMA-962). 이런 줄은 쉬는 줄이라 마이크를 켜지 않고
 * 잠깐 보여 준 뒤 넘긴다. 「ㅋㅋㅋ」 같은 낱자모는 배우가 내는 소리라 글자로 친다.
 */
export function isWordless(text: string): boolean {
  return !outsideDirections(text).some((c) => COMPARABLE.test(c));
}

/** 말한 글자 수 ÷ 대본 글자 수(최대 1). 셀 글자가 없는 줄은 1. */
export function spokenCoverage(target: string, said: string): number {
  const total = lineChars(target);
  if (total === 0) return 1;
  const spoken = [...said].filter(comparable).length;
  return Math.min(1, spoken / total);
}

/** 침묵으로 넘겨도 될 만큼 말했는가. */
export function saidEnough(target: string, said: string): boolean {
  return spokenCoverage(target, said) >= getAppConfig().reading.advanceCoverage;
}

/**
 * 글이 기준을 넘긴 채 새 글이 없으면 넘기기까지 기다릴 시간(11/27). 기준에 못 미치거나 설정이 꺼져 있으면(0) null — 걸지 않는다.
 * 새 글이 올 때마다 다시 부르고 처음부터 잰다. 리딩(app/reading/play)과 촬영 프롬프터(hooks/use-prompt-voice)가 같이 쓴다.
 */
export function stableAdvanceDelay(target: string, said: string): number | null {
  const ms = getAppConfig().reading.stableAdvanceMs;
  if (ms <= 0 || !saidEnough(target, said)) return null;
  return ms;
}

/** 비교 가능 글자만 남긴 문자열. */
function comparableChars(text: string): string {
  return outsideDirections(text).filter(comparable).join('');
}

/**
 * 대본 끝부분이 받아쓴 글 끝과 맞는지 — 대본 마지막 2~3글자가 받아쓴 글 마지막 부분에 있으면 「다 말함」(SOMA-1421).
 * 짧은 줄(비교 가능 글자가 2자 이하)은 1자만 맞춰도 참이다.
 */
export function endsMatch(target: string, said: string): boolean {
  const targetChars = comparableChars(target);
  const saidChars = comparableChars(said);
  if (targetChars.length === 0) return true;
  if (saidChars.length === 0) return false;
  // 짧은 줄(1~2자)은 마지막 1자, 그 외는 마지막 2자
  const tailLen = targetChars.length <= 2 ? 1 : 2;
  const tail = targetChars.slice(-tailLen);
  // 받아쓴 글 뒤쪽 절반에서 찾는다 — 앞에서 우연히 맞는 경우를 줄인다
  const searchIn = saidChars.slice(Math.floor(saidChars.length / 2));
  return searchIn.includes(tail);
}

/**
 * 글이 기준을 넘긴 채 새 글이 없으면 넘기기까지 기다릴 시간 — 리딩용(SOMA-1421). 끝까지 말했으면(saidEnough + endsMatch)
 * fullAdvanceMs, 90% 넘었지만 끝이 안 맞으면 {@link stableAdvanceDelay} 와 같은 stableAdvanceMs, 그 외는 null(걸지 않는다).
 * stableAdvanceMs 가 0 이면 말 끝 없는 넘김을 통째로 끈 것이라 빠른 넘김도 걸지 않는다. fullAdvanceMs 가 0 이면 빠른 넘김만 끈다.
 * 촬영 프롬프터는 지금처럼 stableAdvanceDelay 를 쓴다.
 */
export function fullAdvanceDelay(target: string, said: string): number | null {
  const { stableAdvanceMs, fullAdvanceMs } = getAppConfig().reading;
  if (stableAdvanceMs <= 0 || !saidEnough(target, said)) return null;
  if (fullAdvanceMs > 0 && endsMatch(target, said)) return Math.min(fullAdvanceMs, stableAdvanceMs);
  return stableAdvanceMs;
}
