import { useSyncExternalStore } from 'react';

import { getFirstTimeState, getFirstUserInProgress, subscribeFirstTimeState } from '@/lib/practice/first-time';

/** 첫 사용자로 확인됐는가(lib/practice/first-time). 아직 모르면 false. */
export function useFirstTimeUser(): boolean {
  return useSyncExternalStore(subscribeFirstTimeState, getFirstTimeState) === 'first';
}

/** 하단바를 숨길까 — 첫 사용자 중 진행 중인 연습이 하나도 없는 사람만(firstUserHasPracticeInProgress). */
export function useHideTabBarForFirstUser(): boolean {
  const firstTime = useFirstTimeUser();
  const inProgress = useSyncExternalStore(subscribeFirstTimeState, getFirstUserInProgress);
  return firstTime && !inProgress;
}
