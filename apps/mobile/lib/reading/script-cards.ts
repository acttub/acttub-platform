import type { ScriptCard } from './types.ts';
import { palette } from '../../constants/palette.ts';
import { dateLocale, translate as t } from '../i18n.ts';

/** 서버가 제목 없이 나눈 대본에 붙이는 제목. 서버는 요청 언어를 몰라 늘 한국어로 저장한다(SplitDraft). */
const SERVER_UNTITLED = '제목 없는 대본';

/** 화면에 보일 대본 제목 — 서버의 한국어 기본 제목만 지금 언어로 바꾼다. */
export function scriptTitle(title: string): string {
  return title === SERVER_UNTITLED ? t('reading.untitled') : title;
}

/* 대본 상세의 연습 기록과 회차 상세에 같은 상태 색을 쓴다. */
export const CHIP_TONE = {
  reading: { color: palette.blue, bg: palette.blueSoft },
  completed: { color: palette.green, bg: palette.greenSoft },
};

/** 마지막 회차의 내 배역. 회차가 없으면 "배역 미선택". */
export function myCharactersLabel(card: Pick<ScriptCard, 'my_character_names'>): string {
  return card.my_character_names.length > 0 ? card.my_character_names.join(', ') : t('reading.noCast');
}

function startOfDay(ms: number): number {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  return d.getTime();
}

/** "오늘"·"어제"·"5월 25일". */
export function relativeDay(iso: string, now: number): string {
  const at = Date.parse(iso);
  if (Number.isNaN(at)) return '';
  const days = Math.round((startOfDay(now) - startOfDay(at)) / 86_400_000);
  if (days <= 0) return t('reading.today');
  if (days === 1) return t('reading.yesterday');
  return new Date(at).toLocaleDateString(dateLocale(), { month: 'short', day: 'numeric' });
}
