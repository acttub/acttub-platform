import { isKorean, translate as t } from './i18n.ts';

const MIN = 60_000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;

/**
 * 올린 시각 — "방금 / 5분 전 / 3시간 전 / 2일 전", 일주일이 넘으면 "9월 12일"(지난해면 연도까지).
 * 챌린지 참여작 목록에서 언제 올렸는지 보여 준다 (SOMA-494). 못 읽는 값은 빈 문자열이다.
 */
export function postedAtLabel(iso: string | null | undefined, now = new Date()): string {
  if (!iso) return '';
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return '';
  const diff = now.getTime() - at.getTime();
  if (diff < MIN) return t('time.justNow');
  if (diff < HOUR) return t('time.minutesAgo', { n: Math.floor(diff / MIN) });
  if (diff < DAY) return t('time.hoursAgo', { n: Math.floor(diff / HOUR) });
  if (diff < 7 * DAY) return t('time.daysAgo', { n: Math.floor(diff / DAY) });
  const month = at.getMonth() + 1;
  const day = at.getDate();
  if (at.getFullYear() === now.getFullYear()) {
    return isKorean() ? `${month}월 ${day}일` : at.toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
  }
  return isKorean()
    ? `${at.getFullYear()}년 ${month}월 ${day}일`
    : at.toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' });
}

/**
 * 1:1 메시지 말풍선 옆 보낸 시각 — 오늘이면 "오후 3:12", 다른 날이면 "11월 30일 오후 3:12"(지난해면 연도까지).
 * 메시지는 며칠에 걸쳐 오가서 상대 시각("3시간 전")이 아니라 시계 시각을 쓴다(SOMA-1188 12-2). 못 읽는 값은 빈 문자열이다.
 */
export function sentAtLabel(iso: string | null | undefined, now = new Date()): string {
  if (!iso) return '';
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return '';
  const h = at.getHours();
  const mm = String(at.getMinutes()).padStart(2, '0');
  const clock = isKorean() ? `${h < 12 ? '오전' : '오후'} ${h % 12 || 12}:${mm}` : `${h % 12 || 12}:${mm} ${h < 12 ? 'AM' : 'PM'}`;
  const sameDay = at.getFullYear() === now.getFullYear() && at.getMonth() === now.getMonth() && at.getDate() === now.getDate();
  if (sameDay) return clock;
  const month = at.getMonth() + 1;
  const day = at.getDate();
  if (at.getFullYear() === now.getFullYear()) {
    return isKorean() ? `${month}월 ${day}일 ${clock}` : `${at.toLocaleDateString('en-US', { month: 'short', day: 'numeric' })} ${clock}`;
  }
  return isKorean()
    ? `${at.getFullYear()}년 ${month}월 ${day}일 ${clock}`
    : `${at.toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' })} ${clock}`;
}

/** 오래된 것부터 늘어놓는 정렬 규칙(시각, 같거나 못 읽으면 id). */
export function oldestFirst(a: { id: string; created_at: string }, b: { id: string; created_at: string }): number {
  return Date.parse(a.created_at) - Date.parse(b.created_at) || (a.id < b.id ? -1 : 1);
}
