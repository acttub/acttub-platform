import AsyncStorage from '@react-native-async-storage/async-storage';

import { parseStoredObject } from './device-settings.ts';
import { ANALYSIS_SCHEMA_VERSION, type PendingAnalysisHandle, type PendingAnalysisRecord } from './pending-analysis.ts';

const KEY_PREFIX = 'acttub.pendingAnalysis:';

function isRecord(value: Record<string, unknown> | null): value is PendingAnalysisRecord {
  return (
    value?.schemaVersion === ANALYSIS_SCHEMA_VERSION &&
    typeof value.owner === 'string' &&
    typeof value.practice_id === 'string'
  );
}

/** 기다리는 분석을 회차마다 한 칸에 적는다. 앱을 다시 켜면 마지막에 기다리던 회차로 돌아간다. */
export const pendingAnalysisStore = {
  async save(owner: string, practiceId: string): Promise<PendingAnalysisHandle> {
    // 회차 id 가 두 번 드는 것은 옛 앱의 키 모양이다. 같아야 옛 기록을 덮어쓴다.
    const id = encodeURIComponent(practiceId);
    const handle = {
      key: `${KEY_PREFIX}${encodeURIComponent(owner)}:${id}:${id}`,
      record: { schemaVersion: ANALYSIS_SCHEMA_VERSION, owner, practice_id: practiceId, saved_at: Date.now() },
    };
    await AsyncStorage.setItem(handle.key, JSON.stringify(handle.record));
    return handle;
  },

  async remove(handle: PendingAnalysisHandle): Promise<void> {
    await AsyncStorage.removeItem(handle.key);
  },

  async loadForOwner(owner: string): Promise<PendingAnalysisHandle | null> {
    const keys = (await AsyncStorage.getAllKeys()).filter((key) => key.startsWith(KEY_PREFIX));
    const current: PendingAnalysisHandle[] = [];
    const discard: string[] = [];

    for (const key of keys) {
      const raw = await AsyncStorage.getItem(key);
      if (raw === null) continue;
      const parsed = parseStoredObject(raw);
      if (!isRecord(parsed)) {
        discard.push(key);
        continue;
      }
      if (parsed.owner !== owner) continue;
      current.push({ key, record: parsed });
    }

    current.sort((a, b) => (b.record.saved_at ?? 0) - (a.record.saved_at ?? 0));
    discard.push(...current.slice(1).map(({ key }) => key));
    await Promise.all(discard.map((key) => AsyncStorage.removeItem(key)));
    return current[0] ?? null;
  },
};
