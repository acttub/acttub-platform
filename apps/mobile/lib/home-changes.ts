/** 홈의 연습일과 안내가 각각 자기 값이 달라진 때만 알린다. 값은 듣는 쪽이 다시 읽는다. */
export function createChangeListeners() {
  const listeners = new Set<() => void>();
  return {
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    notify() {
      listeners.forEach((listener) => listener());
    },
  };
}
