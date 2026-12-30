/**
 * 계정 알림은 저장과 다음 작업 사이에 바로 전한다. 구독 목록을 복사하지 않는다.
 * 전하는 중 끊은 구독은 건너뛰고, 새로 붙인 구독은 이번 알림의 맨 뒤부터 받는다.
 */
export function createAccountEvents<Args extends unknown[] = []>() {
  type Listener = (...args: Args) => void;
  const listeners = new Set<Listener>();
  return {
    subscribe(listener: Listener): () => void {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    emit(...args: Args) {
      for (const listener of listeners) listener(...args);
    },
  };
}
