/**
 * 오디션 공고의 타입과 분야 이름표 (app.audition, ADR-034). D-day, 마감 구간, 분야 묶음, 검색, 필터 계산은 웹과 함께
 * 쓰는 packages/shared 에 있다.
 */
export * from '../../../packages/shared/src/auditions.ts';

export type AuditionCategory =
  | 'film'
  | 'short_film'
  | 'drama'
  | 'web_drama'
  | 'short_form'
  | 'commercial'
  | 'music_video'
  | 'theater'
  | 'musical'
  | 'agency_open'
  | 'other';

export type AuditionPosting = {
  /** `<source>-<source_ref>`. 기기의 찜·봤음 저장 열쇠. */
  id: string;
  title: string;
  /** 서버가 분야를 늘려도 화면이 죽지 않게 string까지 받는다 — 모르는 값은 기타로 묶는다. */
  category: AuditionCategory | string;
  source: string;
  source_name: string;
  /** 출연료 문구 원문. 숫자로 바꾸지 않는다. */
  pay_text?: string | null;
  apply_start?: string | null;
  apply_end?: string | null;
  status_text?: string | null;
  posted_on?: string | null;
  source_url: string;
};

export type AuditionPostingList = {
  items: AuditionPosting[];
  /** 수집이 한 번도 성공하지 않았으면 null. */
  collected_at: string | null;
};

const CATEGORIES: readonly string[] = [
  'film',
  'short_film',
  'drama',
  'web_drama',
  'short_form',
  'commercial',
  'music_video',
  'theater',
  'musical',
  'agency_open',
  'other',
];

/** 분야 이름의 번역 키 조각. 모르는 분야는 기타로 읽는다. */
export function categoryKey(category: string): AuditionCategory {
  return (CATEGORIES.includes(category) ? category : 'other') as AuditionCategory;
}
