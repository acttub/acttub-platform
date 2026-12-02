/**
 * 한글 제목이 글자 중간에서 줄을 바꾸지 않게 한다 — 띄어쓰기에서만 줄을 바꾼다.
 * 안드로이드는 한글을 글자마다 끊어 「…차례예 / 요」처럼 한 글자만 다음 줄로 넘기곤 했다(1.2.0 QA 12/1).
 * 단어 안 글자 사이에 WORD JOINER(U+2060)를 넣는다. 화면 읽기에는 원문을 따로 준다.
 */
const JOINER = '\u2060';

export function keepWords(text: string): string {
  return text
    .split('\n')
    .map((line) => line.split(' ').map((word) => Array.from(word).join(JOINER)).join(' '))
    .join('\n');
}
