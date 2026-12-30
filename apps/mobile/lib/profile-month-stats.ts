/** 프로필 탭(pen S14, SOMA-748)의 「이번 달 연습」 숫자와 「연습 기록」 카드 순서. */

import { kstDayKey } from './kst.ts';
import type { PracticeDayCount } from './practice-activity.ts';

export type MonthPracticeCounts = { coaching: number; reading: number; challenge: number; total: number };

/** 서버가 센 날마다의 횟수에서 이번 달(한국 시간) 것만 더한다. */
export function monthPracticeCounts(days: readonly PracticeDayCount[], now: Date): MonthPracticeCounts {
  const month = kstDayKey(now).slice(0, 7);
  const counts = { coaching: 0, reading: 0, challenge: 0 };
  for (const d of days) {
    if (!d.day.startsWith(month)) continue;
    counts.coaching += d.coaching;
    counts.reading += d.reading;
    counts.challenge += d.challenge;
  }
  return { ...counts, total: counts.coaching + counts.reading + counts.challenge };
}

type CardGroup = {
  hidden_at: string | null;
  last_practiced_at?: string | null;
  practices: readonly { created_at: string }[];
};

/** 묶음의 마지막 연습 시각 — 목록이 채워 준 값, 없으면 회차 중 가장 늦은 것. */
function lastAt(group: CardGroup): string | null {
  if (group.last_practiced_at) return group.last_practiced_at;
  const times = group.practices.map((p) => p.created_at).filter((v) => !Number.isNaN(Date.parse(v)));
  return times.sort((a, b) => a.localeCompare(b)).at(-1) ?? null;
}

/** 연습 기록 탭 카드 — 숨긴 묶음은 빼고, 마지막 연습이 최근인 것부터. */
export function profileTabCards<G extends CardGroup>(groups: readonly G[]): { group: G; at: string | null }[] {
  return groups
    .filter((group) => !group.hidden_at)
    .map((group) => ({ group, at: lastAt(group) }))
    .sort((a, b) => (Date.parse(b.at ?? '') || 0) - (Date.parse(a.at ?? '') || 0));
}
