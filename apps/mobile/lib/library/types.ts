import type { components } from '../api/v2-schema';

type Schemas = components['schemas'];

/** 이 영상을 쓰는 회차 수(practice_count)와 챌린지 참여작 수(entry_count). */
export type VideoUsage = Schemas['VideoUsage'];

/**
 * 스펙은 null 일 수 있는 칸을 선택 칸으로 적지만 서버는 키를 늘 보낸다(apps/api/CONTRACT.md §6-1).
 * 그래서 Video 와 VideoListResponse 는 생성 타입 별칭이 아니다.
 */
export type Video = {
  id: string;
  duration_ms: number;
  byte_size: number;
  content_type: string;
  favorite: boolean;
  /** "파일만 파기"한 시각. 있으면 객체·받아쓰기가 없고 재생할 수 없다. */
  purged_at: string | null;
  created_at: string;
  usage: VideoUsage;
  /** 10분 서명 재생 주소. 목록에는 없고 상세에만 온다. */
  playback_url: string | null;
  playback_expires_at: string | null;
  /**
   * 첫 장면 JPEG(폭 480px 이하)의 10분 서명 주소. 목록·상세 모두 온다. 서버가 올리기 뒤에 따로 만들므로
   * 방금 올린 영상이나 만들지 못한 영상, 파기된 영상은 null 이다.
   */
  poster_url: string | null;
};

export type VideoFilter = 'all' | 'recent7' | 'favorite';

export type VideoListResponse = { videos: Video[]; next_cursor: string | null };

/** POST /v2/videos/intents */
export type VideoIntentRequest = Schemas['VideoIntentRequest'];
export type VideoIntentResponse = Schemas['VideoIntent'];

export const VIDEO_ERROR_CODES = [
  'video_too_large',
  'video_too_long',
  'video_quota',
  'video_not_ready',
  'video_in_use',
  'upload_expired',
  'request_fingerprint_mismatch',
] as const;
export type VideoErrorCode = (typeof VIDEO_ERROR_CODES)[number];
