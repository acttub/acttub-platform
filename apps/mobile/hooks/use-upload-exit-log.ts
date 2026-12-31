import { useEffect, useMemo, useRef } from 'react';

import { useLatestRef } from '@/hooks/use-latest-ref';
import { logEvent } from '@/lib/analytics';
import {
  PRACTICE_UPLOAD_EVENTS,
  startBlockReason,
  startBlockedParams,
  uploadExitParams,
  videoPickedParams,
  videoReadyParams,
  type PickSource,
  type StartState,
} from '@/lib/practice/upload-events';

/**
 * 새 연습 화면에서 어디서 멈추는지 센다(SOMA-698, lib/practice/upload-events). 시작하지 않고 화면을 떠나면 그때의
 * `state`로 나간 지점을 남긴다. 돌려주는 함수들은 렌더마다 바뀌지 않는다.
 */
export function useUploadExitLog(state: StartState) {
  const latest = useLatestRef(state);
  const visit = useRef({ openedAt: Date.now(), source: null as PickSource | null, pendingSince: null as number | null, blockedTaps: 0, started: false });
  useEffect(() => {
    const { current } = visit;
    return () => {
      if (current.started) return;
      logEvent(PRACTICE_UPLOAD_EVENTS.screenExit, uploadExitParams({ ...latest.current, ...current, now: Date.now() }));
    };
  }, [latest]);
  return useMemo(
    () => ({
      picked(source: PickSource, video: { videoId: string | null; pendingId: string | null; durationMs: number | null }) {
        const needsUpload = Boolean(video.pendingId && !video.videoId);
        visit.current.source = source;
        visit.current.pendingSince = needsUpload ? Date.now() : null;
        logEvent(PRACTICE_UPLOAD_EVENTS.videoPicked, videoPickedParams(source, needsUpload, video.durationMs));
      },
      /** 올리던 영상이 확정됐다. */
      ready() {
        const { pendingSince, source } = visit.current;
        if (pendingSince === null) return;
        logEvent(PRACTICE_UPLOAD_EVENTS.videoReady, videoReadyParams(source ?? 'library', Date.now() - pendingSince));
        visit.current.pendingSince = null;
      },
      /** 준비가 안 된(회색) 질문 받기를 눌렀다. */
      blocked() {
        const reason = startBlockReason(latest.current);
        if (!reason) return;
        visit.current.blockedTaps += 1;
        logEvent(PRACTICE_UPLOAD_EVENTS.startBlocked, startBlockedParams(reason));
      },
      started() {
        visit.current.started = true;
      },
    }),
    [latest],
  );
}
