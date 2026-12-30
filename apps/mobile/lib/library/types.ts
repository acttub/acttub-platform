import type { Filled, Schema } from '@/lib/api/schema';

/** 이 영상을 쓰는 회차 수(practice_count)와 챌린지 참여작 수(entry_count). */
export type VideoUsage = Schema<'VideoUsage'>;

/**
 * 보관함의 영상. `purged_at` 이 있으면 「파일만 파기」한 영상이라 재생할 수 없고, 재생 주소(10분)는 상세에만, 첫 장면 사진은 목록에도 온다.
 */
export type Video = Filled<Schema<'Video'>>;

export type VideoFilter = 'all' | 'recent7' | 'favorite';

export type VideoListResponse = Filled<Schema<'VideoList'>>;

/** POST /v2/videos/intents */
export type VideoIntentRequest = Schema<'VideoIntentRequest'>;
export type VideoIntentResponse = Schema<'VideoIntent'>;

export const VIDEO_ERROR_CODES = [
  'video_too_large',
  'video_too_long',
  'video_quota',
  'video_not_ready',
  'video_in_use',
  'upload_expired',
  'request_fingerprint_mismatch',
  'video_check_busy',
] as const;
export type VideoErrorCode = (typeof VIDEO_ERROR_CODES)[number];
