import AsyncStorage from '@react-native-async-storage/async-storage';
import { File } from 'expo-file-system';

import { deleteDeviceFile, discardDeviceFiles, keepDeviceFile, listRecordingFiles } from '@/lib/account-files';
import { api } from '@/lib/api';
import { normalizeWavBytes } from '@/lib/reading/loudness';
import { checkRecordingFile, fileNameFor } from '@/lib/reading/recording-plan';
import { createRecordingQueue, type QueuedRecording, type RecordingQueue } from '@/lib/reading/recording-queue';
import type { SessionDetail } from '@/lib/reading/types';
import { getStoredUser } from '@/lib/token-store';

/**
 * 녹음 올리기 큐의 실행 배선(reading.recording). 무엇을 언제 올리고 버리는지는 recording-queue 가 정하고,
 * 여기는 저장소·API·파일 삭제를 넣어 준다. 회차가 끝난 뒤에도, 앱을 다시 열어도(게이트 통과 뒤 flush) 이어서 올린다.
 */
let queue: RecordingQueue | null = null;
const listeners = new Set<(pending: number) => void>();

function instance(): RecordingQueue {
  if (queue) return queue;
  queue = createRecordingQueue({
    storage: AsyncStorage,
    upload: (entry: QueuedRecording) =>
      api.uploadReadingRecording(entry.sessionId, {
        request_id: entry.requestId,
        line_id: entry.lineId,
        attempt_no: entry.attemptNo,
        duration_ms: entry.durationMs,
        transcript: entry.transcript,
        transcript_source: entry.transcriptSource,
        audio: { name: fileNameFor(entry.contentType), type: entry.contentType, bytes: () => new File(entry.uri).bytes() },
      }),
    // 파일은 넣을 때 장부에 적혀 있다(enqueueLineRecording) — 지우면서 장부에서도 뺀다.
    deleteFile: (uri) => discardDeviceFiles([uri]),
    owner: () => getStoredUser()?.id ?? null,
    onChange: () => void notify(),
  });
  return queue;
}

async function notify(): Promise<void> {
  const pending = (await instance().pending()).length;
  for (const fn of listeners) fn(pending);
}

export function onRecordingQueueChange(fn: (pending: number) => void): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

/**
 * 회차마다 줄별로 지금까지 쓴 가장 큰 시도 번호. 서버는 저장된 번호보다 커야 새 녹음으로 받으므로, 이어 한 회차는 1부터 다시
 * 세지 않는다. 서버에 있는 녹음, 아직 못 올린 녹음, 이 앱이 켜진 동안 붙인 번호를 함께 본다 — 회차를 받아 온 뒤에 올라간
 * 녹음은 앞의 둘에 없다. 돌려준 객체에 번호를 적으면 다음에 같은 회차를 열 때 이어진다.
 */
const attemptsBySession = new Map<string, Record<string, number>>();

export function recordingAttempts(session: Pick<SessionDetail, 'id' | 'recordings'>): Record<string, number> {
  const used = attemptsBySession.get(session.id) ?? {};
  attemptsBySession.set(session.id, used);
  const see = (lineId: string, attemptNo: number) => {
    used[lineId] = Math.max(used[lineId] ?? 0, attemptNo);
  };
  for (const r of session.recordings ?? []) see(r.line_id, r.attempt_no);
  void instance()
    .pending()
    .then((list) => list.forEach((e) => e.sessionId === session.id && see(e.lineId, e.attemptNo)));
  return used;
}

export type LineRecordingInput = Omit<QueuedRecording, 'createdAt' | 'owner'>;

export type EnqueueOutcome = { kind: 'queued' } | { kind: 'rejected'; reason: 'too_large' | 'too_long' | 'empty' | 'missing' };

/**
 * 내 차례가 끝난 줄의 녹음을 큐에 넣고 올리기를 시작한다. 10,000,000바이트를 넘거나 비어 있으면 보내지 않고
 * 파일을 지운다("이 줄 녹음은 너무 길어 저장하지 않았어요"). 올리기는 진행을 막지 않는다.
 */
export async function enqueueLineRecording(input: LineRecordingInput): Promise<EnqueueOutcome> {
  let byteSize = 0;
  try {
    const file = new File(input.uri);
    byteSize = file.exists ? (file.size ?? 0) : 0;
  } catch {
    byteSize = 0;
  }
  if (byteSize === 0) {
    await deleteDeviceFile(input.uri).catch(() => undefined);
    return { kind: 'rejected', reason: 'missing' };
  }
  const check = checkRecordingFile({ byteSize, durationMs: input.durationMs, contentType: input.contentType });
  if (!check.ok) {
    await deleteDeviceFile(input.uri).catch(() => undefined);
    return { kind: 'rejected', reason: check.reason };
  }
  await normalizeRecordingFile(input.uri, input.contentType);
  // 올리기 전에 탈퇴해도 지울 수 있게 장부에 먼저 적는다(account.withdraw).
  await keepDeviceFile(input.uri);
  await instance().enqueue({ ...input, createdAt: Date.now() });
  void flushRecordingUploads().catch(() => undefined);
  return { kind: 'queued' };
}

/**
 * 인식기가 남긴 WAV 녹음은 작게 들려(평균 -30~-40dB) 올리기 전에 세기를 맞춘다(SOMA-664). 못 읽거나 WAV 가 아니면
 * 그대로 올린다 — 소리 크기 때문에 녹음을 잃지 않는다.
 */
async function normalizeRecordingFile(uri: string, contentType: string): Promise<void> {
  if (!/wav/i.test(contentType)) return;
  try {
    const file = new File(uri);
    const bytes = await file.bytes();
    const louder = normalizeWavBytes(bytes, { maxGain: 6 });
    if (louder !== bytes) file.writeSync(louder);
  } catch {
    // 그대로 둔다
  }
}

/** 밀린 녹음을 올린다. 실패한 것은 남아 다음에 다시 시도한다. */
export async function flushRecordingUploads(): Promise<void> {
  await instance().flush();
}

const fileName = (uri: string) => uri.slice(uri.lastIndexOf('/') + 1);

/**
 * 앱을 켤 때 부른다 — 읽는 도중에 앱이 꺼져 큐에 넣지 못한 녹음 조각을 지운다. 아직 못 올린 녹음은 누구의 것이든 둔다.
 * 큐를 못 읽으면 던져서 아무것도 지우지 않는다.
 */
export async function sweepRecordingFiles(): Promise<void> {
  const files = await listRecordingFiles();
  if (files.length === 0) return;
  const waiting = new Set((await instance().all()).map((entry) => fileName(entry.uri)));
  await Promise.allSettled(files.filter((uri) => !waiting.has(fileName(uri))).map(deleteDeviceFile));
}

/** 완료 화면이 떠 있는 동안 못 올린 녹음을 다시 보내는 간격. */
export const RECORDING_RETRY_MS = 5_000;

/**
 * 밀린 녹음을 RECORDING_RETRY_MS 마다 다시 보낸다. 돌려준 함수로 멈춘다. 큐는 한 번에 하나씩만 돌아, 앞 올리기가
 * 길어지면 새로 보내지 않고 그 결과를 함께 기다린다 — 같은 요청 id 를 겹쳐 보내지 않는다.
 */
export function retryRecordingUploads(): () => void {
  const timer = setInterval(() => void flushRecordingUploads().catch(() => undefined), RECORDING_RETRY_MS);
  return () => clearInterval(timer);
}

export function pendingRecordingUploads(): Promise<number> {
  return instance()
    .pending()
    .then((list) => list.length);
}
