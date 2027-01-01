import AsyncStorage from '@react-native-async-storage/async-storage';

import { DAY_MS } from '@/lib/kst';
import { saveProgress } from '@/lib/reading/store';
import type { ProgressBody } from '@/lib/reading/types';
import { sendStored, storedList } from '@/lib/stored-queue';
import { getStoredUser } from '@/lib/token-store';

/**
 * 끝까지 읽은 회차의 완료 저장을 기기에 적어 둔다(reading.session). 끊긴 채 끝내고 앱을 끄면 완료가 사라져 연습 횟수와
 * 연속일에서 빠졌다. 중간 위치는 몇 줄 다시 읽으면 되므로 적지 않는다. 진행 저장 큐가 보내기 전에 적고 닿으면 지우며, 그
 * 회차를 다시 열어도 지운다(progress-queue). 남은 것은 게이트를 지날 때 보낸다 — 그사이 다른 기기에서 더 나아간 회차면 서버가
 * 무시하고, 그것이 배우의 마지막 뜻이라 다시 보내지 않는다.
 */
type CompletionSave = { sessionId: string; body: ProgressBody; createdAt: number; owner?: string };

export const COMPLETION_SAVES_KEY = 'acttub.reading.completionSaves';
const TTL_MS = 7 * DAY_MS;

const saves = storedList<CompletionSave>(AsyncStorage, COMPLETION_SAVES_KEY);
const currentUser = () => getStoredUser()?.id;

/** 회차 하나의 자리. 기기에 못 적어도 진행을 막지 않는다. */
export function completionSaveOf(sessionId: string): { keep: (body: ProgressBody) => void; clear: () => void } {
  const others = (list: CompletionSave[]) => list.filter((s) => s.sessionId !== sessionId);
  return {
    keep: (body) => {
      const entry = { sessionId, body, createdAt: Date.now(), owner: currentUser() };
      void saves.change((list) => [...others(list), entry]).catch(() => undefined);
    },
    clear: () => {
      void saves.change((list) => (list.some((s) => s.sessionId === sessionId) ? others(list) : list)).catch(() => undefined);
    },
  };
}

/** 게이트를 지난 뒤 못 보낸 완료 저장을 보낸다. 7일 지난 것은 버린다. */
export async function flushCompletionSaves(): Promise<void> {
  const oldest = Date.now() - TTL_MS;
  await saves.change((list) => (list.some((s) => s.createdAt < oldest) ? list.filter((s) => s.createdAt >= oldest) : list));
  await sendStored(saves, {
    id: (s) => s.sessionId,
    mine: (s) => !s.owner || s.owner === currentUser(),
    send: (s) => saveProgress(s.sessionId, s.body),
  });
}
