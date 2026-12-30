import AsyncStorage from '@react-native-async-storage/async-storage';
import { Directory, File, Paths } from 'expo-file-system';

import { LIBRARY_DIRECTORY_NAME, deleteDeviceFile, libraryDirectory, trackTemporaryDeviceFile } from '@/lib/account-files';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { compressVideo } from '@/lib/compress';
import { CompressFailedError } from '@/lib/compress-timeout';
import { isVideoFileName } from '@/lib/device-files';
import { DAY_MS } from '@/lib/kst';
import { createUploadQueue, type QueuedVideo, type UploadQueue } from '@/lib/library/upload-queue';
import { VIDEO_MAX_MS, checkVideoForUpload, type VideoRejectCode } from '@/lib/library/video-checks';
import { newRequestId } from '@/lib/request-id';
import { getStoredUser } from '@/lib/token-store';

/**
 * 보관함 업로드 큐의 실행 배선(practice.record). 무엇을 언제 올리고 버리는지는 upload-queue 가 정하고, 여기는
 * 저장소·압축·API·파일을 넣어 준다. 촬영이 끝나면 기기(문서 폴더 archive)로 먼저 옮기고 큐에 넣는다.
 * 올릴 때는 720px 로 줄인 업로드본을 만들어 크기를 검사하고(100MiB), 원본은 서버에 두지 않는다.
 * 확정된 영상의 기기 사본은 재생에 쓰려고 14일 둔다(sweepLibraryFiles). 서버에서 지운 영상의 사본은 그 전에 지운다
 * (forgetRemovedVideos). 탈퇴 때는 폴더째 지운다.
 */
const LOCAL_COPIES_KEY = 'acttub.library.localCopies';
const COPY_TTL_MS = 14 * DAY_MS;

let queue: UploadQueue | null = null;
const listeners = new Set<() => void>();

function rejection(code: string): ApiError {
  return new ApiError(422, code, code, code, { detail: code });
}

function fileSize(uri: string): number {
  try {
    const f = new File(uri);
    return f.exists ? (f.size ?? 0) : 0;
  } catch {
    return 0;
  }
}

const fileName = (uri: string) => uri.slice(uri.lastIndexOf('/') + 1);

/** 적어 둔 주소를 지금 주소로 바꾼다. iOS 는 앱을 업데이트하면 앱 폴더의 주소가 바뀌므로 보관함 파일은 이름만 믿는다. */
function currentUri(uri: string): string {
  return uri.includes(`/${LIBRARY_DIRECTORY_NAME}/`) ? new File(libraryDirectory(), fileName(uri)).uri : uri;
}

async function measureDuration(uri: string): Promise<number | null> {
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const compressor = require('react-native-compressor') as typeof import('react-native-compressor');
    const meta = await compressor.getVideoMetaData(uri);
    return typeof meta?.duration === 'number' && meta.duration > 0 ? Math.round(meta.duration * 1000) : null;
  } catch {
    return null;
  }
}

function notify(): void {
  for (const fn of listeners) fn();
}

/** GA 에 남길 파일 크기 구간(MiB). 정확한 값 대신 구간만 보낸다. */
function sizeBucket(bytes: number): string {
  const mib = bytes / (1024 * 1024);
  if (mib < 25) return '0-25';
  if (mib < 50) return '25-50';
  if (mib < 100) return '50-100';
  if (mib < 200) return '100-200';
  return '200+';
}

function lengthBucket(durationMs: number | null): string {
  if (durationMs === null) return 'unknown';
  if (durationMs < 30_000) return '0-30s';
  if (durationMs < 60_000) return '30-60s';
  if (durationMs < 120_000) return '1-2m';
  if (durationMs < 180_000) return '2-3m';
  return '3-5m';
}

