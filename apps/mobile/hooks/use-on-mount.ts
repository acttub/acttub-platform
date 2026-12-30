import { useEffect, type EffectCallback } from 'react';

/**
 * 화면이 열릴 때 한 번만 돈다. 의존 목록 검사를 끄는 주석을 화면에 두면 React Compiler 가 그 화면 전체를 건너뛰어,
 * 주석을 이 훅에만 둔다.
 */
export function useOnMount(effect: EffectCallback): void {
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(effect, []);
}
