/**
 * 상대역 목소리 모델 다운로드의 전체 진행률과 남은 시간 (SOMA-494).
 *
 * 파일마다 따로 오는 진행 보고를 한 줄(받은 양 / 전체 · 남은 시간)로 합친다.
 *
 * 속도는 최근 8초의 이동 평균이다. 캐시로 이미 있던 파일과, 이어받기의 첫 보고(이미 받아 둔
 * 바이트가 한꺼번에 들어온다)는 속도에 넣지 않는다 — 넣으면 처음 몇 초가 수백 MB/s 로 보인다.
 */

import { translate as t } from '../../i18n.ts';

type DownloadSnapshot = {
  receivedBytes: number;
  totalBytes: number;
  /** 0~100 내림 */
  percent: number;
  /** 모르면 null */
  etaSeconds: number | null;
};

/** 엔진이 화면에 알리는 준비 단계. */
export type VoiceProgress =
  | ({ phase: 'download' } & DownloadSnapshot)
  /** 받은 모델 파일을 푸는 중. 화면에는 불러오는 중으로 보인다. */
  | { phase: 'unpack' }
  /** 모델 파일을 메모리에 올리는 중. done 은 다 올린 개수. */
  | { phase: 'load'; done: number; total: number }
  | { phase: 'ready' };

/**
 * 목소리 불러오기(모델 total 개 + 첫 대사 만들기 1단계)의 퍼센트(SOMA-631). 끝난 단계 수로만 센다 — 시간으로
 * 채우지 않는다. ready 는 모델을 다 올리고 첫 대사를 만드는 중이다. 다운로드 중이거나 보고가 없으면 null.
 */
export function loadPercent(progress: VoiceProgress | null, models = 4): number | null {
  if (progress?.phase === 'unpack') return 0;
  if (progress?.phase === 'load') return Math.floor((progress.done / (progress.total + 1)) * 100);
  if (progress?.phase === 'ready') return Math.floor((models / (models + 1)) * 100);
  return null;
}

export type DownloadProgress = ReturnType<typeof createDownloadProgress>;

const MIN_SPAN_MS = 1000;
const WINDOW_MS = 8000;

export function createDownloadProgress(files: readonly { name: string; bytes: number }[]) {
  const sizes = new Map(files.map(({ name, bytes }) => [name, Math.max(0, bytes)]));
  const received = new Map<string, number>();
  /** 이번에 실제로 네트워크로 받은 누적 바이트. */
  let transferred = 0;
  let samples: { t: number; bytes: number }[] = [];

  const totalBytes = [...sizes.values()].reduce((a, b) => a + b, 0);

  return {
    update(name: string, bytes: number) {
      const size = sizes.get(name);
      if (size === undefined) return;
      const next = Math.min(size, Math.max(0, bytes));
      const prev = received.get(name);
      // 이어받기 첫 보고는 이미 받아 둔 양이므로 속도 계산에서 뺀다.
      if (prev !== undefined && next > prev) transferred += next - prev;
      received.set(name, next);
      const now = Date.now();
      samples.push({ t: now, bytes: transferred });
      samples = samples.filter((s) => s.t >= now - WINDOW_MS);
    },
    complete(name: string) {
      const size = sizes.get(name);
      if (size !== undefined) received.set(name, size);
    },
    reset(name: string) {
      received.delete(name);
    },
    snapshot(): DownloadSnapshot {
      const got = [...received.values()].reduce((a, b) => a + b, 0);
      const remaining = Math.max(0, totalBytes - got);
      let etaSeconds: number | null = null;
      if (remaining === 0) etaSeconds = 0;
      else if (samples.length >= 2) {
        const first = samples[0];
        const last = samples[samples.length - 1];
        const span = last.t - first.t;
        const speed = span >= MIN_SPAN_MS ? (last.bytes - first.bytes) / (span / 1000) : 0;
        if (speed > 0) etaSeconds = Math.ceil(remaining / speed);
      }
      return {
        receivedBytes: got,
        totalBytes,
        percent: totalBytes > 0 ? Math.floor((got / totalBytes) * 100) : 0,
        etaSeconds,
      };
    },
  };
}

const MB = 1024 * 1024;

/** "142 / 380MB · 약 2분 남음". 받은 양은 내림이라 끝나기 전에는 전체와 같아 보이지 않는다. */
export function formatDownloadProgress(s: DownloadSnapshot): string {
  const size = `${Math.floor(s.receivedBytes / MB)} / ${Math.round(s.totalBytes / MB)}MB`;
  if (s.etaSeconds === null || s.receivedBytes >= s.totalBytes) return size;
  const eta =
    s.etaSeconds < 60 ? t('reading.downloadEtaSoon') : t('reading.downloadEtaMinutes', { count: Math.ceil(s.etaSeconds / 60) });
  return `${size} · ${eta}`;
}
