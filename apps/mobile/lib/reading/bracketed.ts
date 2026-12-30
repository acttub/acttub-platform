const CLOSERS = ')）]】';
/** 여는 괄호마다 그것을 닫는 글자들. 종류를 가리지 않아 「(웃으며]」도 한 묶음이다. */
const ANY_CLOSER: Record<string, string> = { '(': CLOSERS, '（': CLOSERS, '[': CLOSERS, '【': CLOSERS };

/**
 * 괄호로 묶은 지시를 `by` 로 바꾼 글. 묶음은 여는 괄호부터 그 뒤 첫 닫는 괄호까지이고 사이의 여는 괄호는 묶음에 든 글자다
 * (「(가(나)」는 통째로 한 묶음). 닫는 괄호가 없는 여는 괄호는 그대로 둔다. 서버의 BracketedText 와 같다.
 *
 * 정규식(`\([^)]*\)`)은 닫는 괄호가 없으면 여는 괄호마다 글 끝까지 다시 읽어 긴 글에서 느려지므로 한 번만 훑는다.
 */
export function replaceBracketed(text: string, by: string, closersOf = ANY_CLOSER): string {
  /** 뒤에 닫는 괄호가 더 없는 여는 괄호. */
  const unclosed = new Set<string>();
  let out = '';
  let kept = 0;
  for (let i = 0; i < text.length; i += 1) {
    const closers = closersOf[text[i]];
    if (!closers || unclosed.has(text[i])) continue;
    let close = i + 1;
    while (close < text.length && !closers.includes(text[close])) close += 1;
    if (close === text.length) {
      unclosed.add(text[i]);
      continue;
    }
    out += text.slice(kept, i) + by;
    kept = close + 1;
    i = close;
  }
  return out + text.slice(kept);
}
