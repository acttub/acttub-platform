/**
 * 보관함 업로드 대기 큐(practice.record). 촬영이 끝나면 기기에 먼저 저장하고 여기 넣어 서버로 올린다 — 올릴 자리
 * 받기 · 올리기 · 마무리 세 단계를 지나면 videos 행(보관함 저장)이 생긴다. 큐는 저장소에 남아 앱을 다시 열어도
 * 이어 올린다.
 *
 * - 자리 번호가 남아 있으면 마무리부터 부른다. 다 올라간 뒤 답만 못 받았으면 그것으로 끝난다.
 * - 서버가 그 자리로는 끝낼 수 없다고 하면(파일이 없음, 자리 만료·없음) 새 요청 id 로 처음부터 다시 올린다.
 * - 어떤 오류도 영상 파일을 지우지 않는다. 실패는 까닭과 함께 남고 화면이 보여 준다.
 * - 파일을 지우는 것은 둘뿐이다: 사용자가 버렸을 때(remove), 7일 동안 못 올렸을 때(까닭 `expired` 로 남아 화면이 알린다).
 *
 * 큐는 계정별이다(owner). 압축·크기 재기(prepare)·API·파일 삭제는 넣어 받는다 — 네이티브 없이 성립한다.
 */
import { ApiError, NetworkError, RequestAbortError } from '../api-request.ts';
import type { DeviceStorage } from '../device-storage.ts';
import { DAY_MS } from '../kst.ts';
import { storedList } from '../stored-queue.ts';
import type { Video, VideoIntentResponse } from './types.ts';
import { videoErrorCodeOf } from './video-checks.ts';

export const LIBRARY_QUEUE_KEY = 'acttub.library.uploadQueue';
export const LIBRARY_QUEUE_TTL_MS = 7 * DAY_MS;

export type QueuedVideoStatus = 'queued' | 'uploading' | 'failed';

export type QueuedVideo = {
  /** 기기 안 항목 id */
  id: string;
  owner: string;
  requestId: string;
  /** 기기에 둔 영상. 올릴 때는 prepare 가 줄인 파일을 만든다. */
  uri: string;
  contentType: string;
  /** 기기가 잰 길이. 모르면 null — prepare 가 잰다. */
  durationMs: number | null;
  createdAt: number;
  /** 얼굴 가리기를 골랐다 — 마무리할 때 알려 서버가 원본을 미리 분석에 보내지 않게 한다. */
  faceMosaic?: boolean;
  /** 받은 자리. 올리기 전에 적으므로 파일이 다 올라갔다는 뜻은 아니다. */
  intentId: string | null;
  status: QueuedVideoStatus;
  /** 못 올린 까닭 — 서버·기기 검사의 코드, 오류 이름, 또는 7일이 지나 파일을 지웠다는 `expired`. */
  lastError: string | null;
};

export type PreparedUpload = { uri: string; byteSize: number; contentType: string; durationMs?: number | null };

export type UploadQueueDependencies = {
  storage: DeviceStorage;
  newRequestId: () => string;
  /** 지금 로그인한 계정인가. 영상은 넣은 계정으로만 올린다. */
  isSignedIn: (owner: string) => boolean;
  /** 올릴 파일을 만든다(압축·크기 검사). 한도를 넘으면 code 가 video_too_large·video_too_long 인 오류를 던진다. */
  prepare: (entry: QueuedVideo) => Promise<PreparedUpload>;
  intent: (entry: QueuedVideo, prepared: PreparedUpload) => Promise<VideoIntentResponse>;
  put: (uploadUrl: string, uri: string, contentType: string) => Promise<'uploaded' | 'cancelled'>;
  complete: (entry: QueuedVideo, intentId: string) => Promise<Video>;
  /** 올리려고 만든 임시 파일을 지운다. */
  cleanup: (prepared: PreparedUpload, entry: QueuedVideo) => Promise<void>;
  /** 없는 파일이어도 던지지 않는다. */
  deleteFile: (uri: string) => Promise<void>;
  /** 큐에서 빼기 전에 영상 id 를 적는다. 못 적으면 던진다 — 항목이 남아 다음에 다시 마무리한다(같은 영상이다). */
  onUploaded: (entry: QueuedVideo, video: Video) => Promise<void>;
  onChange?: () => void;
  now?: () => number;
};

function isConnection(error: unknown): boolean {
  return error instanceof NetworkError || error instanceof RequestAbortError || (error instanceof ApiError && error.status >= 500);
}

/** 이 자리로는 끝낼 수 없다 — 새 요청 id 로 처음부터 다시 올려야 한다. */
function needsNewIntent(error: unknown): boolean {
  const code = videoErrorCodeOf(error);
  if (code === 'video_not_ready' || code === 'upload_expired' || code === 'request_fingerprint_mismatch') return true;
  return error instanceof ApiError && error.status === 404;
}

/** 다시 올려 볼 수 있는 실패인가. 너무 크거나 긴 영상은 답이 같고, 7일이 지난 것은 파일이 없다. */
export function canRetryUpload(lastError: string | null): boolean {
  return lastError !== 'video_too_large' && lastError !== 'video_too_long' && lastError !== 'expired';
}

