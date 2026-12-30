import AsyncStorage from '@react-native-async-storage/async-storage';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';

import { readLibraryVideo, type LibraryVideo } from '@/hooks/use-library-video';
import { useAuth } from '@/lib/auth';
import { flushLibraryUploads, onLibraryChange, pendingLibraryUploads, removePendingUpload } from '@/lib/library/library-runner';
import { resolveStartFailure, startWithVideo } from '@/lib/practice/start-session';
import { createWaitingUploadStore, type WaitingUpload } from '@/lib/practice/waiting-upload';

const store = createWaitingUploadStore(AsyncStorage);
const listeners = new Set<() => void>();
const notify = () => listeners.forEach((fn) => fn());

/** 새 연습 화면에서 「홈에서 기다리기」를 누를 때 남긴다. */
export async function rememberWaitingUpload(waiting: WaitingUpload): Promise<void> {
  await store.save(waiting);
  notify();
}

export async function forgetWaitingUpload(owner: string): Promise<void> {
  await store.clear(owner);
  notify();
}

export type WaitingCard = {
  pendingId: string;
  /** 코칭을 시작하려던 뜻. 없으면 기다리던 화면이 없는 영상이 7일 동안 못 올라간 것이다 — 알리기만 한다. */
  waiting: WaitingUpload | null;
  video: Exclude<LibraryVideo, { state: 'missing' }>;
};

async function readCard(owner: string): Promise<WaitingCard | null> {
  const waiting = await store.load(owner);
  if (waiting) {
    const video = await readLibraryVideo(owner, waiting.pendingId);
    if (video.state !== 'missing') return { pendingId: waiting.pendingId, waiting, video };
    await store.clear(owner);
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
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  /** 무료 한도를 다 썼다 — 카드가 한도 안내를 띄운다. */
  const [limited, setLimited] = useState(false);
  const lock = useRef(false);

  const refresh = useCallback(async () => {
    setCard(owner ? await readCard(owner) : null);
  }, [owner]);

  useFocusEffect(
    useCallback(() => {
      void refresh().catch(() => undefined);
    }, [refresh]),
  );
  useEffect(() => {
    const run = () => void refresh().catch(() => undefined);
    listeners.add(run);
    const off = onLibraryChange(run);
    return () => {
      listeners.delete(run);
      off();
    };
  }, [refresh]);

  /** 실패한 올리기를 다시 민다. */
  const retry = useCallback(async () => {
    if (!owner) return;
    setError(null);
    await flushLibraryUploads(owner);
    await refresh().catch(() => undefined);
  }, [owner, refresh]);

  /** 다 올라간 영상으로 코칭을 시작하고 대화로 들어간다. */
  const begin = useCallback(async () => {
    if (!card?.waiting || card.video.state !== 'ready' || lock.current) return;
    lock.current = true;
    setBusy(true);
    setError(null);
    const { waiting, video } = card;
    const open = async (practiceId: string) => {
      await forgetWaitingUpload(waiting.owner);
      router.push({ pathname: '/coach', params: { practiceId } });
    };
    try {
      const practice = await startWithVideo(waiting.owner, { requestId: waiting.requestId, videoId: video.videoId }, waiting);
      await open(practice.id);
    } catch (e) {
      const next = await resolveStartFailure(e, waiting.continueFrom?.rootId ?? null);
      if (next.go === 'coach') await open(next.practiceId);
      else if (next.go === 'pro') setLimited(true);
      else setError(next.text);
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }, [card, router]);

  /** 다시 올릴 수 없는 영상을 버리고 카드를 닫는다. */
  const dismiss = useCallback(async () => {
    if (!card || !owner) return;
    await removePendingUpload(card.pendingId).catch(() => undefined);
    await forgetWaitingUpload(owner);
  }, [card, owner]);

  return { card, error, busy, limited, closeLimit: () => setLimited(false), retry, begin, dismiss };
}
