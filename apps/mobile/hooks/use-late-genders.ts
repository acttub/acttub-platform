import { useEffect, useState } from 'react';

import { refreshCurrent, type SavedScript } from '@/lib/reading/store';

const WAIT_MS = 2_000;
const MAX_READS = 5;

/** 배역의 성별이 아직 비어 있는 대본인가. 서버가 한 번에 채우므로 하나라도 있으면 채운 것이다. 예시 대본은 채우지 않는다. */
const lacksGenders = (script: SavedScript | null) =>
  !!script && script.source !== 'sample' && script.characters.length > 0 && script.characters.every((c) => !c.gender);

/**
 * 막 넣은 대본의 성별을 기다린다. 서버는 대본을 바로 나눠 주고 배역의 성별은 몇 초 뒤에 채우는데, 그때 자동 목소리도 성별에 맞게
 * 바뀐다. 여기서 다시 읽지 않으면 화면에서 본 목소리와 연습 때 목소리가 다르다. 끝내 비어 있으면 모르는 채로 둔다.
 */
export function useLateGenders(script: SavedScript | null, waiting: boolean, onFilled: (script: SavedScript) => void): void {
  const [reads, setReads] = useState(0);
  const pending = waiting && reads < MAX_READS && lacksGenders(script);
  useEffect(() => {
    if (!pending) return;
    const timer = setTimeout(() => {
      const next = () => setReads((n) => n + 1);
      refreshCurrent().then((fresh) => {
        if (fresh && !lacksGenders(fresh)) onFilled(fresh);
        next();
      }, next);
    }, WAIT_MS);
    return () => clearTimeout(timer);
  }, [pending, reads, onFilled]);
}
