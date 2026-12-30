import { errorCode, errorStatus } from './api-request.ts';
import type { DeviceStorage } from './device-storage.ts';

/**
 * 저장소 한 칸에 JSON 배열로 남기는 큐 목록. 깨졌거나 배열이 아니면 빈 목록으로 본다. 비면 칸을 지운다.
 * 목록은 `change` 로만 고친다 — 읽고, 바꾸고, 쓰는 일을 한 줄로 세워 겹친 두 바꾸기가 서로를 덮지 않는다.
 */
export function storedList<T>(storage: DeviceStorage, key: string, onChange?: () => void) {
  let tail: Promise<unknown> = Promise.resolve();

  function parse(raw: string | null): T[] {
    try {
      const list = raw ? (JSON.parse(raw) as unknown) : [];
      return Array.isArray(list) ? (list as T[]) : [];
    } catch {
      return [];
    }
  }

  async function write(list: T[]): Promise<void> {
    if (list.length === 0) await storage.removeItem(key);
    else await storage.setItem(key, JSON.stringify(list));
    onChange?.();
  }

  return {
    async read(): Promise<T[]> {
      try {
        return parse(await storage.getItem(key));
      } catch {
        return [];
      }
    },
    /**
     * 앞선 바꾸기가 끝난 뒤 지금 저장된 목록을 읽어 `fn` 이 돌려준 목록으로 바꾸고, 바뀐 목록을 준다. 받은 목록을 그대로
     * 돌려주면 쓰지 않는다. 저장소가 읽기나 쓰기에 실패하면 던진다 — 못 읽은 목록을 빈 목록으로 덮어쓰지 않는다.
     */
    change(fn: (list: T[]) => T[]): Promise<T[]> {
      const run = tail.then(async () => {
        const list = parse(await storage.getItem(key));
        const next = fn(list);
        if (next !== list) await write(next);
        return next;
      });
      tail = run.catch(() => undefined);
      return run;
    },
  };
}

/** 다시 보내도 답이 같은 실패(거절·없음·이미 닫힘)인가. 연결 끊김·로그인 만료·요청 한도·서버 오류는 다시 보내면 풀릴 수 있다. */
export function isPermanentFailure(error: unknown): boolean {
  return [400, 403, 404, 409, 410, 422].includes(errorStatus(error) ?? 0);
}

/** 이것 하나가 아니라 보내는 길이 막힌 실패(끊김·로그인 만료·요청 한도·서버가 닫힘)인가 — 뒤의 것도 같은 답이다. */
function isPathBlocked(error: unknown): boolean {
  const status = errorStatus(error);
  if (status === null || errorCode(error) === 'audio_conversion_failed') return false;
  return status === 0 || status === 401 || status === 429 || status >= 502;
}

/**
 * 적어 둔 것을 앞에서부터 하나씩 보낸다. 보낼 때마다 목록을 다시 읽어 그사이 넣거나 뺀 것을 따르고, 끝난 것은 그것만 뺀다.
 * 다시 보내면 될 실패는 두고 다음 것으로 넘어가 하나가 뒤를 막지 않게 하고, 길이 막혔으면 그만둔다. `mine` 이 아닌 것은
 * 건드리지 않는다. `kept` 는 보내지 못해 남은 내 것의 수다.
 */
export async function sendStored<T>(
  list: Pick<ReturnType<typeof storedList<T>>, 'read' | 'change'>,
  deps: { id: (item: T) => string; mine?: (item: T) => boolean; send: (item: T) => Promise<unknown>; onRemoved?: (item: T) => Promise<unknown> },
): Promise<{ sent: number; dropped: number; kept: number }> {
  const mine = deps.mine ?? (() => true);
  const tried = new Set<string>();
  const result = { sent: 0, dropped: 0 };
  for (;;) {
    const waiting = (await list.read()).filter(mine);
    const item = waiting.find((entry) => !tried.has(deps.id(entry)));
    if (!item) return { ...result, kept: waiting.length };
    tried.add(deps.id(item));
    try {
      await deps.send(item);
      result.sent += 1;
    } catch (error) {
      if (isPathBlocked(error)) return { ...result, kept: waiting.length };
      if (!isPermanentFailure(error)) continue;
      result.dropped += 1;
    }
    await list.change((entries) => entries.filter((entry) => deps.id(entry) !== deps.id(item)));
    await deps.onRemoved?.(item);
  }
}

/**
 * `cutoff` 보다 먼저 들어온 항목(`match`가 고른 것만)의 기기 파일을 지우고 목록에서 뺀다. 경계 시각과 같으면 남긴다.
 * 파일 지우기 실패는 무시한다 — 목록에서는 뺀다.
 */
export async function dropStale<T extends { createdAt: number; uri: string }>(
  list: T[],
  cutoff: number,
  deleteFile: (uri: string) => Promise<void>,
  match: (entry: T) => boolean = () => true,
): Promise<{ stale: T[]; fresh: T[] }> {
  const stale = list.filter((e) => match(e) && e.createdAt < cutoff);
  if (stale.length > 0) await Promise.allSettled(stale.map((e) => deleteFile(e.uri)));
  return { stale, fresh: list.filter((e) => !stale.includes(e)) };
}
