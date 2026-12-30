/**
 * 바깥에서 받은 값을 서버 안에서 함께 쓴다. 같은 때 들어온 요청은 진행 중인 읽기 하나를 같이 기다린다.
 * - `fresh` 안: 다시 묻지 않는다.
 * - `stale` 안: 직전 값을 바로 주고 새 값은 뒤에서 받아 둔다. 그 읽기가 실패하면 다음 요청이 다시 시도한다.
 * - 그보다 오래됐거나 받은 적이 없으면: 새 값을 기다린다. 실패하면 오류를 그대로 던져, 낡은 값을 최신인 척 주지 않는다.
 */
import { AsyncLocalStorage } from 'node:async_hooks'

/** 답을 보낸 뒤에 화면을 다시 그리는 중인가(page-memory.ts). 기다리는 사람이 없으므로 `stale` 안이어도 새 값을 기다린다. */
export const behind = new AsyncLocalStorage<true>()

/** 한 화면이 고친 것이 다음 화면에 번지지 않게, 고치려 하면 바로 오류가 나도록 얼려 둔다. */
function freeze<T>(value: T): T {
  if (!Object.isFrozen(value)) Object.values(Object.freeze(value) as object).forEach(freeze)
  return value
}

export function sharedRead<T>(read: (last?: T) => Promise<T>, fresh: number, stale = fresh): () => Promise<T> {
  let kept: { at: number; value: T } | undefined
  let reading: Promise<T> | undefined
  return async () => {
    const age = kept ? Date.now() - kept.at : Infinity
    if (kept && age < fresh) return kept.value
    reading ??= read(kept?.value)
      .then((value) => {
        kept = { at: Date.now(), value: freeze(value) }
        return value
      })
      .finally(() => { reading = undefined })
    if (!kept || age >= stale) return reading
    const last = kept.value
    const newest = reading.catch(() => last)
    return behind.getStore() ? newest : last
  }
}
