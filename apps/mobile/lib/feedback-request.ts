/**
 * 연습 영상 피드백 요청(SOMA-1307) — 내 연습 기록의 영상 하나와 궁금한 점을 질문 칸에 올린다.
 * 영상은 복사되지 않고 서버가 글에서 내 영상을 가리키며, 다른 회원이 재생할 때마다 서버가 권한을 다시 보고 짧은 주소를 준다.
 * 이 파일은 화면이 쓰는 값(길이 제한·실패 분류·영상 상태 문구)만 모은다. 요청·응답 모양은 생성 타입(v2-schema)이 정본이다.
 */

import type { Schema } from '@/lib/api/schema';
import { failures } from './api-request.ts';
import { translate } from './i18n.ts';

export type FeedbackVideo = Schema<'FeedbackVideoPayload'>;
/** 궁금한 점의 길이 제한 — 서버는 5000자까지 받지만 게시판 글(2000자)보다 짧게 둔다. */
export const QUESTION_MAX = 1000;

export function canSubmitFeedbackRequest(input: { question: string; acknowledged: boolean }): boolean {
  const length = input.question.trim().length;
  return input.acknowledged && length > 0 && length <= QUESTION_MAX;
}

/** 올리기 실패 — 연락처(422 community_contact_info)는 질문 칸에, 영상이 없어졌거나 파기됐으면 영상 줄에, 그 밖은 버튼 위에 알린다. */
export const feedbackRequestFailure = failures({
  '422 community_contact_info': 'contact',
  '422 video_not_ready': 'video_gone',
  '404 video_not_found': 'video_gone',
  '403 account_deactivated': 'other',
  403: 'member_only',
});
export type FeedbackRequestFailure = ReturnType<typeof feedbackRequestFailure>;

/** 재생할 수 없는 상태의 안내 문장. 재생 가능(available)이면 null. */
export function feedbackVideoNotice(status: FeedbackVideo['status'], mine: boolean): string | null {
  if (status === 'available') return null;
  if (status === 'withdrawn') return translate(mine ? 'feedbackRequest.withdrawnMine' : 'feedbackRequest.withdrawnOther');
  return translate('feedbackRequest.unavailable');
}

/** 영상 길이 라벨 0:42. 길이를 모르면 null. */
export function feedbackDurationLabel(durationMs: number | null | undefined): string | null {
  if (!durationMs || durationMs <= 0) return null;
  const sec = Math.round(durationMs / 1000);
  return `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, '0')}`;
}
