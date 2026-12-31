/** 기기 SDK가 없거나 동기 초기화가 실패하면 쓸 수 없는 상태로 둔다. 비동기 작업의 오류는 호출한 쪽에서 다룬다. */
export function optionalSdk<T>(load: () => T): T | null {
  try {
    return load();
  } catch {
    return null;
  }
}