export function createUploadQueue(deps: UploadQueueDependencies) {
  const now = deps.now ?? Date.now;
  const flushing = new Map<string, Promise<void>>();
  /** 도는 중에 다시 불린 계정 — 그 사이 들어온 항목은 돌던 목록에 없으니 끝난 뒤 한 번 더 돈다(SOMA-734). */
  const rerun = new Set<string>();
  const list = storedList<QueuedVideo>(deps.storage, LIBRARY_QUEUE_KEY, deps.onChange);

  /** 그 계정의 항목(오래된 것부터). 계정을 주지 않으면 모두다. 못 읽으면 던진다 — 빈 목록으로 보면 화면이 영상을 잃은 것으로 안다. */
  const entries = async (owner?: string) => (await list.change((all) => all)).filter((e) => !owner || e.owner === owner);
  const patch = (id: string, change: Partial<QueuedVideo>) =>
    list.change((all) => all.map((e) => (e.id === id ? { ...e, ...change } : e)));

  /** 한 항목을 끝까지 올린다. 연결이 끊겼거나 계정이 바뀌었으면 false — 나머지도 다음 flush 로 미룬다. */
  async function uploadOne(entry: QueuedVideo): Promise<boolean> {
    let current = entry;
    let prepared: PreparedUpload | null = null;
    const update = async (change: Partial<QueuedVideo>) => {
      current = { ...current, ...change };
      await patch(entry.id, change);
    };
    /** 서버를 부르기 직전마다 본다. 압축하거나 올리는 사이 계정이 바뀌면 다음 사람의 보관함으로 갈 수 있다. */
    const assertOwner = () => {
      if (!deps.isSignedIn(entry.owner)) throw new RequestAbortError('cancelled');
    };
    try {
      await update({ status: 'uploading', lastError: null });
      for (let restarted = false; ; restarted = true) {
        try {
          let intentId = current.intentId;
          if (!intentId) {
            prepared ??= await deps.prepare(current);
            assertOwner();
            const intent = await deps.intent(current, prepared);
            intentId = intent.intent_id;
            await update({ intentId });
            assertOwner();
            if ((await deps.put(intent.upload_url, prepared.uri, prepared.contentType)) === 'cancelled') {
              await update({ status: 'queued' });
              return false;
            }
          }
          assertOwner();
          await deps.onUploaded(current, await deps.complete(current, intentId));
          await list.change((all) => all.filter((e) => e.id !== entry.id));
          return true;
        } catch (error) {
          if (restarted || !needsNewIntent(error)) throw error;
          await update({ requestId: deps.newRequestId(), intentId: null });
        }
      }
    } catch (error) {
      // 계정이 바뀌었으면 남은 것도 올리지 않는다. 그 계정으로 돌아오면 이어 올린다.
      const stopped = isConnection(error) || !deps.isSignedIn(entry.owner);
      const lastError = videoErrorCodeOf(error) ?? (error instanceof Error ? error.name : 'error');
      await update({ status: stopped ? 'queued' : 'failed', lastError });
      return !stopped;
    } finally {
      if (prepared) await deps.cleanup(prepared, entry).catch(() => undefined);
    }
  }

  /** 7일 동안 못 올린 영상의 파일을 지우고, 화면이 알릴 수 있게 항목은 남긴다. */
  async function expireStale(owner: string): Promise<void> {
    const cutoff = now() - LIBRARY_QUEUE_TTL_MS;
    let stale: QueuedVideo[] = [];
    await list.change((all) => {
      stale = all.filter((e) => e.owner === owner && e.lastError !== 'expired' && e.createdAt < cutoff);
      return stale.length === 0 ? all : all.map((e) => (stale.includes(e) ? { ...e, status: 'failed', lastError: 'expired' } : e));
    });
    await Promise.allSettled(stale.map((e) => deps.deleteFile(e.uri)));
  }

  async function runFlush(owner: string): Promise<void> {
    await expireStale(owner);
    for (const entry of (await entries(owner)).filter((e) => canRetryUpload(e.lastError))) {
      if (!(await uploadOne(entry))) return;
    }
  }

  return {
    async enqueue(entry: Omit<QueuedVideo, 'intentId' | 'status' | 'lastError'>): Promise<QueuedVideo> {
      const full: QueuedVideo = { ...entry, intentId: null, status: 'queued', lastError: null };
      await list.change((all) => [...all, full]);
      return full;
    },
    pending: entries,
    /** 사용자가 버린 영상 — 파일도 지운다. */
    async remove(id: string): Promise<void> {
      let target: QueuedVideo | undefined;
      await list.change((all) => {
        target = all.find((e) => e.id === id);
        return target ? all.filter((e) => e !== target) : all;
      });
      if (target) await deps.deleteFile(target.uri).catch(() => undefined);
    },
    /**
     * 계정별로 한 번에 하나씩만 돈다. 도는 중에 부르면 같은 결과를 기다리되, 돌던 것이 끝나면 한 번 더 돈다 — 돌기
     * 시작할 때 읽은 목록에 없는, 그 사이 들어온 영상이 「올리는 중」에 남지 않게(SOMA-734).
     */
    flush(owner: string): Promise<void> {
      const running = flushing.get(owner);
      if (running) {
        rerun.add(owner);
        return running;
      }
      const next = (async () => {
        do {
          rerun.delete(owner);
          await runFlush(owner);
        } while (rerun.has(owner));
      })().finally(() => flushing.delete(owner));
      flushing.set(owner, next);
      return next;
    },
  };
}

export type UploadQueue = ReturnType<typeof createUploadQueue>;
