/**
 * 첫 사용자인가 — 홈 「뭐부터 해 볼까요?」(bHxn1I)와 같은 기준: 연습 1회를 아직 끝내지 않은 사람.
 * 시작만 하고 나간 것(노트 전 코칭·넣기만 한 대본)은 세지 않는다(SOMA-827, 옛 기준은 SOMA-781 「무엇이든 시작」).
 *
 * 홈이 연습 기록(서버 ∪ 기기에 쌓인 날)을 받을 때마다 여기에 적고, 연습 탭(리딩·코칭 첫 화면)이 읽는다 — 판단은 이 한 곳이다.
 * 첫 사용자는 홈이 「뭐부터 해 볼까요?」를 그리고 탭바를 숨긴다(SOMA-1292). 다만 진행 중인 연습이 있으면 탭바는 보인다
 * (firstUserHasPracticeInProgress). 「먼저 둘러볼게요」는 졸업 표시로 벗어난다.
 *
 * - `unknown`: 홈이 아직 기록을 못 받았다(홈을 거치지 않고 다른 탭으로 바로 들어온 경우 포함).
 * - `first`: 연습 1회를 아직 끝내지 않았다.
 * - `practiced`: 연습 1회를 끝냈다.
 *
 * 홈을 떠나도 지우지 않는다 — 사람에 대한 사실이라 다른 탭에서도 같아야 한다. 홈에 다시 오면 새로 받은 기록으로 고친다.
 */
export type FirstTimeState = 'unknown' | 'first' | 'practiced';

type Practiced = {
  groups: readonly { practices: readonly { note: unknown }[] }[];
  scripts: readonly { status?: string }[];
  practicedDays: number;
};

/**
 * 「연습 1회」(lib/practice/counted: 코칭 노트·리딩 완료·챌린지 참여)를 한 번이라도 끝냈나(SOMA-827). 기기에 남은 연습한 날,
 * 노트가 생긴 코칭 회차(숨긴 묶음 포함), 끝까지 읽은 대본 중 하나라도 있으면 그렇다.
 */
function hasPracticed({ groups, scripts, practicedDays }: Practiced): boolean {
  return practicedDays > 0 || groups.some((g) => g.practices.some((p) => !!p.note)) || scripts.some((s) => s.status === 'completed');
}

/**
 * 홈이 받은 기록으로 정한다. `loaded`가 false 면 모른다. 못 받은 갈래가 있으면(`partial`) 나머지가 다 0이어도 첫 사용자로 보지
 * 않는다 — 시작한 사람의 탭바를 감추는 쪽이 더 이상하다(11/2 — 리딩만 해 본 사람이 대본 목록을 못 받아 첫 사용자 홈으로 바뀌었다).
 */
export function firstTimeStateFrom(
  input: Practiced & {
    loaded: boolean;
    partial?: boolean;
    /** 이 기기에서 리딩·코칭을 끝까지 해 본 계정(first-use-graduation). */
    graduated?: boolean;
  },
): FirstTimeState {
  if (!input.loaded) return 'unknown';
  if (input.graduated || hasPracticed(input)) return 'practiced';
  return input.partial ? 'unknown' : 'first';
}

/**
 * 첫 사용자를 벗어났다고 이 기기에 남길지(11/2). 홈은 올 때마다 기록을 새로 받아 다시 따지는데, 서버 기록은 바뀐다 —
 * 끝낸 대본을 다시 읽기 시작하면 그 대본은 「연습 중」이 되고, 홈은 최근 14일 안에 읽은 대본의 회차만 받는다.
 * 그래서 기존 사용자 홈을 보던 사람이 리딩을 하고 돌아오면 첫 사용자 홈으로 바뀌었다. 한 번 기록으로 벗어났으면 졸업 표시를
 * 남겨 다시 돌아가지 않게 한다. 이미 표시가 있거나 아직 다 못 받았으면(unknown) 남기지 않는다.
 */
export function shouldRememberGraduation(state: FirstTimeState, graduated: boolean | null): boolean {
  return state === 'practiced' && graduated === false;
}

/**
 * 첫 사용자에게 진행 중인 연습이 있는가 — 끝내지 않은 대본, 숨기지 않은 코칭 묶음(노트 전).
 * 있으면 첫 홈은 그대로 두되 하단바는 보인다 — 첫 홈에는 연습 탭(대본 목록·진행 중 코칭)으로 돌아갈 길이 없다(PR #1780 리뷰).
 * 첫 사용자인지는 따지지 않는다(그건 firstTimeStateFrom). 끝낸 대본·노트 있는 묶음은 첫 사용자에게 없으니 따로 빼지 않는다.
 */
export function firstUserHasPracticeInProgress(input: {
  groups: readonly { hidden_at?: string | null }[];
  scripts: readonly { status?: string }[];
}): boolean {
  if (input.scripts.some((s) => s.status !== 'completed')) return true;
  return input.groups.some((g) => !g.hidden_at);
}

let state: FirstTimeState = 'unknown';
let inProgress = false;
const listeners = new Set<() => void>();

export function getFirstTimeState(): FirstTimeState {
  return state;
}

export function setFirstTimeState(next: FirstTimeState): void {
  if (state === next) return;
  state = next;
  listeners.forEach((listener) => listener());
}

/** 홈이 받은 기록으로 적는 「첫 사용자에게 진행 중인 연습이 있다」. 하단바가 읽는다. 같은 구독자에게 알린다. */
export function getFirstUserInProgress(): boolean {
  return inProgress;
}

export function setFirstUserInProgress(next: boolean): void {
  if (inProgress === next) return;
  inProgress = next;
  listeners.forEach((listener) => listener());
}

export function subscribeFirstTimeState(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