function instance(): UploadQueue {
  if (queue) return queue;
  queue = createUploadQueue({
    storage: AsyncStorage,
    newRequestId,
    isSignedIn: (owner) => getStoredUser()?.id === owner,
    prepare: async (entry) => {
      const source = currentUri(entry.uri);
      const durationMs = entry.durationMs ?? (await measureDuration(source));
      if (durationMs !== null && durationMs > VIDEO_MAX_MS) throw rejection('video_too_long');
      const compressed = await compressVideo(source);
      if (compressed.uri !== source) await trackTemporaryDeviceFile(compressed.uri).catch(() => undefined);
      const byteSize = compressed.compressedBytes ?? fileSize(compressed.uri);
      const check = checkVideoForUpload({ byteSize, durationMs });
      if (compressed.fallback) {
        // 줄이기가 멈추거나 실패한 것을 셀 길이 없었다(11/4 S23 리뷰). 기기·OS 는 GA 가 붙인다.
        logEvent('video_compress_fallback', {
          reason: compressed.fallback,
          outcome: check.ok ? 'original' : 'blocked',
          size_mb: sizeBucket(byteSize),
          length: lengthBucket(durationMs),
        });
      }
      // 압축이 멈추거나 실패해 원본을 올리려는데 한도를 넘으면, 영상을 버리지 않고 「실패 · 다시 시도」로 남긴다(SOMA-737).
      if (!check.ok && compressed.fallback) throw new CompressFailedError(compressed.fallback);
      if (!check.ok) throw rejection(check.code === 'video_empty' ? 'video_too_large' : check.code);
      return { uri: compressed.uri, byteSize, contentType: 'video/mp4', durationMs };
    },
    intent: (entry, prepared) =>
      api.createVideoIntent({
        request_id: entry.requestId,
        content_type: prepared.contentType,
        byte_size: prepared.byteSize,
        // 길이를 끝내 모르면 1초로 보낸다 — 서버가 실제 길이를 다시 잰다. (압축 모듈이 없는 빌드에서만 생긴다)
        duration_ms: entry.durationMs ?? prepared.durationMs ?? 1_000,
      }),
    put: (url, uri, contentType) => api.startUploadToUrl(url, uri, contentType).result.then((r) => r.kind),
    // 옛 앱이 넣은 항목은 얼굴 가리기를 골랐는지 모른다 — 고른 것으로 보내 원본이 미리 분석에 가지 않게 한다.
    complete: (entry, intentId) => api.completeVideoIntent(intentId, entry.requestId, { faceMosaic: entry.faceMosaic ?? true }),
    cleanup: async (prepared, entry) => {
      if (prepared.uri !== currentUri(entry.uri)) await deleteDeviceFile(prepared.uri).catch(() => undefined);
    },
    deleteFile: (uri) => deleteDeviceFile(currentUri(uri)),
    onChange: notify,
    onUploaded: async (entry, video) => {
      await changeCopies((copies) => ({ ...copies, [video.id]: entry.uri }));
    },
  });
  return queue;
}

let copiesTail: Promise<unknown> = Promise.resolve();

/**
 * 확정된 영상의 기기 복사본 목록(`{영상 id: 주소}`)을 읽고, 바꾸고, 쓴다. 한 줄로 세워 겹친 두 바꾸기가 서로를 덮지 않는다.
 * 받은 목록을 그대로 돌려주면 쓰지 않는다. 저장소가 실패하면 던진다.
 */
function changeCopies(fn: (copies: Record<string, string>) => Record<string, string>): Promise<Record<string, string>> {
  const run = copiesTail.then(async () => {
    const copies = parseCopies(await AsyncStorage.getItem(LOCAL_COPIES_KEY));
    const next = fn(copies);
    if (next !== copies) await AsyncStorage.setItem(LOCAL_COPIES_KEY, JSON.stringify(next));
    return next;
  });
  copiesTail = run.catch(() => undefined);
  return run;
}

function parseCopies(raw: string | null): Record<string, string> {
  try {
    const parsed = raw ? (JSON.parse(raw) as unknown) : {};
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, string>) : {};
  } catch {
    return {};
  }
}

const readCopies = () => changeCopies((copies) => copies).catch((): Record<string, string> => ({}));

/** 확정된 영상의 기기 사본. 없거나 파일이 사라졌으면 null. */
export async function localCopyFor(videoId: string): Promise<string | null> {
  const uri = currentUri((await readCopies())[videoId] ?? '');
  return uri && fileSize(uri) > 0 ? uri : null;
}

/** 보관함에 넣은 영상의 기기 파일. 대기 중이든 확정됐든 같은 파일이다. 지워졌으면 null. */
export function savedFileFor(pendingId: string): string | null {
  const { uri } = new File(libraryDirectory(), `${pendingId}.mp4`);
  return fileSize(uri) > 0 ? uri : null;
}

export async function forgetLocalCopy(videoId: string): Promise<void> {
  const uri = (await readCopies())[videoId];
  if (!uri) return;
  await changeCopies(({ [videoId]: _, ...rest }) => rest).catch(() => undefined);
  await deleteDeviceFile(currentUri(uri)).catch(() => undefined);
}

/** 대기 항목이 확정돼 받은 영상 id. 아직이면 null. 사본의 파일 이름이 대기 항목의 id 라 앱을 다시 켜도, 사본을 지운 뒤에도 안다. */
export async function confirmedVideoFor(pendingId: string): Promise<string | null> {
  const found = Object.entries(await readCopies()).find(([, uri]) => fileName(uri).startsWith(`${pendingId}.`));
  return found ? found[0] : null;
}

/**
 * 앱을 켤 때 부른다. 14일이 지난 기기 사본과, 보관함으로 옮기지 못하고 캐시에 남은 촬영·선택 원본을 지운다.
 * 대기 항목은 7일이면 끝나 14일이 지난 파일을 쓰는 곳은 없다. 캐시의 원본은 대기 줄이나 사본 목록이 가리키면 두고,
 * 목록을 못 읽으면 던져서 지우지 않는다.
 */
