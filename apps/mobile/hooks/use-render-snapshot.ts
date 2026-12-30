import { useSyncExternalStore } from 'react';

const onRenderOnly = () => () => {};

/**
 * 별도 타이머 없이 다시 그릴 때마다 마감 여부처럼 화면 밖에서 바뀌는 값을 확인한다.
 * 같은 상태에서는 같은 값을 돌려줘야 한다. 현재 시각 자체나 매번 새로 만든 객체는 쓸 수 없다.
 */
export function useRenderSnapshot<T>(read: () => T): T {
  return useSyncExternalStore(onRenderOnly, read);
}
