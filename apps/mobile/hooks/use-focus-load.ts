import { useFocusEffect } from 'expo-router';
import { NavigationContext } from 'expo-router/react-navigation';
import { useContext, useEffect, useMemo, type DependencyList } from 'react';

import { keptChanges, onKeptChange } from '@/lib/kept-reads';
import { createFreshGate } from '@/lib/last-reads';

/**
 * 남은 답(`screenApi.…`)으로 먼저 그린 화면이, 새 답이 달라졌으면 `load` 를 한 번 더 부른다. 다른 화면에 가려진 동안 바뀌었으면 돌아왔을 때 부른다.
 * 라우터의 화면이 아닌 자리(시트, 모달)에서도 쓴다.
 */
export function useKeptChange(load: () => void): void {
  const navigation = useContext(NavigationContext);
  useEffect(() => {
    let missed = false;
    const off = onKeptChange(() => {
      if (navigation?.isFocused() === false) missed = true;
      else load();
    });
    const back = navigation?.addListener('focus', () => {
      if (missed) load();
      missed = false;
    });
    return () => {
      off();
      back?.();
    };
  }, [navigation, load]);
}

/**
 * 화면이 보일 때마다 `load`를 부른다. 화면을 떠나거나 `deps`가 바뀌면 `alive()`가 false 가 되어 늦게 온 답을 버린다.
 * 받은 답을 화면 state 에 넣기 전에 `alive()`를 본다.
 *
 * `load`가 「하나도 실패하지 않고 다 받았다」는 뜻으로 true 를 돌려주면, 방금 받은 것(lib/last-reads createFreshGate)인 동안에는
 * 화면에 돌아와도 다시 부르지 않는다. 떠나 있는 동안 남은 답이 바뀌었으면(lib/kept-reads) 부른다. 아무것도 돌려주지 않으면 올 때마다 부른다.
 */
export function useFocusLoad(load: (alive: () => boolean) => void | Promise<boolean>, deps: DependencyList): void {
  useFocusEffect(
    useMemo(() => {
      const gate = createFreshGate();
      let heard = 0;
      return () => {
        let on = true;
        const draw = () => {
          heard = keptChanges();
          return load(() => on);
        };
        if (!gate.isFresh() || heard !== keptChanges()) {
          const received = gate.begin();
          void Promise.resolve(draw()).then((all) => {
            if (on && all === true) received();
          });
        }
        const off = onKeptChange(() => void draw());
        return () => {
          on = false;
          off();
        };
      };
      // 부르는 쪽이 넘긴 deps 가 바뀔 때만 다시 불러온다 — load 는 렌더마다 새로 만들어져도 된다.
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, deps),
  );
}
