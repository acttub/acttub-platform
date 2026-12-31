import { useFocusEffect } from 'expo-router';
import { useCallback } from 'react';

/** 화면이 보일 때마다 `refresh` 를 부른다 — 다른 화면에서 바뀐 것이 돌아오면 보인다. */
export function useFocusRefresh(refresh: () => Promise<unknown>): void {
  useFocusEffect(
    useCallback(() => {
      void refresh();
    }, [refresh]),
  );
}
