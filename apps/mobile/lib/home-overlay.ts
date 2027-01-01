/** 첫 연습 안내 — unknown: 본 적 있는지 아직 모름, seen: 전에 봤음, open: 처음이라 띄울 차례, shown: 이번 방문에 막 봤음. */
export type HomeGuide = 'unknown' | 'seen' | 'open' | 'shown';

/**
 * 홈 위에 지금 띄울 것 하나. 순서는 불꽃 축하 → 첫 연습 안내 → 공지 포스터다.
 *
 * - 축하할지 따져 보기 전에 안내를 띄우면 축하가 다음 방문으로 밀린다(11/2 QA).
 * - 안내를 막 본 방문에는 포스터를 다음으로 미룬다 — 안내가 끝나자마자 다른 창이 이어 뜨지 않게(SOMA-771).
 */
export function nextHomeOverlay(state: {
  /** 홈이 보이고, 재동의 창이 다 닫혔다. */
  ready: boolean;
  celebrating: boolean;
  /** 지금 연속일로 축하할지 따져 봤다. */
  streakChecked: boolean;
  guide: HomeGuide;
  /** 첫 연습을 마쳤고 아직 연습이 쌓이지 않은 사람이다. */
  guideAllowed: boolean;
}): 'streak' | 'guide' | 'poster' | null {
  if (!state.ready) return null;
  if (state.celebrating) return 'streak';
  if (state.guide === 'open') return state.guideAllowed && state.streakChecked ? 'guide' : null;
  return state.guide === 'seen' ? 'poster' : null;
}
