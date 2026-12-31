import { readSetting, saveSetting } from '../device-settings.ts';

/**
 * 파란 「누를 것 안내」는 첫 챌린지 참여를 끝낼 때까지만 보인다(SOMA-748 최종.pen 화면 메모).
 * 첫 참여작을 만들면 기기에 표시한다. 계정이 아니라 기기 기준이다.
 */
const FIRST_ENTRY_KEY = 'acttub.challenge.firstEntryDone';

export async function hasFinishedFirstChallenge(): Promise<boolean> {
  return (await readSetting(FIRST_ENTRY_KEY)) === '1';
}

export function markFirstChallengeFinished(): Promise<void> {
  return saveSetting(FIRST_ENTRY_KEY, '1');
}

/**
 * 첫 챌린지 화면(이번 주 대사 + 고르기)에서 「챌린지 둘러보기」를 고른 기기 — 그 뒤로는 기본 챌린지 홈을 보인다(SOMA-827).
 * 참여작을 올린 것(firstEntryDone)과 따로 둔다 — 둘러보기만 한 사람에게도 「누를 것 안내」는 첫 참여까지 남는다.
 */
const BROWSED_KEY = 'acttub.challenge.browsed';

export async function hasBrowsedChallenges(): Promise<boolean> {
  return (await readSetting(BROWSED_KEY)) === '1';
}

export function markChallengesBrowsed(): Promise<void> {
  return saveSetting(BROWSED_KEY, '1');
}
