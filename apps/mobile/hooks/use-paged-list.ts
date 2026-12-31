import { useCallback, useRef, useState } from 'react';

import { useKeptChange } from '@/hooks/use-focus-load';
import { dropKept } from '@/lib/kept-reads';
import { runTask } from '@/lib/run-task';

export type Page<T> = {
  items: T[];
  next: string | null | undefined;
  /** 이 답을 실제로 썼을 때만 부른다. 목록과 함께 온 다른 값(머리의 대사, 전체 수)은 여기서 화면에 옮긴다. */
  onUsed?: () => void;
};

type Shown<T> = { fetch: unknown; items: T[] | null; next: string | null; error: unknown };

/**
 * 쪽으로 나눠 받는 목록. 화면마다 따로 쓰던 규칙을 한 곳에 둔다.
 *
 * - `fetch` 가 바뀌면 다른 목록이다(탭, 정렬, 검색어를 `useCallback` 의존성에 넣는다). 앞 목록은 바로 치우고 늦게 온 답은 버린다. 받을 것이 없으면 null.
 * - 다음 쪽을 받는 중이면 또 받지 않고, 이미 있는 항목은 빼고 붙인다. 그사이 처음부터 다시 받으면 늦게 온 다음 쪽은 버린다.
 * - 다시 받거나 다음 쪽을 받다 실패하면 보던 목록을 남기고 `error` 만 채운다. 처음 받기가 실패하면 `items` 가 null 이다.
 * - `isExpired` 인 오류(순위가 바뀐 커서, 410)면 처음부터 다시 받는다.
 *
 * 첫 쪽은 화면이 `refresh` 로 받는다 — 들어올 때마다인지 한 번인지가 화면마다 다르다.
 */
export function usePagedList<T>(
  fetch: ((cursor?: string) => Promise<Page<T>>) | null,
  { idOf, isExpired, initial }: { idOf: (item: T) => string; isExpired?: (error: unknown) => boolean; initial?: Page<T> | null },
) {
  const [slot, setSlot] = useState<Shown<T>>(() => ({ fetch, items: initial?.items ?? null, next: initial?.next ?? null, error: null }));
  const [pulling, setPulling] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  /** 처음부터 받기의 번호. 마지막 것만 화면에 쓴다. */
  const round = useRef(0);
  /** 다음 쪽을 받고 있는 번호. 처음부터 다시 받으면 번호가 달라져 새로 받을 수 있다. */
  const moreRound = useRef(-1);
  /** 다음 쪽을 붙였나. 붙였으면 남은 답이 바뀌어도 첫 쪽으로 되돌리지 않는다. */
  const grown = useRef(false);

  const shown: Shown<T> = slot.fetch === fetch ? slot : { fetch, items: null, next: null, error: null };

  const refresh = useCallback(async () => {
    const asked = ++round.current;
    const update = (change: (now: Shown<T>) => Shown<T>) =>
      setSlot((now) => change(now.fetch === fetch ? now : { fetch, items: null, next: null, error: null }));
    setLoadingMore(false);
    update((now) => ({ ...now, error: null }));
    if (!fetch) return;
    await runTask(
      async () => {
        const page = await fetch();
        if (round.current !== asked) return;
        page.onUsed?.();
        grown.current = false;
        update(() => ({ fetch, items: page.items, next: page.next ?? null, error: null }));
      },
      (error) => {
        if (round.current === asked) update((now) => ({ ...now, error }));
      },
    );
  }, [fetch]);

  useKeptChange(
    useCallback(() => {
      if (!grown.current && round.current > 0) void refresh();
    }, [refresh]),
  );

  const loadMore = async () => {
    const asked = round.current;
    if (!fetch || !shown.next || moreRound.current === asked) return;
    moreRound.current = asked;
    setLoadingMore(true);
    const cursor = shown.next;
    // 처음부터 다시 받는 중에 불렸으면 첫 쪽이 먼저 바뀔 수 있다. 이어질 자리가 부탁한 커서와 같을 때만 붙인다.
    const update = (change: (now: Shown<T>) => Shown<T>) => setSlot((now) => (now.fetch === fetch && now.next === cursor ? change(now) : now));
    await runTask(
      async () => {
        const page = await fetch(cursor);
        if (round.current !== asked) return;
        page.onUsed?.();
        grown.current = true;
        update((now) => {
          const have = new Set((now.items ?? []).map(idOf));
          return { ...now, items: [...(now.items ?? []), ...page.items.filter((item) => !have.has(idOf(item)))], next: page.next ?? null, error: null };
        });
      },
      async (error) => {
        if (round.current !== asked) return;
        if (isExpired?.(error)) {
          // 남은 첫 쪽에는 방금 만료된 커서가 들어 있다.
          dropKept();
          await refresh();
        } else update((now) => ({ ...now, error }));
      },
    );
    if (moreRound.current === asked) {
      moreRound.current = -1;
      if (round.current === asked) setLoadingMore(false);
    }
  };

  /** 화면에서 바로 고친 것(내가 쓴 댓글, 지운 줄)을 목록에 반영한다. */
  const setItems = useCallback(
    (change: (items: T[]) => T[]) => setSlot((now) => (now.fetch === fetch ? { ...now, items: change(now.items ?? []) } : now)),
    [fetch],
  );

  /** 당겨서 새로고침. */
  const pull = async () => {
    setPulling(true);
    dropKept();
    await refresh();
    setPulling(false);
  };

  return { items: shown.items, error: shown.error, hasMore: shown.next !== null, loadingMore, pulling, refresh, loadMore, setItems, pull };
}
