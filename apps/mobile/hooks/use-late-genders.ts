import { useEffect, useState } from 'react';

import * as engine from '@/lib/reading/tts/engine';
import type { VoiceEngine } from '@/lib/reading/voice-set';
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

/**
 * 목소리 고르기와 구간 고르기에 들어오면 상대역을 미리 준비한다. 이미 받은 모델은 메모리에 올리고,
 * 없으면 기기 목소리로 읽을 때 Wi-Fi에서만 받는다. 예시는 미리 만든 음성이 있어 받지 않는다.
 * 서버 답을 기다리면 받기와 엇갈려 예시인지는 대본의 입력 경로로 정한다.
 */
export function holdReadingVoice(fromSample: boolean, choice: () => Promise<VoiceEngine>) {
  const release = engine.hold();
  if (!fromSample) void engine.prepareInBackground(choice().then((e) => e === 'device'));
  return release;
}
