/**
 * 말한 것과 견줄 글자를 고르는 규칙 하나 — 얼마나 말했는지(line-coverage), 다르게 말한 어절(word-diff), 독백 맞추기(monologue)가
 * 함께 쓴다. 서버 WordDiff 와 같은 규칙이고, 같은 예시(apps/api/src/test/resources/reading/word-diff-cases.json)로 견준다.
 */
const OPEN = /[(（[【]/;
const CLOSE = /[)）\]】]/;
const SOUNDED = /[\p{L}\p{N}]/u;
const JAMO = /[ㄱ-ㆎ]/;

/** 소리 내는 글자인가. 「ㅋㅋㅋ」 같은 낱자모도 배우가 내는 소리다. */
export const isSounded = (c: string) => SOUNDED.test(c);

/** 견줄 글자인가 — 문자·숫자. 낱자모 추임새는 받아쓰기에 나오지 않아 견주지 않는다. */
export const isComparable = (c: string) => SOUNDED.test(c) && !JAMO.test(c);

/**
 * 글자마다 괄호 지문 안인가. 닫힌 괄호만 지문이다 — 닫히지 않은 여는 괄호 뒤를 모두 지문으로 보면, 지문이 다음 줄로 넘어간
 * 대본(「(문을 열며 그래, 들어와」)에서 상대 대사가 소리 없이 넘어가고 내 대사는 0자로 세어졌다(11/5 제보).
 */
export function insideDirections(chars: readonly string[]): boolean[] {
  const inside = new Array<boolean>(chars.length).fill(false);
  const opens: number[] = [];
  chars.forEach((c, i) => {
    if (OPEN.test(c)) opens.push(i);
    else if (CLOSE.test(c) && opens.length > 0) inside.fill(true, opens.pop()!, i + 1);
  });
  return inside;
}

/** 괄호 지문을 뺀 글자들. */
export function outsideDirections(text: string): string[] {
  const chars = [...text];
  const inside = insideDirections(chars);
  return chars.filter((_, i) => !inside[i]);
}
