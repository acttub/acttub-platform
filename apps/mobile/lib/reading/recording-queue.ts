/**
 * 녹음 올리기 큐(reading.recording). 내 차례가 끝나면 파일과 요청 id 를 여기에 넣고, 회차의 진행과 분리해 하나씩
 * 올린다. 올리기 실패(오프라인, 503 변환 실패)면 파일과 요청 id 를 들고 있다가 다시 시도하고, 회차가 끝난 뒤에도·
 * 앱을 다시 열어도 큐가 남는다(AsyncStorage). 7일 지난 파일은 버린다. 같은 요청 id 의 재전송은 서버가 같은
 * 결과로 답한다(멱등). 404(대본·회차가 지워짐)·422(한도·구간 밖 줄)·403 은 다시 보내도 같아 버린다.
 *
 * 녹음마다 넣은 계정(owner)을 적어 지금 로그인한 사람의 것만 올리고 센다 — 다른 사람이 남긴 녹음은 그 사람이 다시
 * 로그인하거나 7일이 지날 때까지 둔다. owner 가 없는 옛 항목은 지금 사람의 것으로 본다.
 */
import AsyncStorage from '@react-native-async-storage/async-storage';
import { File } from 'expo-file-system';

import { discardDeviceFiles } from '@/lib/account-files';
import { api } from '@/lib/api';
import { getStoredUser } from '@/lib/token-store';
import { DAY_MS } from '../kst.ts';
import { dropStale, sendStored, storedList } from '../stored-queue.ts';
import { fileNameFor } from './recording-plan.ts';

export const RECORDING_QUEUE_KEY = 'acttub.reading.recordingQueue';
export const RECORDING_QUEUE_TTL_MS = 7 * DAY_MS;

export type QueuedRecording = {
  requestId: string;
  sessionId: string;
  lineId: string;
  attemptNo: number;
  uri: string;
  contentType: string;
  durationMs: number;
  transcript: string | null;
  transcriptSource: 'stt' | 'none';
  createdAt: number;
  owner?: string;
};

const listeners = new Set<(pending: number) => void>();
const list = storedList<QueuedRecording>(AsyncStorage, RECORDING_QUEUE_KEY, () => void notify());
const mine = (entry: QueuedRecording) => !entry.owner || entry.owner === getStoredUser()?.id;
// 파일은 넣을 때 장부에 적었다. 지우면서 장부에서도 뺀다.
const deleteFile = (uri: string) => discardDeviceFiles([uri]);

async function notify(): Promise<void> {
  const pending = (await recordingQueue.pending()).length;
  for (const fn of listeners) fn(pending);
}

export function onRecordingQueueChange(fn: (pending: number) => void): () => void {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

let flushing: ReturnType<typeof runFlush> | null = null;

async function runFlush() {
  const { stale } = await dropStale(await list.read(), Date.now() - RECORDING_QUEUE_TTL_MS, deleteFile);
  if (stale.length > 0) {
    const ids = new Set(stale.map((e) => e.requestId));
    await list.change((entries) => entries.filter((e) => !ids.has(e.requestId)));
  }
  const { sent, dropped, kept } = await sendStored(list, {
    id: (entry) => entry.requestId,
    mine,
    send: (entry) =>
      api.uploadReadingRecording(entry.sessionId, {
        request_id: entry.requestId,
        line_id: entry.lineId,
        attempt_no: entry.attemptNo,
        duration_ms: entry.durationMs,
        transcript: entry.transcript,
        transcript_source: entry.transcriptSource,
        audio: { name: fileNameFor(entry.contentType), type: entry.contentType, bytes: () => new File(entry.uri).bytes() },
      }),
    onRemoved: (entry) => deleteFile(entry.uri).catch(() => undefined),
  });
  return { sent, dropped: dropped + stale.length, failed: kept };
}

export const recordingQueue = {
  async enqueue(entry: Omit<QueuedRecording, 'owner'>) {
    const owner = getStoredUser()?.id;
    await list.change((entries) => [...entries.filter((e) => e.requestId !== entry.requestId), { ...entry, ...(owner ? { owner } : {}) }]);
  },
  /** 한 번에 하나씩만 돈다. 도는 중에 부르면 그 결과를 함께 기다린다. */
  flush() {
    flushing ??= runFlush().finally(() => {
      flushing = null;
    });
    return flushing;
  },
  /** 누구의 것이든 아직 못 올린 녹음 전부. 목록을 못 읽으면 던진다 — 빈 목록으로 알고 파일을 지우지 않게. */
  all() {
    return list.change((entries) => entries);
  },
  async pending() {
    return (await list.read()).filter(mine);
  },
};
