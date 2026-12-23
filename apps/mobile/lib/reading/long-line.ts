/**
 * 리딩 중 긴 대사(SOMA-1298, pen soma-121/1045 B안) — 순수 함수. 화면을 모른다.
 *
 * 카드가 대사 영역 높이의 60%를 넘으면 「긴 대사」다. 글자 수는 글자 크기 설정·화면 폭에 따라 달라져 안 맞으므로 잰 높이로만
 * 본다. 긴 대사는 카드 높이를 대사 영역의 60%로 묶고, 지금 읽는 문장만 크게, 바로 앞 한 문장과 뒤 문장들은 작고 흐리게 보인다.
 * 지금 문장은 받아쓴 말로 옮긴다 — 독백과 같은 글자 맞추기(livePosition)를 쓴다.
 */
import { livePosition } from './monologue.ts';

/** 긴 대사로 보는, 대사 영역 높이에 대한 카드 높이 비율. 긴 대사 카드는 이 높이로 묶인다. */
export const LONG_LINE_RATIO = 0.6;

/** 카드가 긴 대사인가. 대사 영역이나 카드를 아직 재지 못했으면(0) 아니다. */
export function isLongLine(cardHeight: number, areaHeight: number): boolean {
  return areaHeight > 0 && cardHeight > 0 && cardHeight > areaHeight * LONG_LINE_RATIO;
}

/** 긴 대사 카드의 고정 높이. */
export function longCardHeight(areaHeight: number): number {
  return Math.round(areaHeight * LONG_LINE_RATIO);
}

/**
 * 지금 읽는 문장이 창에 다 보이지 않는가(SOMA-1411). bottom 은 창 맨 위에서 잰 문장 끝, fade 는 창 아래 흐림의 높이다 —
 * 흐림에 덮인 줄은 읽을 수 없어 넘친 것으로 본다. 창을 아직 재지 못했으면(0) 아니다.
 */
export function sentenceOverflows(bottom: number, windowHeight: number, fade: number): boolean {
  return windowHeight > 0 && bottom > windowHeight - fade;
}

/** 문장 끝 — 마침표·물음표·느낌표·말줄임·물결(닫는 따옴표·괄호까지) 뒤 띄어쓰기. 줄 나누기(line-edit splitGuess)와 같은 규칙. */
const SENTENCE_END = /([.?!…。~]+["'”’」』)）]*)\s+/g;

/** 한 줄을 문장으로 나눈다. 부호는 앞 문장에 남긴다. 빈 글이면 빈 목록. */
export function splitSentences(text: string): string[] {
  return text
    .replace(SENTENCE_END, '$1\n')
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean);
}

/** 한 차례에 묶인 줄들(SOMA-806)의 문장을 줄 순서대로 잇는다. line 은 그 문장이 든 줄의 차례 안 순서다. */
export function turnSentences(texts: string[]): { line: number; text: string }[] {
  return texts.flatMap((text, line) => splitSentences(text).map((s) => ({ line, text: s })));
}

/** 보이는 창의 첫 문장 — 지금 문장 바로 앞 한 문장. 더 앞은 카드 높이를 지키려고 그리지 않는다. */
export function windowStart(current: number): number {
  return Math.max(0, current - 1);
}

/** 다음 문장(누름으로 옮길 때). 마지막 문장에서 멈춘다. */
export function nextSentence(current: number, count: number): number {
  return Math.max(0, Math.min(current + 1, count - 1));
}

/** 받아쓴 말로 지금 읽는 문장(0부터). 앞 위치보다 뒤로 가지 않는다. */
export function liveSentence(sentences: string[], said: string, previous: number): number {
  if (!said.trim() || sentences.length === 0) return previous;
  return livePosition(sentences, said, previous);
}
