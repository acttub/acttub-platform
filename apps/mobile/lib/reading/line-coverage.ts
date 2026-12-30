import { getAppConfig } from '../app-config.ts';
import { isComparable, isSounded, outsideDirections } from './spoken-chars.ts';

/**
 * 내 대사를 얼마나 말했는지(SOMA-804). 받아쓴 글자 수가 대본 글자 수의 90% 이상이 된 뒤의 침묵만 줄 끝으로 친다 —
 * 대사 중간의 긴 사이에 다음 줄로 넘어가 버리는 일을 막는다. 글자는 띄어쓰기·문장부호·괄호 안 지시·낱자모를 빼고
 * 센다(spoken-chars). 90%는 기본값이고, 판정은 서버 설정을 쓰는 순간 읽는다(SOMA-939).
 */

function lineChars(target: string): number {
  return outsideDirections(target).filter(isComparable).length;
}

/**
 * 소리 낼 글자가 하나도 없는 줄(「...」「…」「—」, 괄호 지문뿐)인가(SOMA-962). 이런 줄은 쉬는 줄이라 마이크를 켜지 않고
 * 잠깐 보여 준 뒤 넘긴다. 「ㅋㅋㅋ」 같은 낱자모는 배우가 내는 소리라 글자로 친다.
 */
export function isWordless(text: string): boolean {
  return !outsideDirections(text).some(isSounded);
}

/** 말한 글자 수 ÷ 대본 글자 수(최대 1). 셀 글자가 없는 줄은 1. */
export function spokenCoverage(target: string, said: string): number {
  const total = lineChars(target);
  if (total === 0) return 1;
  const spoken = [...said].filter(isComparable).length;
  return Math.min(1, spoken / total);
}

/** 침묵으로 넘겨도 될 만큼 말했는가. */
export function saidEnough(target: string, said: string): boolean {
  return spokenCoverage(target, said) >= getAppConfig().reading.advanceCoverage;
}

/**
 * 글이 기준을 넘긴 채 새 글이 없으면 넘기기까지 기다릴 시간(11/27). 기준에 못 미치거나 설정이 꺼져 있으면(0) null — 걸지 않는다.
 * 새 글이 올 때마다 다시 부르고 처음부터 잰다. 리딩(play-state)과 촬영 프롬프터(hooks/use-prompt-voice)가 같이 쓴다.
 */
export function stableAdvanceDelay(target: string, said: string): number | null {
  const ms = getAppConfig().reading.stableAdvanceMs;
  if (ms <= 0 || !saidEnough(target, said)) return null;
  return ms;
}
