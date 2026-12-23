/**
 * 스포트라이트 가이드 — 눌러야 할 곳만 남기고 나머지를 어둡게 덮는다 (SOMA-550).
 *
 * <p>슬라이드 넉 장을 먼저 읽히던 방식은 앱을 아직 못 본 사람에게 글만 읽히는 셈이었다.
 * 대신 첫 화면에서 누를 자리를 바로 비춘다 — 게임의 첫 조작 안내와 같다.
 *
 * <p>구멍은 비출 자리를 뺀 나머지를 검정 사각형 <b>넷</b>(위·아래·왼쪽·오른쪽)으로 덮어 낸다.
 * 덮개는 구멍을 따라 움직여야 해서 {@code components/spotlight-guide} 의 애니메이션 스타일이 직접 나눈다.
 *
 * <p>구멍·설명 카드의 자리 계산은 여기 둔다 — 그래야 화면 없이 시험할 수 있다.
 */

import type { FirstUseDone } from './practice/first-use-graduation.ts';
import { TARGET } from './spotlight-targets.ts';

export type Rect = { x: number; y: number; width: number; height: number };
export type Screen = { width: number; height: number };

export type SpotlightStep = {
  /** 비출 요소의 이름표 ({@code lib/spotlight-targets} 의 TARGET). */
  target: string;
  /** 문구 키. `<키>Title` 과 `<키>Body` 를 읽는다. */
  text: string;
  /** 동그란 버튼이면 true — 테두리를 원으로 두른다. */
  round?: boolean;
  /** 말풍선 옆 액티 자세(pen 첫 연습 끝 홈 안내 1~4/4, SOMA-770). 없으면 홈 액티. */
  mascot?: 'home' | 'coach' | 'reading';
};

/** 비출 자리를 이만큼 넓힌다 — 버튼에 딱 붙으면 눌러야 할 곳이 좁아 보인다. */
export const HOLE_PADDING = 8;
/** 비출 자리와 설명 사이 틈. */
export const HOLE_GAP = 16;

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

/**
 * 창 기준으로 잰 자리를, 덮개를 그리는 판 기준으로 옮긴다.
 *
 * <p>둘의 원점이 같지 않다. 실기기에서 덮개 판의 원점을 같은 방법으로 재 보니 창 기준으로
 * -28.19 였고, 구멍이 딱 그만큼 위로 밀려 있었다. 보정값을 짐작하는 대신, 판 자신을 재서
 * 그 차이를 뺀다 — 기기가 어떻든 두 값이 같은 방법으로 나오므로 어긋남이 상쇄된다.
 */
export function relativeTo(rect: Rect | null, origin: { x: number; y: number }): Rect | null {
  if (!rect) return null;
  return { x: rect.x - origin.x, y: rect.y - origin.y, width: rect.width, height: rect.height };
}

/** 재어 온 자리를 여유만큼 넓히고 화면 안으로 자른다. 아직 못 쟀으면 null. */
export function holeOf(target: Rect | null, screen: Screen): Rect | null {
  if (!target) return null;
  const left = clamp(target.x - HOLE_PADDING, 0, screen.width);
  const top = clamp(target.y - HOLE_PADDING, 0, screen.height);
  const right = clamp(target.x + target.width + HOLE_PADDING, 0, screen.width);
  const bottom = clamp(target.y + target.height + HOLE_PADDING, 0, screen.height);
  return { x: left, y: top, width: right - left, height: bottom - top };
}

/**
 * 설명 카드를 놓을 자리. 비출 자리 아래가 기본이고, 아래가 모자라면 위로 올린다 —
 * 어느 쪽이든 비출 자리를 가리지 않는 게 먼저다.
 *
 * <p>구멍 쪽 모서리를 붙인다: 아래에 둘 땐 윗변({@code top}), 위에 둘 땐 아랫변({@code bottom}).
 * 카드 높이는 그린 뒤에야 알고 단계마다 바뀌는데, 위에 둘 때 높이로 윗변을 계산하면 높이를
 * 다시 잴 때마다 카드가 움직여 누르려던 버튼이 빗나갔다(SOMA-494, 실기기). 높이는 어느
 * 쪽에 둘지 고를 때와, 양쪽 다 모자라 화면 안으로 밀어 넣을 때만 쓴다.
 */
export function captionPlacement(
  hole: Rect | null,
  screen: Screen,
  captionHeight: number,
  bottomInset = 0,
): { top: number } | { bottom: number } {
  // 안드로이드 하단 내비게이션 바·제스처 영역은 창 안쪽에 있어도 가려진다(SOMA-740).
  // 카드는 그 위까지만 놓는다.
  const inset = Number.isFinite(bottomInset) && bottomInset > 0 ? bottomInset : 0;
  const limit = screen.height - inset;
  if (!hole) return { top: Math.max(0, (limit - captionHeight) / 2) };
  const below = hole.y + hole.height + HOLE_GAP;
  const aboveEdge = hole.y - HOLE_GAP;
  if (below + captionHeight <= limit) return { top: below };
  if (aboveEdge - captionHeight >= 0) return { bottom: Math.max(inset, screen.height - aboveEdge) };
  // 비출 자리가 화면을 거의 다 차지한다 — 넓은 쪽에 두고, 가리더라도 화면 안에는 둔다.
  if (aboveEdge >= limit - below) {
    return { bottom: Math.max(inset, screen.height - Math.max(aboveEdge, captionHeight + inset)) };
  }
  return { top: Math.max(0, Math.min(below, limit - captionHeight)) };
}

/** 다음 단계. 마지막이면 null(끝). */
export function stepAfter(index: number, total: number): number | null {
  return index + 1 < total ? index + 1 : null;
}

/** 가이드를 본 화면. 화면마다 따로 기억한다 — 홈을 봤다고 대본 가이드가 사라지면 안 된다. */
export type SpotlightTopic = 'home' | 'reading' | 'group';

export function spotlightKey(topic: SpotlightTopic): string {
  return `acttub.spotlight.${topic}.seen`;
}

const FIRST_DONE_TEXT: Record<FirstUseDone, string> = {
  read: 'guide.spotDoneRead',
  shoot: 'guide.spotDoneShoot',
  coach: 'guide.spotDoneCoach',
};
const FIRST_DONE_MASCOT: Record<FirstUseDone, NonNullable<SpotlightStep['mascot']>> = { read: 'reading', shoot: 'home', coach: 'coach' };

/**
 * 첫 연습을 마친 뒤 홈에서 한 번 띄우는 안내(SOMA-1292) — 하단 「연습」 탭 한 곳만 비추고, 방금 마친 기능에 맞춰 연습 탭에서 이어 할 일을
 * 말한다. 무엇을 마쳤는지 모르면(다른 기기·예전 버전에서 마침) 연습 탭에서 이어 가라는 일반 문구다.
 */
export function firstDoneStep(kind: FirstUseDone | null): SpotlightStep {
  return {
    target: TARGET.tabReading,
    text: kind ? FIRST_DONE_TEXT[kind] : 'guide.spotFirstDone',
    round: true,
    mascot: kind ? FIRST_DONE_MASCOT[kind] : 'home',
  };
}
