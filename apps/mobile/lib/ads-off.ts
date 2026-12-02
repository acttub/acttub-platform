/**
 * 방금 Pro 가 된 계정 — 이미 떠 있는 광고 칸을 바로 접는다(1.2.0 QA 12/1).
 * 광고 칸은 화면에 처음 붙을 때 서버에 어떤 광고인지 묻고 그 답을 기억한다. 그래서 결제 뒤에도 이미 그려진 홈·연습 탭의
 * 배너가 앱을 다시 켤 때까지 남았다. 결제를 서버가 Pro 로 확인하면 그 계정의 칸을 접는다. 다음 실행부터는 서버가 광고 없음으로 답한다.
 */
let offFor: string | null = null;
const listeners = new Set<() => void>();

export function turnOffAdsFor(userId: string | null | undefined): void {
  if (!userId || offFor === userId) return;
  offFor = userId;
  listeners.forEach((listener) => listener());
}

export function adsOffFor(): string | null {
  return offFor;
}

export function subscribeAdsOff(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export function resetAdsOffForTest(): void {
  offFor = null;
}
