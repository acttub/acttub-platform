import type { useRouter } from 'expo-router';

import { logEvent } from '@/lib/analytics';
import { canPerform } from '@/lib/challenge/browse';
import type { ChallengeCard } from '@/lib/challenge/types';

/** 「나도 이 대사 연기하기」 — 그 챌린지의 대사로 카메라를 연다. 끝난 챌린지는 열지 않는다. */
export function openChallengeRecording(router: Pick<ReturnType<typeof useRouter>, 'push'>, challenge: ChallengeCard): void {
  if (!canPerform(challenge)) return;
  logEvent('challenge_perform_tap', { id: challenge.id });
  router.push({
    pathname: '/record-video',
    params: { mode: 'challenge', challengeId: challenge.id, line: challenge.line, work: challenge.work },
  });
}
