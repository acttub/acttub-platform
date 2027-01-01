import type { Schema } from '@/lib/api/schema';
import type { Practice } from '@/lib/practice/types';
import { translateList } from './i18n.ts';
import { DAY_MS, kstDayKey } from './kst.ts';

/** 연습한 날(한국 시간)과 그날의 종류별 횟수 — GET /v2/practices/days. */
export type PracticeDays = Schema<'PracticeDays'>;
export type PracticeDayCount = Schema<'PracticeDayCount'>;

export type PracticeTime = Pick<Practice, 'created_at'>;

export type ActivityDay = {
  /** 한국 날짜(YYYY-MM-DD). */
  key: string;
  label: string;
  count: number;
  isToday: boolean;
  /** 아직 오지 않은 날(최근 7일에는 없다). */
  isFuture: boolean;
};

/**
 * 홈 「이번 주 연습」에 쓸 최근 7일(한국 날짜) — 오늘이 맨 오른쪽이고 앞 6일이 왼쪽으로 이어진다. 요일 이름은 그 날짜의
 * 요일이라 월~일 고정 순서가 아니다. 모두 오늘까지라 미래 칸은 없다.
 */
export function buildRecentActivity(
  records: readonly PracticeTime[],
  now: Date = new Date(),
) {
  const counts = new Map<string, number>();
  for (const record of records) {
    const key = kstDayKey(record.created_at);
    if (!key) continue; // 잘못된 날짜는 없는 셈 친다
    counts.set(key, (counts.get(key) ?? 0) + 1);
  }
  const days: ActivityDay[] = [];
  for (let back = 6; back >= 0; back--) {
    const key = kstDayKey(now.getTime() - back * DAY_MS);
    days.push({ key, label: translateList('home.weekdays')[(new Date(key).getUTCDay() + 6) % 7], count: counts.get(key) ?? 0, isToday: back === 0, isFuture: false });
  }
  return { days };
}

/** 한국 날짜(YYYY-MM-DD)의 한낮 — 어느 시간대 기기에서도 그 날로 센다. */
export function kstNoon(day: string): string {
  return `${day}T12:00:00+09:00`;
}

/**
 * 「이번 주 연습」 원에 쓸 날마다 연습 횟수 — max(그 날이 연습한 날이면 1, 서버가 센 그 날의 횟수).
 * days 는 buildRecentActivity 결과(하루 하나로 합친 날짜라 0/1), counts 는 서버가 센 날마다의 종류별 횟수다.
 */
export function withPracticeCounts(days: readonly ActivityDay[], counts: readonly PracticeDayCount[]): ActivityDay[] {
  const byDay = new Map(counts.map((c) => [c.day, practiceCount(c)]));
  return days.map((d) => ({ ...d, count: Math.max(d.count > 0 ? 1 : 0, byDay.get(d.key) ?? 0) }));
}

export function practiceCount({ coaching, reading, challenge }: Omit<PracticeDayCount, 'day'>): number {
  return coaching + reading + challenge;
}

/** 「연습 1회」를 모두 몇 번 했나. */
export function practiceTotal(counts: readonly PracticeDayCount[]): number {
  return counts.reduce((sum, c) => sum + practiceCount(c), 0);
}