export async function sweepLibraryFiles(): Promise<void> {
  for (const file of filesIn(libraryDirectory())) {
    const savedAt = Number(/^lib-(\d+)-/.exec(file.name)?.[1]);
    if (savedAt < Date.now() - COPY_TTL_MS) await deleteDeviceFile(file.uri).catch(() => undefined);
  }
  const copies = Object.values(await changeCopies((all) => all));
  const queued = (await instance().pending()).map((entry) => entry.uri);
  const inUse = new Set([...copies, ...queued].map(fileName));
  for (const file of [Paths.cache, new Directory(Paths.cache, 'Camera'), new Directory(Paths.cache, 'ImagePicker')].flatMap(filesIn)) {
    if (isVideoFileName(file.name) && !inUse.has(file.name)) await deleteDeviceFile(file.uri).catch(() => undefined);
  }
}

function filesIn(directory: Directory): File[] {
  try {
    return directory.exists ? directory.list().filter((item) => item instanceof File) : [];
  } catch {
    return [];
  }
}

const HOUR_MS = 60 * 60_000;
let removedAskedAt = 0;

/**
 * 앱을 켜거나 돌아올 때 부른다(한 시간에 한 번만 묻는다).
 * 서버에서 지운 영상의 기기 사본을 지운다 — 지운 연습의 영상과 「분석 끝나면 영상 바로 지우기」를 고른 영상이 폰에 남지 않게.
 * 서버가 없다거나 파기했다고 답한 것만 지운다. 답을 못 받았거나 다른 오류면 두고 다음에 다시 묻는다.
 */
export async function forgetRemovedVideos(): Promise<void> {
  if (Date.now() - removedAskedAt < HOUR_MS) return;
  removedAskedAt = Date.now();
  for (const videoId of Object.keys(await readCopies())) {
    const copy = await localCopyFor(videoId);
    if (!copy) continue;
    const removed = await api.getVideo(videoId).then(
      (video) => Boolean(video.purged_at),
      (error) => error instanceof ApiError && error.status === 404 && error.code === 'video_not_found',
    );
    if (removed) await deleteDeviceFile(copy).catch(() => undefined);
  }
}

export function onLibraryChange(fn: () => void): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export type SaveOutcome =
  | { kind: 'queued'; entry: QueuedVideo }
  | { kind: 'rejected'; code: VideoRejectCode };

/** 보관함 폴더로 옮긴다. 옮길 수 없으면(다른 저장 공간) 복사한다. */
function moveFile(from: string, to: File): void {
  try {
    new File(from).moveSync(to);
  } catch {
    new File(from).copySync(to);
  }
}

/**
 * 촬영·선택한 영상을 기기 보관함으로 옮기고 업로드 대기 큐에 넣는다(A2.1 "기기에 저장 · 업로드 대기").
 * 5분을 넘는 길이는 여기서 거른다. 크기는 압축한 뒤 큐가 검사한다.
 */
export async function saveRecordingToLibrary(input: {
  uri: string;
  durationMs: number | null;
  owner: string;
  faceMosaic?: boolean;
}): Promise<SaveOutcome> {
  if (input.durationMs !== null && input.durationMs > VIDEO_MAX_MS) return { kind: 'rejected', code: 'video_too_long' };
  if (fileSize(input.uri) <= 0) return { kind: 'rejected', code: 'video_empty' };
  const id = `lib-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
  try {
    const saved = new File(libraryDirectory(), `${id}.mp4`);
    moveFile(input.uri, saved);
    const entry = await instance().enqueue({
      id,
      owner: input.owner,
      requestId: newRequestId(),
      uri: saved.uri,
      contentType: 'video/mp4',
      durationMs: input.durationMs,
      createdAt: Date.now(),
      faceMosaic: input.faceMosaic ?? false,
    });
    void flushLibraryUploads(input.owner);
    return { kind: 'queued', entry };
  } catch {
    return { kind: 'rejected', code: 'save_failed' };
  }
}

/** 밀린 업로드를 올린다. 실패한 것은 까닭과 함께 남아 다음에 다시 시도한다 — 던지지 않는다. */
export async function flushLibraryUploads(owner: string): Promise<void> {
  await instance().flush(owner).catch(() => undefined);
}

/** 앱으로 돌아왔을 때 부른다. 연결이 끊겨 멈춘 영상이 있으면 이어 올린다. 다른 까닭의 실패는 배우가 다시 시도하거나 앱을 켤 때 올린다. */
export async function resumeLibraryUploads(owner: string): Promise<void> {
  const waiting = await pendingLibraryUploads(owner).catch(() => []);
  if (waiting.some((entry) => entry.status === 'queued')) await flushLibraryUploads(owner);
}

export async function pendingLibraryUploads(owner: string): Promise<QueuedVideo[]> {
  return (await instance().pending(owner)).map((entry) => ({ ...entry, uri: currentUri(entry.uri) }));
}

export function removePendingUpload(id: string): Promise<void> {
  return instance().remove(id);
}
