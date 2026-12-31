/**
 * 「연습 1회」의 기준(SOMA-773). 불꽃(연속일)·주간 원·「첫 연습 끝!」·프로필 이번 달 연습은 서버가 같은 기준으로 센 답
 * (GET /v2/practices/days)을 쓴다. 여기서는 이미 받은 묶음·참여작만으로 기존 회원인지 볼 때 센다.
 *
 * - 코칭: 노트가 생긴 회차. 대화만 하다 나간 회차는 세지 않는다.
 * - 리딩: 대본(고른 구간) 끝까지 읽은 회차(서버 status 'completed'). 내 대사가 인식되지 않아도 끝까지 갔으면 완료다(10/25)
 *   — 마이크가 못 알아들었다고 연습을 안 한 게 아니다. 중간에 「그만하기」로 끝낸 회차는 내 대사를 한 줄도 못 읽었을 때만
 *   세지 않는다(10/29, readingStopCounted).
 * - 챌린지: 올린 참여작 하나가 1회.
 *
 * 시각은 시작 시각이다(코칭 회차 created_at, 리딩 started_at, 참여작 created_at) — 자정을 넘긴 회차는 시작한 날로 센다.
 */

export type PracticeKind = 'coaching' | 'challenge';
export type CountedPractice = { kind: PracticeKind; at: string };

export type CountedPracticeInput = {
  groups?: readonly { practices: readonly { created_at: string; note: unknown }[] }[];
  entries?: readonly { created_at: string }[];
};

export function countedPractices(input: CountedPracticeInput): CountedPractice[] {
  const out: CountedPractice[] = [];
  for (const group of input.groups ?? []) {
    for (const round of group.practices) if (round.note && round.created_at) out.push({ kind: 'coaching', at: round.created_at });
  }
  for (const entry of input.entries ?? []) if (entry.created_at) out.push({ kind: 'challenge', at: entry.created_at });
  return out;
}

/** 중간에 「그만하기」로 끝내도 내 배역 대사를 이만큼 읽었으면 연습으로 센다(10/29 사용자 결정: 한 줄). */
export const READING_STOP_MIN_MY_LINES = 1;

/** 「그만하기」로 끝낸 회차를 연습으로 칠지 — 읽은 내 대사 줄 수로 본다. 상대 대사는 앱이 읽어 주므로 세지 않는다. */
export function readingStopCounted(myLinesRead: number): boolean {
  return myLinesRead >= READING_STOP_MIN_MY_LINES;
}
