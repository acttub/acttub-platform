/**
 * 오디션 공고의 타입과 분야 이름표 (app.audition, ADR-034). D-day, 마감 구간, 분야 묶음, 검색, 필터 계산은 웹과 함께
 * 쓰는 packages/shared 에 있다.
 */
import { groupOf, type AuditionRow } from '../../../packages/shared/src/auditions.ts';
import type { Schema } from '@/lib/api/schema';

export * from '../../../packages/shared/src/auditions.ts';

// 모르는 출처와 분야도 목록에서 빠지지 않게 계산과 같은 넓은 타입을 쓴다.
export type AuditionPosting = AuditionRow & Pick<Schema<'AuditionPosting'>, 'source_url'> & { source: string };
type AuditionCategory = Schema<'AuditionPosting'>['category'];

/** 분야 이름의 번역 키 조각. 모르는 분야는 기타로 읽는다. */
export function categoryKey(category: string): AuditionCategory {
  return groupOf(category) === 'other' ? 'other' : (category as AuditionCategory);
}
