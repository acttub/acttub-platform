/**
 * 영상 올리기의 기기 검사와 오류 문구(practice.record). 서버도 같은 값을 검사한다(422 video_too_large·video_too_long).
 * 형식은 MP4·MOV, 길이 5분, 서버에 올리는 파일(720px로 줄인 업로드본)은 100MiB 이하다.
 */
import { ApiError, classifyUnprocessable } from '../api-request.ts';
import { translate as t } from '../i18n.ts';
import { VIDEO_ERROR_CODES, type VideoErrorCode } from './types.ts';

export const VIDEO_MAX_BYTES = 100 * 1024 * 1024;
export const VIDEO_MAX_MS = 300_000;

/**
 * 앱 촬영 화질(SOMA-737 후속). 기본값(1080p)이면 2분 촬영본이 100MiB 를 넘어, 줄이기가 멈추거나 실패했을 때 원본으로도
 * 못 올렸다(11/4 Galaxy S23 리뷰). 720p·2Mbps면 5분도 약 80MB다. 분석은 어차피 720px 로 줄여서 본다.
 */
export const RECORD_VIDEO_QUALITY = '720p' as const;
export const RECORD_VIDEO_BPS = 2_000_000;

export type VideoCheck = { ok: true } | { ok: false; code: 'video_too_large' | 'video_too_long' | 'video_empty' };

export function checkVideoForUpload(file: { byteSize: number; durationMs: number | null }): VideoCheck {
  if (file.byteSize <= 0) return { ok: false, code: 'video_empty' };
  if (file.byteSize > VIDEO_MAX_BYTES) return { ok: false, code: 'video_too_large' };
  if (file.durationMs !== null && file.durationMs > VIDEO_MAX_MS) return { ok: false, code: 'video_too_long' };
  return { ok: true };
}

export function isVideoErrorCode(code: unknown): code is VideoErrorCode {
  return typeof code === 'string' && (VIDEO_ERROR_CODES as readonly string[]).includes(code);
}

/** 오류(또는 기기 검사의 코드 문자열)에서 사유 코드를 꺼낸다. 아니면 null. */
export function videoErrorCodeOf(error: unknown): VideoErrorCode | null {
  if (isVideoErrorCode(error)) return error;
  // 확인이 밀렸다는 답만 503 이다.
  if (error instanceof ApiError && error.code === 'video_check_busy') return error.code;
  const kind = classifyUnprocessable(error);
  return kind?.kind === 'reason' && isVideoErrorCode(kind.code) ? kind.code : null;
}

const MESSAGE_KEY: Record<VideoErrorCode, string> = {
  video_too_large: 'archive.tooLarge',
  video_too_long: 'archive.tooLong',
  video_quota: 'archive.quota',
  video_not_ready: 'archive.statusPending',
  video_in_use: 'archive.inUseTitle',
  upload_expired: 'archive.uploadExpired',
  request_fingerprint_mismatch: 'errors.requestChanged',
  video_check_busy: 'errors.videoBusy',
};

/** 오류나, 대기열이 적어 둔 까닭(QueuedVideo.lastError)을 화면 문구로 바꾼다. */
export function videoErrorMessage(error: unknown): string {
  if (error === 'expired') return t('archive.expired');
  if (error === 'compress_failed') return t('uploadFlow.failBody');
  const code = videoErrorCodeOf(error);
  if (code) return t(MESSAGE_KEY[code]);
  if (error instanceof ApiError) {
    if (error.code === 'video_not_found') return t('archive.notFound');
    if (error.code === 'video_in_public_entry') return t('archive.inPublicEntry');
    // 모르는 4xx 는 friendlyError 가 서버 코드(detail)를 그대로 메시지로 둔다 — 코드를 화면에 보이지 않는다.
    return error.message === error.code ? t('errors.uploadFail') : error.message;
  }
  return error instanceof Error && error.message ? error.message : t('errors.uploadFail');
}

const REJECT_TEXT = {
  video_too_long: ['archive.tooLongTitle', 'archive.tooLongBody'],
  video_empty: ['archive.emptyTitle', 'archive.emptyBody'],
  save_failed: ['archive.saveFailedTitle', 'archive.saveFailedBody'],
} as const;
export type VideoRejectCode = keyof typeof REJECT_TEXT;

/** 보관함이 받지 않은 영상의 알림. 제목은 결과 문장, 본문은 할 수 있는 것이다. */
export function videoRejectDialog(code: VideoRejectCode): { title: string; message: string } {
  const [title, body] = REJECT_TEXT[code];
  return { title: t(title), message: t(body) };
}
