// 이 브라우저의 세션이 끝났다는 알림. 서버가 갱신을 거절했거나, 계정이 닫혔거나, 앱으로 옮겨졌을 때다.
const target = new EventTarget();
const ENDED = "guest-ended";

export function emitGuestEnded(): void {
  target.dispatchEvent(new Event(ENDED));
}

export function onGuestEnded(listener: () => void): () => void {
  const handle = () => listener();
  target.addEventListener(ENDED, handle);
  return () => target.removeEventListener(ENDED, handle);
}
