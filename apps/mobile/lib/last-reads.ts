/**
 * 화면끼리 같이 쓰는 「마지막으로 받은 답」 — 탭을 처음 열 때 서버 답을 기다리지 않게 한다.
 *
 * 홈은 앱을 켤 때 코칭 묶음·대본 목록·연습한 날을 이미 받는다. 예전에는 코칭·대본·커뮤니티·프로필 탭이 처음 열릴 때
 * 같은 것을 서버에 다시 묻고, 답이 올 때까지 뼈대만 보였다(11/2 사용자 지적 「처음 들어갈 때만 느리다」).
 * 이제 api 가 이 답들을 받을 때마다 여기에 남기고, 탭은 남은 답으로 바로 그린 뒤 들어올 때마다 새로 받아 칸만 바꾼다
 * (큰 앱들의 「받아 둔 것 먼저, 새 것은 뒤에서」 방식).
 *
 * 메모리에만 둔다 — 앱을 끄면 사라지고, 로그아웃·탈퇴 때 resetLastReads 로 비운다(다른 계정에 남지 않게).
 */
import type { SessionCard } from './reading/types.ts';
import { resetKeptReads } from './kept-reads.ts';

export type LastReadKey =
  | 'practiceGroups'
  | 'readingScripts'
  | 'myChallengeEntries'
  | 'challengesPopular'
  | 'challengesEnded'
  /** 읽지 않은 알림 묶음 수 — 탭 배지와 홈·챌린지의 종이 같이 쓴다. */
  | 'unreadNotifications'
  /** 연습한 날과 종류별 횟수 — 홈의 연속일과 프로필 「이번 달 연습」이 같이 쓴다. */
  | 'practiceDays'
  /** 리딩 탭 「이전에 하던 대본부터」 카드 — 목록 뒤에 회차까지 받아야 해서 늦게 끼어들었다(11/3 폰 QA). */
  | 'readingResume'
  /** 대본별 회차 목록 — 대본 상세의 연습 기록과 리딩 탭 이어 읽기 카드가 같이 쓴다. */
  | `readingSessions:${string}`;

const reads = new Map<LastReadKey, unknown>();
/** 계정이 바뀐 뒤 늦게 도착한 옛 계정 답을 버리기 위한 세대 번호. */
let generation = 0;

export function lastRead<T>(key: LastReadKey): T | undefined {
  return reads.get(key) as T | undefined;
}

/** 목록과 상세가 새 답을 기다리는 동안 먼저 보여 줄 지난 회차들. */
export function knownSessions(id: string) {
  return lastRead<{ sessions: SessionCard[] }>(`readingSessions:${id}`)?.sessions;
}

export function rememberRead<T>(key: LastReadKey, value: T): T {
  reads.set(key, value);
  return value;
}

/** 요청을 보낼 때의 세대. 답이 왔을 때 세대가 바뀌었으면(그 사이 로그아웃) 남기지 않는다. */
export function readGeneration(): number {
  return generation;
}

export function rememberReadIfCurrent<T>(key: LastReadKey, value: T, askedAt: number): T {
  if (askedAt === generation) reads.set(key, value);
  return value;
}

export function resetLastReads(): void {
  resetKeptReads();
  reads.clear();
  generation += 1;
}

/** 서버를 바꾸는 요청이 몇 번 끝났나 — 그 뒤로는 받아 둔 답을 새 것으로 치지 않는다. */
let writes = 0;

/** 앱이 서버를 바꾸는 요청(GET 이 아닌 것)을 끝낼 때마다 api 가 부른다. */
export function noteWrite(): void {
  writes += 1;
}

export const FRESH_MS = 30_000;

/**
 * 화면에 돌아올 때 방금 받은 것을 또 받지 않게 한다. 받은 지 30초 안이고, 그사이 앱이 서버를 바꾸지 않았고, 같은 계정일 때만
 * 새 것으로 친다. `begin` 은 요청을 보내기 직전에 부르고, 하나도 실패하지 않고 다 받았으면 돌려받은 함수를 부른다.
 */
export function createFreshGate(): { isFresh: () => boolean; begin: () => () => void } {
  type Mark = { at: number; writes: number; generation: number };
  let last: Mark | null = null;
  return {
    isFresh: () =>
      last !== null && Date.now() - last.at < FRESH_MS && last.writes === writes && last.generation === generation,
    begin: () => {
      const asked: Mark = { at: Date.now(), writes, generation };
      return () => {
        last = asked;
      };
    },
  };
}
