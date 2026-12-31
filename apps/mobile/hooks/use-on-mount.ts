import { useEffect, useEffectEvent, type EffectCallback } from 'react';

/** 처음 받은 효과만 실행한다. 화면을 떠날 때도 그 효과가 돌려준 정리 함수를 부른다. */
export function useOnMount(effect: EffectCallback): void {
  const onMount = useEffectEvent(effect);
  useEffect(() => onMount(), []);
}
