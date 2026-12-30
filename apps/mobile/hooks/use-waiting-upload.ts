import { useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';

import { useFocusRefresh } from '@/hooks/use-focus-refresh';
import { readLibraryVideo, type LibraryVideo } from '@/hooks/use-library-video';
import { useAuth } from '@/lib/auth';
import { createChangeListeners } from '@/lib/home-changes';
import { flushLibraryUploads, onLibraryChange, pendingLibraryUploads, removePendingUpload } from '@/lib/library/library-runner';
import { resolveStartFailure, startWithVideo } from '@/lib/practice/start-session';
import type { Practice } from '@/lib/practice/types';
import { waitingUploadStore, type WaitingUpload } from '@/lib/practice/waiting-upload';
import { runTask } from '@/lib/run-task';

const changes = createChangeListeners();

/** 새 연습 화면에서 「홈에서 기다리기」를 누를 때 남긴다. */
export async function rememberWaitingUpload(waiting: WaitingUpload): Promise<void> {
  await waitingUploadStore.save(waiting);
  changes.notify();
}

export async function forgetWaitingUpload(owner: string): Promise<void> {
  await waitingUploadStore.clear(owner);
  changes.notify();
}

/**
 * 새 연습과 대기 카드 모두 한 번에 한 회차만 시작한다. 같은 묶음에 열린 회차가 있으면 그 대화로 간다.
 * 영상 없이 시작할 때의 문구와 화면 이동 방식(교체·쌓기)은 부른 쪽이 정한다.
 */
export function usePracticeStart() {
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [limited, setLimited] = useState(false);

  const run = useCallback(async (
    begin: () => Promise<Practice>,
    open: (id: string, existing: boolean) => void | Promise<void>,
    rootId?: string,
    fallback?: string,
  ) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError(null);
    await runTask(
      async () => {
        const practice = await begin();
        await open(practice.id, false);
      },
      async (error) => {
        const next = await resolveStartFailure(error, rootId ?? null, fallback);
        if (next.go === 'coach') await open(next.practiceId, true);
        else if (next.go === 'pro') setLimited(true);
        else setError(next.text);
      },
      () => {
        lock.current = false;
        setBusy(false);
      },
    );
  }, []);

  return { run, error, setError, busy, limited, closeLimit: () => setLimited(false) };
}

export type WaitingCard = {
  pendingId: string;
  /** 코칭을 시작하려던 뜻. 없으면 기다리던 화면이 없는 영상이 7일 동안 못 올라간 것이다 — 알리기만 한다. */
  waiting: WaitingUpload | null;
  video: Exclude<LibraryVideo, { state: 'missing' }>;
};

async function readCard(owner: string): Promise<WaitingCard | null> {
  const waiting = await waitingUploadStore.load(owner);
  if (waiting) {
    const video = await readLibraryVideo(owner, waiting.pendingId);
    if (video.state !== 'missing') return { pendingId: waiting.pendingId, waiting, video };
    await waitingUploadStore.clear(owner);
  }
  const expired = (await pendingLibraryUploads(owner)).find((entry) => entry.lastError === 'expired');
  return expired ? { pendingId: expired.id, waiting: null, video: { state: 'failed', error: 'expired' } } : null;
}

/**
 * 홈 맨 위 「영상 올리는 중」 카드의 상태. 큐(onLibraryChange)와 기기 기록을 구독한다. 올리기 큐는 진행률을 주지 않아
 * 단계(올리는 중·완료·실패)로만 보인다.
 */
export function useWaitingUpload() {
  const router = useRouter();
  const { user } = useAuth();
  const owner = user?.id ?? null;
  const [card, setCard] = useState<WaitingCard | null>(null);
  const { run, error, setError, busy, limited, closeLimit } = usePracticeStart();

  const refreshQuietly = useCallback(async () => {
    if (!owner) return setCard(null);
    await readCard(owner).then(setCard, () => undefined);
  }, [owner]);
  useFocusRefresh(refreshQuietly);
  useEffect(() => {
    const unsubscribe = changes.subscribe(refreshQuietly);
    const off = onLibraryChange(refreshQuietly);
    return () => {
      unsubscribe();
      off();
    };
  }, [refreshQuietly]);

  /** 실패한 올리기를 다시 민다. */
  const retry = useCallback(async () => {
    if (!owner) return;
    setError(null);
    await flushLibraryUploads(owner);
    await refreshQuietly();
  }, [owner, refreshQuietly, setError]);

  /** 다 올라간 영상으로 코칭을 시작하고 대화로 들어간다. */
  const begin = useCallback(async () => {
    if (!card?.waiting || card.video.state !== 'ready') return;
    const { waiting, video } = card;
    await run(
      () => startWithVideo(waiting.owner, { requestId: waiting.requestId, videoId: video.videoId }, waiting),
      async (practiceId) => {
        await forgetWaitingUpload(waiting.owner);
        router.push({ pathname: '/coach', params: { practiceId } });
      },
      waiting.continueFrom?.rootId,
    );
  }, [card, router, run]);

  /** 다시 올릴 수 없는 영상을 버리고 카드를 닫는다. */
  const dismiss = useCallback(async () => {
    if (!card || !owner) return;
    await removePendingUpload(card.pendingId).catch(() => undefined);
    await forgetWaitingUpload(owner);
  }, [card, owner]);

  return { card, error, busy, limited, closeLimit, retry, begin, dismiss };
}
