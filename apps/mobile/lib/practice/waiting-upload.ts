import AsyncStorage from '@react-native-async-storage/async-storage';

import { parseStoredObject } from '../device-settings.ts';
import type { VideoStart } from './start.ts';

/**
 * 「홈에서 기다리기」(SOMA-817, pen 「② 일반 홈 · 영상 올리는 중」·「⑧ 새 연습 · 영상 올리는 중」).
 *
 * 영상을 올리는 동안 새 연습 화면을 떠나도 홈 맨 위 카드가 진행을 보이고, 다 올라가면 거기서 코칭을 시작한다.
 * 업로드 자체는 보관함 큐(lib/library/library-runner)가 화면과 따로 돌린다 — 여기는 "올리는 중인 영상으로 코칭을
 * 시작하려던 뜻"(장면·막힘·이어하기·올리기 옵션)만 기기에 남긴다. 상태는 큐에서 매번 읽는다(hooks/use-library-video).
 */
export type WaitingUpload = VideoStart & {
  owner: string;
  /** 보관함 큐 항목 id. 확정된 영상 id 는 이것으로 찾는다(library-runner confirmedVideoFor). */
  pendingId: string;
  /** 같은 시작의 재시도는 같은 요청 id 라 회차가 하나만 생긴다. */
  requestId: string;
  savedAt: number;
};

const key = (owner: string) => 'acttub.waitingUpload:' + encodeURIComponent(owner);

function isWaiting(v: Record<string, unknown> | null): v is WaitingUpload {
  return (
    v !== null &&
    typeof v.owner === 'string' &&
    typeof v.pendingId === 'string' &&
    typeof v.requestId === 'string' &&
    typeof v.scene === 'object' &&
    v.scene !== null &&
    typeof v.blockage === 'object' &&
    v.blockage !== null
  );
}

export const waitingUploadStore = {
  async save(waiting: WaitingUpload): Promise<void> {
    await AsyncStorage.setItem(key(waiting.owner), JSON.stringify(waiting));
  },
  async load(owner: string): Promise<WaitingUpload | null> {
    const raw = await AsyncStorage.getItem(key(owner));
    if (raw === null) return null;
    const parsed = parseStoredObject(raw);
    if (isWaiting(parsed) && parsed.owner === owner) return parsed;
    // 깨졌거나 현재 계정의 기록이 아니면 이 키만 버린다. 읽기 자체가 실패했을 때는 지우지 않는다.
    await AsyncStorage.removeItem(key(owner));
    return null;
  },
  async clear(owner: string): Promise<void> {
    await AsyncStorage.removeItem(key(owner));
  },
};
