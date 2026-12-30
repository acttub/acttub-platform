/** 2 = 0.1.0 회차(practice) 기록. 옛 세션 기록(1)은 읽지 않고 버린다. */
export const ANALYSIS_SCHEMA_VERSION = 2;

const KEY_PREFIX = 'acttub.pendingAnalysis:';

export type PendingAnalysisRecord = {
  schemaVersion: number;
  owner: string;
  practice_id: string;
  /** 기다리기 시작한 시각. 시각을 적지 않던 옛 기록에는 없고, 가장 오래된 것으로 본다. */
  saved_at?: number;
};

export type PendingAnalysisHandle = {
  key: string;
  record: PendingAnalysisRecord;
};

export type PendingAnalysisStorage = {
  getAllKeys: () => Promise<readonly string[]>;
  getItem: (key: string) => Promise<string | null>;
  setItem: (key: string, value: string) => Promise<void>;
  removeItem: (key: string) => Promise<void>;
};

function isRecord(value: unknown): value is PendingAnalysisRecord {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return false;
  const candidate = value as Partial<PendingAnalysisRecord>;
  return (
    typeof candidate.schemaVersion === 'number' &&
    typeof candidate.owner === 'string' &&
    typeof candidate.practice_id === 'string'
  );
}

/** 기다리는 분석을 회차마다 한 칸에 적는다. 앱을 다시 켜면 마지막에 기다리던 회차로 돌아간다. */
export function createPendingAnalysisStore(storage: PendingAnalysisStorage, now: () => number = Date.now) {
  async function save(owner: string, practiceId: string): Promise<PendingAnalysisHandle> {
    // 회차 id 가 두 번 드는 것은 옛 앱의 키 모양이다. 같아야 옛 기록을 덮어쓴다.
    const id = encodeURIComponent(practiceId);
    const handle = {
      key: `${KEY_PREFIX}${encodeURIComponent(owner)}:${id}:${id}`,
      record: { schemaVersion: ANALYSIS_SCHEMA_VERSION, owner, practice_id: practiceId, saved_at: now() },
    };
    await storage.setItem(handle.key, JSON.stringify(handle.record));
    return handle;
  }

  async function remove(handle: PendingAnalysisHandle): Promise<void> {
    await storage.removeItem(handle.key);
  }

  async function loadForOwner(owner: string): Promise<PendingAnalysisHandle | null> {
    const keys = (await storage.getAllKeys()).filter((key) => key.startsWith(KEY_PREFIX));
    const current: PendingAnalysisHandle[] = [];
    const discard: string[] = [];

    for (const key of keys) {
      const raw = await storage.getItem(key);
      if (raw === null) continue;
      let parsed: unknown;
      try {
        parsed = JSON.parse(raw);
      } catch {
        discard.push(key);
        continue;
      }
      if (!isRecord(parsed) || parsed.schemaVersion !== ANALYSIS_SCHEMA_VERSION) {
        discard.push(key);
        continue;
      }
      if (parsed.owner !== owner) continue;
      current.push({ key, record: parsed });
    }

    current.sort((a, b) => (b.record.saved_at ?? 0) - (a.record.saved_at ?? 0));
    discard.push(...current.slice(1).map(({ key }) => key));
    await Promise.all(discard.map((key) => storage.removeItem(key)));
    return current[0] ?? null;
  }

  return {
    save,
    remove,
    loadForOwner,
  };
}
