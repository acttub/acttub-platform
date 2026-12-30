/**
 * 오디션 공고 화면의 이름과 문구 (app.audition, ADR-034). D-day, 마감 구간, 분야 묶음, 검색, 필터 계산은 앱과 함께
 * 쓰는 @acttub/shared/auditions 에 있다.
 */

import { daysUntil, shortDate, type AuditionGroupKey, type AuditionRow, type DeadlineBucket } from "@acttub/shared/auditions";

export const CATEGORY_LABEL: Record<string, string> = {
  film: "영화",
  short_film: "단편영화",
  drama: "드라마",
  web_drama: "웹드라마",
  short_form: "숏폼",
  commercial: "광고",
  music_video: "뮤비",
  theater: "연극",
  musical: "뮤지컬",
  agency_open: "기획사",
  other: "기타",
};

/** 분야 칩의 이름. */
export const GROUP_LABEL: Record<AuditionGroupKey, string> = {
  all: "전체",
  screen: "영화·드라마",
  shortForm: "숏폼",
  ad: "광고·뮤비",
  theater: "연극",
  musical: "뮤지컬",
  agency: "기획사",
  other: "기타",
};

export const BUCKET_LABEL: Record<DeadlineBucket, string> = {
  week: "이번 주 마감",
  twoWeeks: "2주 안",
  later: "여유 있음",
  unknown: "마감일은 원문 확인",
};

export type DdayTone = "urgent" | "soon" | "calm" | "none";

/**
 * 카드 왼쪽 D-day 칸. 색은 남은 시간의 급함만 나타낸다(3일 안 / 7일 안 / 그 뒤).
 * 날짜를 모르면 D-day를 지어내지 않고 원문을 보라고 적는다.
 */
export function ddayLabel(
  posting: AuditionRow,
  today: string,
): { main: string; sub: string; tone: DdayTone } {
  const days = daysUntil(posting.apply_end, today);
  if (days === null) return { main: "미표기", sub: "원문 확인", tone: "none" };
  const sub = `${shortDate(posting.apply_end)} 마감`;
  if (days < 0) return { main: "마감", sub, tone: "none" };
  return {
    main: days === 0 ? "D-DAY" : `D-${days}`,
    sub,
    tone: days <= 3 ? "urgent" : days <= 7 ? "soon" : "calm",
  };
}

/** 마지막 수집이 지금으로부터 얼마 전인지. 수집한 적이 없거나 못 읽으면 null. */
export function collectedAgo(collectedAt: string | null | undefined, now: number): string | null {
  if (!collectedAt) return null;
  const at = Date.parse(collectedAt);
  if (Number.isNaN(at)) return null;
  const minutes = Math.max(0, Math.floor((now - at) / 60_000));
  if (minutes < 1) return "방금";
  if (minutes < 60) return `${minutes}분 전`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}시간 전`;
  return `${Math.floor(hours / 24)}일 전`;
}
