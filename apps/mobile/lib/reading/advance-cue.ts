/**
 * 리딩 줄 넘김 신호(SOMA-1421) — 내 차례가 끝나고 다음 줄로 넘어갈 때 사용자에게 알린다.
 *
 * 지금은 짧은 진동 한 번. 나중에 소리나 호출 시점(녹음 닫힌 뒤로 미루기)을 바꿀 때 한 곳에서 고친다.
 */
import * as Haptics from 'expo-haptics';

/**
 * 내 대사 줄이 끝나고 다음 줄로 넘어갈 때 짧은 진동으로 알린다.
 * 실패는 조용히 삼킨다 — 진동이 안 되어도 리딩은 계속되어야 한다.
 */
export function cueLineAdvanced(): void {
  void Promise.resolve(Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light)).catch(() => {});
}
