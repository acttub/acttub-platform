import { useCallback, useEffect, useState } from 'react';

import { useFocusRefresh } from '@/hooks/use-focus-refresh';
import { api } from '@/lib/api';
import { loadExampleUrl } from '@/lib/challenge/example-pick';
import { useSeenOnce } from '@/hooks/use-seen-once';
import type { ChallengeCard, ChallengeListResponse } from '@/lib/challenge/types';
import { lastWeekResult } from '@/lib/challenge/week-result';
import { lastRead } from '@/lib/last-reads';

/** 끝난 지 7일 안의 공식 챌린지(지난주). 없거나 못 읽었으면 null, 아직 모르면 undefined. 화면에 들어올 때마다 다시 읽는다. */
export function useLastWeek(): ChallengeCard | null | undefined {
  const [lastWeek, setLastWeek] = useState<ChallengeCard | null | undefined>(() => {
    const ended = lastRead<ChallengeListResponse>('challengesEnded');
    return ended && lastWeekResult(ended.challenges);
  });
  const refresh = useCallback(
    () => api.listChallenges({ tab: 'ended' })
      .then((result) => setLastWeek(lastWeekResult(result.challenges)))
      .catch(() => setLastWeek(null)),
    [],
  );
  useFocusRefresh(refresh);
  return lastWeek;
}

/**
 * 이번 주 대사 카드에 틀어 줄 참여작 예시 영상 주소(SOMA-920).
 * 지난주 선정작을 먼저 쓰고, 없으면 이번 주 좋아요 순 첫 재생 가능 참여작. 없으면 null.
 * `refreshKey`가 바뀌면(예: 이번 주 참여작 수) 다시 고른다.
 */
export function useExampleUrl(featuredId: string | null, lastWeek: ChallengeCard | null | undefined, refreshKey?: number): string | null {
  const [url, setUrl] = useState<string | null>(null);
  const lastWeekId = lastWeek === undefined ? undefined : (lastWeek?.id ?? null);
  const seen = useSeenOnce();
  // 탭을 바꿀 때 카드를 한 번 그린 뒤 이전 주소를 비운다. 그리면서 비우면 재생 순서가 달라진다.
  useEffect(() => {
    setUrl(null);
    if (!seen || !featuredId || lastWeekId === undefined) return;
    let live = true;
    void loadExampleUrl({ lastWeekId, featuredId })
      .then((next) => live && setUrl(next))
      .catch(() => undefined);
    return () => {
      live = false;
    };
  }, [seen, featuredId, lastWeekId, refreshKey]);
  return url;
}
