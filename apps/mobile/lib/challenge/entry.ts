import { challengeFailures } from './failures.ts';
import { codePoints } from './text.ts';
import { getAppConfig } from '../app-config.ts';
import {
  CAPTION_MAX,
  type CreateEntryBody,
  type EntryVisibility,
  type MyEntryCard,
} from './types.ts';

/**
 * 챌린지 참여(challenge.entry) — 보관함 영상이나 새로 찍은 영상에 캡션을 붙여 공개로 올리거나
 * 비공개로 저장한다.
 *
 * 공개 범위의 기본값은 공개다. 같은 시도의 재전송은 같은 요청 id 라 참여작이 하나다.
 */
export function captionTooLong(caption: string): boolean {
  return codePoints(caption.trim()) > CAPTION_MAX;
}

/** 촬영·영상 길이 상한(기본 60초, 서버 설정 — SOMA-939). 서버가 실제 길이를 다시 본다. */
export function videoTooLong(durationMs: number | null): boolean {
  return durationMs !== null && durationMs > getAppConfig().challenge.entryMaxSeconds * 1000;
}

/** 너무 짧은 영상(0.2초 같은 것)은 재생이 안 되어 참여작으로 올리지 않는다. 길이를 모르면 막지 않는다. */
export function videoTooShort(durationMs: number | null): boolean {
  return durationMs !== null && durationMs < getAppConfig().challenge.entryMinSeconds * 1000;
}

/** 댓글을 쓰거나 지운 뒤 카드의 댓글 수. 0 아래로 내려가지 않는다. */
export function commentCountAfter(count: number, delta: number): number {
  return Math.max(0, count + delta);
}

/** 올릴 수 있는 상태인지 — 확정된 영상과 고른 공개 범위가 있어야 한다. */
export function canSubmitEntry(input: {
  videoId: string | null;
  visibility: EntryVisibility | null;
  caption: string;
}): boolean {
  return Boolean(input.videoId) && input.visibility !== null && !captionTooLong(input.caption);
}

export function buildEntryBody(input: {
  requestId: string;
  videoId: string;
  caption: string;
  visibility: EntryVisibility;
  /** 공개일 때만 실린다 — 비공개로 바꾸면 토글이 숨으므로 켜 둔 값이 따라가지 않는다. */
  faceMosaic?: boolean;
}): CreateEntryBody {
  const body: CreateEntryBody = {
    request_id: input.requestId,
    video_id: input.videoId,
    visibility: input.visibility,
  };
  if (input.faceMosaic && input.visibility === 'public') body.face_mosaic = true;
  const caption = input.caption.trim();
  if (caption) body.caption = caption;
  return body;
}

export function entryFingerprint(body: CreateEntryBody): string {
  // 모자이크를 켠 요청만 지문에 더한다 — 이 필드 전에 만든 지문과 글자가 같다.
  const parts: string[] = [body.video_id, body.caption ?? '', body.visibility];
  if (body.face_mosaic) parts.push('face_mosaic');
  return JSON.stringify(parts);
}

// 종료된 챌린지에 올리지 못해도 영상은 남는다. 없는 영상과 남의 영상, 검토·숨김 챌린지는 모두 404다.
export const { classify: entryFailure, message: entryFailureMessage } = challengeFailures([
  ['closed', ['challenge_closed'], 'challengeUpload.errClosed'],
  ['duplicate', ['duplicate_entry'], 'challengeUpload.errDuplicate'],
  ['video_not_ready', ['video_not_ready'], 'challengeUpload.errVideoNotReady'],
  ['too_long', ['video_too_long'], 'challengeUpload.errTooLong'],
  ['daily_limit', ['daily_entry_limit', 429], 'challengeUpload.errDailyLimit'],
  ['fingerprint_mismatch', ['request_fingerprint_mismatch'], 'challengeUpload.errInvalid'],
  ['entry_hidden', ['entry_hidden'], 'challengeUpload.errHidden'],
  ['not_found', [404], 'challenges.notFound'],
], 'challengeUpload.errOther');
export type EntryFailure = ReturnType<typeof entryFailure>;

/**
 * 얼굴 모자이크 상태를 본인에게 알리는 한 줄(SOMA-809). 모자이크를 끈 참여작이나 준비된 것은 알릴 것이 없다.
 * 만드는 중·실패는 다른 사람에게 아직 보이지 않는다는 뜻이다. 얼굴을 못 찾아 멈춘 것(no_face)은 원본으로 공개할지 묻는다 —
 * 공개로 올린 것만 묻고, 나만 보기는 공개로 바꾼 뒤에 묻는다.
 */
export function mosaicNotice(
  entry: Partial<Pick<MyEntryCard, 'face_mosaic' | 'mosaic_status' | 'mosaic_failure' | 'category'>>,
): 'pending' | 'failed' | 'no_face' | null {
  if (!entry.face_mosaic) return null;
  if (entry.mosaic_status === 'pending') return 'pending';
  if (entry.mosaic_failure === 'no_face') return entry.category === 'public' ? 'no_face' : null;
  if (entry.mosaic_status === 'failed') return 'failed';
  return null;
}

/**
 * 다시 공개할 수 있는지 — 진행 중 챌린지의 정상 참여작이고 영상 파일이 남아 있을 때만이다.
 * 비공개 전환은 언제든 된다. 운영 숨김은 작성자가 풀 수 없다.
 */
export function canGoPublic(input: {
  status: string;
  challengeEnded: boolean;
  videoPurged: boolean;
}): boolean {
  return input.status === 'visible' && !input.challengeEnded && !input.videoPurged;
}
