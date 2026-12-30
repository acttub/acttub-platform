import { challengeFailures } from './failures.ts';
import { codePoints, normalizeChallengeLine } from './text.ts';
import { translate } from '../i18n.ts';
import { COMMENT_MAX, type CreateCommentBody, type EntryCard, type EntryComment } from './types.ts';

/**
 * 좋아요·저장·댓글(challenge.react).
 *
 * 반응은 개인 노출 조건을 만족하는 **다른 사람의** 참여작에만 된다 — 자기 것은 422 이고 비공개·
 * 삭제·숨김·차단 관계는 404 다. 좋아요는 앱이 먼저 바꿔 보이고 서버가 실패하면 서버 값으로
 * 되돌린다. 댓글은 공백 정리 뒤 1~500자이고 한 겹이며 본인만 지울 수 있다.
 */
type LikeState = Pick<EntryCard, 'liked' | 'like_count'>;

/** 누르는 순간의 표시. 서버 응답이 오면 그 값으로 맞춘다. */
export function optimisticLike(state: LikeState): LikeState {
  return state.liked
    ? { liked: false, like_count: Math.max(0, state.like_count - 1) }
    : { liked: true, like_count: state.like_count + 1 };
}

/**
 * 영상 두 번 누르기(인스타처럼). 같은 참여작을 이 간격 안에 다시 누르면 두 번 누르기다. 한 번
 * 누르기(재생·멈춤)는 두 번 누르기와 구분하려고 이만큼 늦게 반응한다.
 */
export const DOUBLE_TAP_MS = 250;

export type LastTap = { at: number; entryId: string };

export function isDoubleTap(prev: LastTap | null, now: number, entryId: string): boolean {
  return prev !== null && prev.entryId === entryId && now - prev.at >= 0 && now - prev.at <= DOUBLE_TAP_MS;
}

/**
 * 두 번 누르기는 좋아요만 한다 — 이미 누른 참여작이면 취소하지 않고 하트만 다시 띄운다. 취소는
 * 오른쪽 하트 버튼으로만 한다. 자기 참여작에는 하트도 띄우지 않는다.
 */
export function doubleTapAction(entry: { liked: boolean; is_mine?: boolean }): 'none' | 'heart' | 'like' {
  if (!canReact(entry)) return 'none';
  return entry.liked ? 'heart' : 'like';
}

/** 자기 참여작에는 좋아요·저장을 할 수 없다. 버튼은 보이되 눌러도 보내지 않는다. */
export function canReact(entry: { is_mine?: boolean }): boolean {
  return !entry.is_mine;
}

export function optimisticSave(saved: boolean): boolean {
  return !saved;
}

// ─── 댓글 ─────────────────────────────────────────────────────────────────────

/** 공백을 정리한 본문. 비었으면 null 이라 보낼 수 없다. */
export function commentBody(text: string): string | null {
  return normalizeChallengeLine(text) || null;
}

export function commentTooLong(text: string): boolean {
  const body = commentBody(text);
  return body !== null && codePoints(body) > COMMENT_MAX;
}

export function canSendComment(text: string): boolean {
  return text.trim().length > 0 && !commentTooLong(text);
}

export function buildCommentBody(requestId: string, text: string): CreateCommentBody {
  return { request_id: requestId, body: commentBody(text) ?? '' };
}

/** 작성자 이름 — 탈퇴했으면 "탈퇴한 사용자"다(이름 말고는 아무것도 보이지 않는다). */
export function commentAuthorName(comment: Pick<EntryComment, 'author' | 'author_withdrawn'>): string {
  return comment.author_withdrawn ? translate('comments.withdrawn') : comment.author.name;
}

/** 신고로 숨겨진 내 댓글은 원래 자리에 "확인 중"으로 보인다. 남의 숨겨진 댓글은 목록에 없다. */
export function commentText(comment: Pick<EntryComment, 'status' | 'body' | 'is_mine'>): string {
  if (comment.status === 'hidden') return translate('comments.underReview');
  return comment.body ?? '';
}

/** 본인 댓글만 지운다(남의 댓글 삭제는 404). 숨겨진 내 댓글도 지울 수 있다. */
export function canDeleteComment(comment: Pick<EntryComment, 'is_mine'>): boolean {
  return comment.is_mine;
}

// 비공개·삭제·숨김·차단 관계는 없는 참여작과 같은 안내를 쓴다.
export const { classify: reactFailure, message: reactFailureMessage } = challengeFailures([
  ['self', ['self_like', 'self_save'], 'react.selfNotAllowed'],
  ['daily_limit', ['daily_comment_limit', 429], 'react.dailyCommentLimit'],
  ['member_only', ['member_only', 403], 'challenges.memberOnly'],
  ['not_found', [404], 'react.gone'],
  ['too_long', [422], 'react.commentTooLong'],
], 'react.failed');
