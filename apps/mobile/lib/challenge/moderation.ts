import { errorCode, errorStatus } from '../api-request.ts';
import { challengeFailures } from './failures.ts';
import { translate } from '../i18n.ts';
import {
  REPORT_REASONS,
  type BlockedUser,
  type ReportBody,
  type ReportReason,
  type ReportTarget,
} from './types.ts';

/**
 * 신고(challenge.report)와 사람 차단(challenge.block).
 *
 * 신고는 운영에 알리는 것이고 차단은 내 화면의 일이다 — 둘은 서로를 대신하지 않는다(ADR-032).
 * 참여작·댓글은 접수 즉시 숨겨지고 챌린지는 신고가 쌓이면 검토로 넘어간다(서버 판단).
 * 차단은 양방향 숨김이라 차단한 순간 그 사람의 참여작·댓글이 내 화면에서 사라진다.
 */

// 지우기와 차단은 한 번 묻고 빨간 확인 단추를 쓴다. 공개 범위를 정하는 창은 별개다.
const DESTRUCTIVE = {
  challenge: ['challenges.deleteTitle', 'challenges.deleteConfirm', 'challenges.deleteBody'],
  entry: ['challengeUpload.deleteTitle', 'challengeUpload.deleteConfirm', 'challengeUpload.deleteNotice'],
  comment: ['comments.deleteTitle', 'comments.deleteConfirm', null],
  block: ['react.blockTitle', 'react.blockConfirm', 'react.blockBody'],
} as const;

export function destructivePrompt(action: keyof typeof DESTRUCTIVE) {
  const [title, confirm, message] = DESTRUCTIVE[action];
  return {
    title: translate(title),
    confirmLabel: translate(confirm),
    ...(message ? { message: translate(message) } : { cancelLabel: translate('common.cancel') }),
    destructive: true,
  };
}

// ─── 신고 ─────────────────────────────────────────────────────────────────────

export { REPORT_REASONS };

export function buildReportBody(input: {
  requestId: string;
  target: ReportTarget;
  targetId: string;
  reason: ReportReason;
  note: string;
}): ReportBody {
  const body: ReportBody = {
    request_id: input.requestId,
    target_type: input.target,
    target_id: input.targetId,
    reason: input.reason,
  };
  const note = input.note.trim();
  if (note) body.note = note;
  return body;
}

export const { classify: reportFailure, message: reportFailureMessage } = challengeFailures([
  ['self', ['self_report'], 'videoReport.errSelf'],
  ['daily_limit', ['daily_report_limit', 429], 'videoReport.errDailyLimit'],
  ['not_found', [404], 'react.gone'],
  ['invalid', [422], 'videoReport.errInvalid'],
], 'videoReport.errOther');

const REPORT_DONE_KEY = {
  challenge: 'videoReport.doneChallenge',
  entry: 'videoReport.doneMessage',
  comment: 'videoReport.doneComment',
} as const satisfies Record<ReportTarget, string>;

/** 접수 뒤 안내 — 참여작은 피드에서 빠지고 댓글은 검토까지 숨겨지며, 챌린지는 검토한 뒤 처리한다. */
export function reportDoneMessage(target: ReportTarget): string {
  return translate(REPORT_DONE_KEY[target]);
}

// ─── 차단 ─────────────────────────────────────────────────────────────────────

/** 자기 자신은 차단할 수 없다. */
export function canBlock(input: { authorId: string | null; myId: string | null }): boolean {
  return Boolean(input.authorId) && input.authorId !== input.myId;
}

export function blockFailureMessage(error: unknown): string {
  const code = errorCode(error);
  const status = errorStatus(error);
  if (code === 'self_block') return translate('block.errSelf');
  if (status === 404) return translate('block.errMissing');
  return translate('block.errOther');
}

/** 차단 목록의 아바타는 이름 첫 글자다(상대에게는 아무 표시도 가지 않는다). */
export function blockedLabel(user: Pick<BlockedUser, 'name'>): string {
  return user.name.trim() || translate('comments.withdrawn');
}
