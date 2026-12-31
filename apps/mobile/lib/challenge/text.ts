/** 대사·캡션·댓글의 한도와 화면에 표시하는 글자 수는 서버처럼 코드 포인트로 센다. */
export function codePoints(text: string): number {
  return [...text].length;
}

/** 대사와 댓글은 연속된 공백을 하나로 줄인다. 캡션은 양 끝만 정리한다. */
export function normalizeChallengeLine(text: string): string {
  return text.replace(/\s+/gu, ' ').trim();
}
