import { useSyncExternalStore } from "react";

const never = () => () => {};

/**
 * 브라우저에서만 아는 값(주소, 저장값, 기기). 미리 만든 HTML 과 첫 그리기에서는 null 이고, 이어서 실제 값으로 다시 그린다.
 * 첫 그리기부터 읽으면 미리 만든 HTML 과 어긋난다.
 *
 * @param read 값을 읽는다. 부를 때마다 새로 만드는 객체는 끝없이 다시 그리게 하므로 글자·숫자·참거짓만 받는다.
 * @param subscribe 값이 바뀌는 것을 듣는 함수. 모듈에 둔 것을 준다. 화면이 떠 있는 동안 바뀌지 않는 값이면 주지 않는다.
 */
export function useBrowserValue<T extends string | number | boolean | null>(
  read: () => T,
  subscribe: (onChange: () => void) => () => void = never,
): T | null {
  return useSyncExternalStore<T | null>(subscribe, read, () => null);
}
