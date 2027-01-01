import * as FileSystem from 'expo-file-system/legacy';
import { Platform } from 'react-native';

import { COMPRESS_HARD_MAX_MS, compressTimeoutMs, withProgressTimeout } from '@/lib/compress-timeout';

export type CompressResult = {
  uri: string;
  /** 압축 전/후 바이트. 크기를 못 읽었거나 압축이 스킵되면 null. */
  originalBytes: number | null;
  compressedBytes: number | null;
  /** 압축이 시간 안에 끝나지 않았거나 실패해 원본을 그대로 돌려준 경우의 사유(SOMA-737). */
  fallback?: 'timeout' | 'error';
};

/**
 * 업로드 목표 크기 — 업로드 속도·서버 부담을 줄이려 6MB로 잡는다.
 * (Gemini 토큰은 영상 '길이' 기반이라 파일 크기와 무관 — 파일 축소는 순전히 전송/서버용.
 *  토큰 절감은 서버 summarizer의 media_resolution=LOW가 담당.)
 */
const TARGET_BYTES = 6 * 1024 * 1024;
/** 오디오가 가져갈 몫 (AAC 기준 넉넉하게). */
const AUDIO_BPS = 64_000;
/** 표정·시선 축 분석에 필요한 최저 화질 하한. 긴(5분) 영상이 이 근처로 떨어진다. */
const MIN_VIDEO_BPS = 300_000;
/** 짧은 영상 상한 — 처리 속도를 위해 공격적으로 낮췄다(720p엔 이 정도면 충분). */
const MAX_VIDEO_BPS = 1_200_000;

async function fileSize(uri: string): Promise<number | null> {
  try {
    const info = await FileSystem.getInfoAsync(uri);
    return info.exists && typeof info.size === 'number' ? info.size : null;
  } catch {
    return null;
  }
}

/** 길이(초) 기준으로 목표 크기(TARGET_BYTES)에 들어오는 비디오 비트레이트(bps)를 계산한다. */
export function bitrateForDuration(durationSec: number): number {
  const totalBps = (TARGET_BYTES * 8) / durationSec;
  return Math.round(Math.min(MAX_VIDEO_BPS, Math.max(MIN_VIDEO_BPS, totalBps - AUDIO_BPS)));
}

/**
 * 업로드 전 영상 압축 (react-native-compressor).
 * 길이를 읽어 목표 크기(TARGET_BYTES, 최대 15MB·평균 8MB)에 맞는 비트레이트를 직접 지정한다(manual).
 * 길이를 못 읽으면 auto 모드(해상도 기준, 원본 대비 약 1/10)로 폴백.
 * maxSize 720: Gemini가 내부에서 768px로 다운샘플하므로 이보다 크면 처리 시간만 늘 뿐 품질 이득 없음.
 *
 * 네이티브 모듈이라 개발 빌드(EAS)에서만 동작 — Expo Go/웹에서는 원본을 그대로 반환한다.
 */
export async function compressVideo(uri: string): Promise<CompressResult> {
  const original: CompressResult = { uri, originalBytes: null, compressedBytes: null };
  if (Platform.OS === 'web') return original;

  let compressor: typeof import('react-native-compressor');
  try {
    compressor = require('react-native-compressor');
  } catch {
    // Expo Go 등 네이티브 모듈이 없는 환경 — 압축 없이 원본 업로드
    return original;
  }

  const originalBytes = await fileSize(uri);
  let durationSec: number | null = null;
  try {
    const meta = await compressor.getVideoMetaData(uri);
    durationSec =
      typeof meta?.duration === 'number' && meta.duration > 0
        ? meta.duration
        : null;
  } catch {
    // 메타데이터 실패는 치명적이지 않음 — auto 모드로 폴백
  }
  const options =
    durationSec !== null
      ? {
          compressionMethod: 'manual' as const,
          bitrate: bitrateForDuration(durationSec),
          maxSize: 720,
          progressDivider: 5,
        }
      : {
          compressionMethod: 'auto' as const,
          maxSize: 720,
          progressDivider: 5,
        };
  // 코덱이 막히면 끝나지 않는다 — 진행률이 길이로 정한 시간 동안 그대로면 압축을 취소하고 원본으로 올린다(SOMA-737).
  // 진행률이 오르는 동안은 전체 상한까지 기다린다 — 길이만 보고 끊으면 줄이는 중인 영상도 끊겼다(11/4 S23 리뷰).
  let cancellationId: string | null = null;
  let compressed: string;
  try {
    compressed = await withProgressTimeout(
      (onProgress) =>
        compressor.Video.compress(
          uri,
          {
            ...options,
            // 촬영 위치·기기·찍은 날을 결과에 옮기지 않는다. 영상과 크기·시간은 같다.
            preserveMetadata: false,
            getCancellationId: (id: string) => {
              cancellationId = id;
            },
          },
          onProgress,
        ),
      { stallMs: compressTimeoutMs(durationSec), maxMs: COMPRESS_HARD_MAX_MS },
      () => {
        if (cancellationId) compressor.Video.cancelCompression(cancellationId);
      },
    );
  } catch (error) {
    if (cancellationId) {
      try {
        compressor.Video.cancelCompression(cancellationId);
      } catch {}
    }
    return { ...original, originalBytes, fallback: error instanceof Error && error.name === 'CompressTimeoutError' ? 'timeout' : 'error' };
  }
  const compressedBytes = await fileSize(compressed);
  return { uri: compressed, originalBytes, compressedBytes };
}
