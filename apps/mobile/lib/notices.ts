/**
 * 앱 공지사항(app.notice, SOMA-919). 팝업으로 한 번 닫은 공지를 다시 볼 수 있게 서버(GET /v2/app/notices)가
 * 지금 떠 있는 공지와 끝난 공지를 공지한 날 늦은 순으로 준다. 제목·본문·이미지는 팝업 포스터와 같다.
 */
import type { Schema } from '@/lib/api/schema';
import { ctaOf } from './poster.ts';

export type Notice = Schema<'AppNotice'>;

/** 포스터와 같은 안전한 주소만 쓴다. 끝난 공지와 앱 안 동의 창이 필요한 동작은 숨긴다. */
export function noticeCta(notice: Notice) {
  if (!notice.live) return null;
  const action = ctaOf(notice);
  return action?.kind === 'cloud_voice_enable' ? null : action;
}

/** 공지한 날을 한국 날짜로 적는다(예: 2026년 11월 1일). 시각을 못 읽으면 빈 글자. */
export function formatNoticeDate(iso: string, locale: string): string {
  const time = Date.parse(iso);
  if (Number.isNaN(time)) return '';
  return new Intl.DateTimeFormat(locale, { timeZone: 'Asia/Seoul', year: 'numeric', month: 'long', day: 'numeric' }).format(new Date(time));
}

let cache: Notice[] | null = null;

/** 목록을 받은 뒤 상세가 같은 내용을 바로 보이도록 마지막 목록을 들고 있는다. */
export function rememberNotices(notices: Notice[]): void {
  cache = notices;
}

export function cachedNotice(slug: string): Notice | null {
  return cache?.find((notice) => notice.slug === slug) ?? null;
}

export function forgetNotices(): void {
  cache = null;
}
