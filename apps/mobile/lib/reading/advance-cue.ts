/**
 * 리딩 내 차례 신호(SOMA-1421) — 앞 줄이 끝나 내 대사가 오면 화면을 보지 않아도 알게 한다.
 * 지금은 약한 진동 한 번. 소리나 호출 시점을 바꿀 때 이 한 곳에서 고친다.
 */
import * as Haptics from 'expo-haptics';

/** 내 대사가 왔다 — 약한 진동 한 번. 실패는 조용히 삼킨다(진동이 안 돼도 리딩은 계속된다). */
export function cueMyTurn(): void {
  void Promise.resolve(Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light)).catch(() => {});
}
