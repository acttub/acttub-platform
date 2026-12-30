/**
 * 녹음 올리기 큐(reading.recording). 내 차례가 끝나면 파일과 요청 id 를 여기에 넣고, 회차의 진행과 분리해 하나씩
 * 올린다. 올리기 실패(오프라인, 503 변환 실패)면 파일과 요청 id 를 들고 있다가 다시 시도하고, 회차가 끝난 뒤에도·
 * 앱을 다시 열어도 큐가 남는다(AsyncStorage). 7일 지난 파일은 버린다. 같은 요청 id 의 재전송은 서버가 같은
 * 결과로 답한다(멱등). 404(대본·회차가 지워짐)·422(한도·구간 밖 줄)·403 은 다시 보내도 같아 버린다.
 *
 * 녹음마다 넣은 계정(owner)을 적어 지금 로그인한 사람의 것만 올리고 센다 — 다른 사람이 남긴 녹음은 그 사람이 다시
 * 로그인하거나 7일이 지날 때까지 둔다. owner 가 없는 옛 항목은 지금 사람의 것으로 본다.
 *
 * 네이티브 모듈 없이 성립하도록 저장소·올리기·파일 삭제를 넣어 받는다.
 */
import type { DeviceStorage } from '../device-storage.ts';
import { DAY_MS } from '../kst.ts';
import { dropStale, sendStored, storedList } from '../stored-queue.ts';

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

export type RecordingQueueDependencies = {
  storage: DeviceStorage;
  upload: (entry: QueuedRecording) => Promise<unknown>;
  /** 없는 파일이어도 던지지 않는다. */
  deleteFile: (uri: string) => Promise<void>;
  /** 지금 로그인한 계정. */
  owner?: () => string | null;
  now?: () => number;
  /** 큐에 넣거나 뺀 뒤. */
  onChange?: () => void;
};

export type FlushResult = { sent: number; dropped: number; failed: number };

export function createRecordingQueue(deps: RecordingQueueDependencies) {
  const now = deps.now ?? Date.now;
  let flushing: Promise<FlushResult> | null = null;
  const list = storedList<QueuedRecording>(deps.storage, RECORDING_QUEUE_KEY, deps.onChange);
  const mine = (entry: QueuedRecording) => !entry.owner || entry.owner === deps.owner?.();

  async function runFlush(): Promise<FlushResult> {
    const { stale } = await dropStale(await list.read(), now() - RECORDING_QUEUE_TTL_MS, deps.deleteFile);
    if (stale.length > 0) {
      const ids = new Set(stale.map((e) => e.requestId));
      await list.change((entries) => entries.filter((e) => !ids.has(e.requestId)));
    }
    const { sent, dropped, kept } = await sendStored(list, {
      id: (e) => e.requestId,
      mine,
      send: deps.upload,
      onRemoved: (e) => deps.deleteFile(e.uri).catch(() => undefined),
    });
    return { sent, dropped: dropped + stale.length, failed: kept };
  }

  return {
    async enqueue(entry: Omit<QueuedRecording, 'owner'>): Promise<void> {
      const owner = deps.owner?.();
      await list.change((entries) => [...entries.filter((e) => e.requestId !== entry.requestId), { ...entry, ...(owner ? { owner } : {}) }]);
    },
    /** 한 번에 하나씩만 돈다. 도는 중에 부르면 그 결과를 함께 기다린다. */
    flush(): Promise<FlushResult> {
      if (flushing) return flushing;
      flushing = runFlush().finally(() => {
        flushing = null;
      });
      return flushing;
    },
    /** 누구의 것이든 아직 못 올린 녹음 전부. 목록을 못 읽으면 던진다 — 빈 목록으로 알고 파일을 지우지 않게. */
    all(): Promise<QueuedRecording[]> {
      return list.change((entries) => entries);
    },
    /** 지금 로그인한 사람의 아직 못 올린 녹음. */
    async pending(): Promise<QueuedRecording[]> {
      return (await list.read()).filter(mine);
    },
  };
}

export type RecordingQueue = ReturnType<typeof createRecordingQueue>;
