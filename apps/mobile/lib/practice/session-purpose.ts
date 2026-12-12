import type { BlockageCategory } from './types.ts';

/**
 * 새 연습의 「오늘 세션 목적」(pen 「새 · 오늘 세션 목적」, SOMA-748).
 *
 * 서버에는 연습 목적 필드가 없다 — 세 갈래를 기존 막힘 큰 갈래로 옮겨 보낸다. 평가 받기는 막힘 미특정(그 외),
 * 막힌 곳 풀기는 표현, 인물 이해하기는 분석이다. 세부는 예전처럼 비워 보내 그 외가 된다(practice.start).
 */
export type SessionPurpose = 'review' | 'unblock' | 'character';

export const SESSION_PURPOSES: readonly SessionPurpose[] = ['review', 'unblock', 'character'];
export const DEFAULT_PURPOSE: SessionPurpose = 'review';

const CATEGORY: Record<SessionPurpose, BlockageCategory> = {
  review: '그 외',
  unblock: '표현',
  character: '분석',
};

export function blockageCategoryFor(purpose: SessionPurpose): BlockageCategory {
  return CATEGORY[purpose];
}

/**
 * 영상 없이 말로 코칭 받기의 목적(pen 「목적 · 영상 없이」, SOMA-745). 서버의 session_purpose 값 그대로 보낸다 —
 * 영상 없이 시작하면 서버가 이 목적으로 말로 하는 코치를 연다(practice.start). 막힌 곳 풀기가 기본 강조다.
 */
export type TalkPurpose = 'stuck' | 'character' | 'concern';

export const TALK_PURPOSES: readonly TalkPurpose[] = ['stuck', 'character', 'concern'];

/**
 * 준비 화면에서 고른 목적을 영상 없이 말로 코칭의 목적으로 옮긴다(SOMA-1237) — 「영상 없이 말로」를 고르면 목적을 다시 묻지 않는다.
 * 평가 받기는 볼 영상이 없어 서버가 받지 않으므로(evaluate 는 영상 회차만) 무엇을 고칠지부터 말로 푸는 고민 상담으로 연다.
 */
const TALK_OF: Record<SessionPurpose, TalkPurpose> = { review: 'concern', unblock: 'stuck', character: 'character' };

export function talkPurposeFor(purpose: SessionPurpose): TalkPurpose {
  return TALK_OF[purpose];
}

/** 준비 화면의 두 단계 — 목적 → 영상(권리 체크·시작 포함). 장면 단계는 없앴다(SOMA-778). */
export type UploadStep = 'purpose' | 'source';

/** 첫 코칭(quickStart, SOMA-984)은 목적을 묻지 않고 기본 목적으로 영상 단계부터 연다. */
export function firstUploadStep(options: { quickStart?: boolean } = {}): UploadStep {
  return options.quickStart ? 'source' : 'purpose';
}

/** 뒤로 가기가 돌아갈 단계. 첫 단계면 null — 화면을 닫는다. 첫 코칭은 목적 단계가 없어 영상 단계가 첫 단계다. */
export function previousUploadStep(step: UploadStep, options: { quickStart?: boolean } = {}): UploadStep | null {
  if (options.quickStart) return null;
  return step === 'source' ? 'purpose' : null;
}

export function stepperIndex(step: UploadStep): 1 | 2 {
  return step === 'purpose' ? 1 : 2;
}
