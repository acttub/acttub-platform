/**
 * 다음 화면에 한 번만 넘기는 값. 미리보기(peek)는 값을 남기고, 받는 화면(take)은 읽자마자 비운다.
 * 화면 사이에 주소나 대본을 실어 보내지 않도록 용도마다 따로 둔다.
 */
export function createHandoff<T>() {
  let pending: T | null = null;
  return {
    set(value: T) {
      pending = value;
    },
    peek: () => pending,
    take() {
      const value = pending;
      pending = null;
      return value;
    },
    clear() {
      pending = null;
    },
  };
}
