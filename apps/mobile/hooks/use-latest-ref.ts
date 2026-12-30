import { useLayoutEffect, useRef } from 'react';

/** 늦게 끝나는 작업에서 마지막으로 화면에 반영한 값을 읽는다. 그리는 도중에는 ref를 바꾸지 않는다. */
export function useLatestRef<T>(value: T) {
  const ref = useRef(value);
  useLayoutEffect(() => {
    ref.current = value;
  }, [value]);
  return ref;
}
