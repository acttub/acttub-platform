import { useFocusEffect } from 'expo-router';
import { useMemo, type DependencyList } from 'react';

import { createFreshGate } from '@/lib/last-reads';

/**
 * 화면이 보일 때마다 `load`를 부른다. 화면을 떠나거나 `deps`가 바뀌면 `alive()`가 false 가 되어 늦게 온 답을 버린다.
 * 받은 답을 화면 state 에 넣기 전에 `alive()`를 본다.
 *
 * `load`가 「하나도 실패하지 않고 다 받았다」는 뜻으로 true 를 돌려주면, 방금 받은 것(lib/last-reads createFreshGate)인 동안에는
 * 화면에 돌아와도 다시 부르지 않는다. 아무것도 돌려주지 않으면 올 때마다 부른다.
 */
export function useFocusLoad(load: (alive: () => boolean) => void | Promise<boolean>, deps: DependencyList): void {
  useFocusEffect(
    useMemo(() => {
      const gate = createFreshGate();
      return () => {
        if (gate.isFresh()) return undefined;
        let on = true;
        const received = gate.begin();
        void Promise.resolve(load(() => on)).then((all) => {
          if (on && all === true) received();
        });
        return () => {
          on = false;
        };
      };
      // 부르는 쪽이 넘긴 deps 가 바뀔 때만 다시 불러온다 — load 는 렌더마다 새로 만들어져도 된다.
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, deps),
  );
}
