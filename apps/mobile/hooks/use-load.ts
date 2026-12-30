import { useCallback, useEffect, useRef, useState } from 'react';

import { runTask } from '@/lib/run-task';

type Slot<T> = { key: unknown; data: T | null; error: unknown };

/**
 * 화면이 열릴 때 한 번 받는 것. `key` 가 바뀌면 앞의 것을 치우고 새로 받으며 늦게 온 답은 버린다. `key` 가 없으면 받지 않는다.
 * 화면에 올 때마다 받는 것은 `useFocusLoad`, 쪽으로 나눠 받는 목록은 `usePagedList` 다.
 *
 * `data` 는 아직 받지 못했으면 null 이다. 다시 받는 동안과 다시 받다 실패했을 때는 보던 것이 남고 `error` 만 바뀐다.
 * 거절값이 null·undefined이면 `error`에 true를 남겨 기다림과 구별한다. Error가 아니므로 화면의 기본 오류 문구를 쓴다.
 * `reload` 는 받은 것을, 실패했거나 그사이 다시 불렸으면 null 을 준다.
 */
export function useLoad<T, Key>(key: Key, load: (key: NonNullable<Key>) => Promise<T>) {
  const [slot, setSlot] = useState<Slot<T>>({ key, data: null, error: null });
  const round = useRef(0);
  const latest = useRef(load);
  useEffect(() => {
    latest.current = load;
  });

  const change = useCallback(
    (part: (now: Slot<T>) => Partial<Slot<T>>) =>
      setSlot((slot) => {
        const now = slot.key === key ? slot : { key, data: null, error: null };
        return { ...now, ...part(now) };
      }),
    [key],
  );
  const reload = useCallback(async (): Promise<T | null> => {
    const asked = ++round.current;
    change(() => ({ error: null }));
    if (key === null || key === undefined) return null;
    let received: T | null = null;
    await runTask(
      async () => {
        const data = await latest.current(key);
        if (round.current !== asked) return;
        received = data;
        change(() => ({ data }));
      },
      (error) => {
        if (round.current === asked) change(() => ({ error: error ?? true }));
      },
    );
    return received;
  }, [key, change]);
  const setData = useCallback((next: (data: T | null) => T | null) => change(({ data }) => ({ data: next(data) })), [change]);

  useEffect(() => {
    void reload();
    return () => {
      round.current += 1;
    };
  }, [reload]);

  const { data, error } = slot.key === key ? slot : { data: null, error: null };
  return { data, error, reload, setData };
}
