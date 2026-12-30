/**
 * 미리 만들 상대 대사 창 (SOMA-1000).
 *
 * <p>리딩을 시작하면 구간 끝까지 상대 대사를 쉬지 않고 만들어서, 금방 나가도 수백 줄이 만들어지고 버려졌다(운영 11/1~11/2:
 * 3분 리딩에 217줄). 지금 줄부터 몇 줄만 만든다 — 줄이 바뀔 때마다 다시 고르므로 창이 따라간다.
 *
 * <p>고품질 목소리는 줄마다 돈이 들고, 새 줄은 서버에서 중간값 2.5초에 만들어지는데 한 줄 재생은 5~6초라 5줄이면 넉넉하다.
 * 폰 안의 앱 목소리는 배터리와 저장 공간을 쓴다. 6초짜리 대사에 4초쯤 걸려 서버보다 느리므로 10줄을 둔다.
 */
export const CLOUD_AHEAD_LINES = 5;
export const DEVICE_AHEAD_LINES = 10;

/** 지금 줄부터 고른 상대 대사 중 미리 만들 줄. */
export function aheadWindow<T>(partnerLines: readonly T[], cloud: boolean): T[] {
  return partnerLines.slice(0, cloud ? CLOUD_AHEAD_LINES : DEVICE_AHEAD_LINES);
}
