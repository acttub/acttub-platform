import { useEffect, useState } from 'react';

import { confirmedVideoFor, onLibraryChange, pendingLibraryUploads } from '@/lib/library/library-runner';

/**
 * 보관함에 넣은 영상 하나의 지금 상태. 새 연습·챌린지 올리기·홈 카드·장면 코칭이 같은 것을 읽는다.
 * missing — 대기 줄에도 없고 확정된 적도 없다(사용자가 버렸거나 지웠다).
 */
export type LibraryVideo =
  | { state: 'uploading' }
  | { state: 'ready'; videoId: string }
  /** 지금 올리고 있지 않다. error 는 대기열이 적은 까닭이다(lib/library/video-checks 의 videoErrorMessage 가 문구로 바꾼다). */
  | { state: 'failed'; error: string }
  | { state: 'missing' };

/** 대기 줄을 먼저 본다 — 확정되면 영상 id 를 적은 뒤에 줄에서 빠지므로, 줄에 없으면 id 가 이미 있다. */
export async function readLibraryVideo(owner: string, pendingId: string): Promise<LibraryVideo> {
  const entry = (await pendingLibraryUploads(owner)).find((e) => e.id === pendingId);
  if (entry) return entry.lastError ? { state: 'failed', error: entry.lastError } : { state: 'uploading' };
  const videoId = await confirmedVideoFor(pendingId);
  return videoId ? { state: 'ready', videoId } : { state: 'missing' };
}

/** 보관함에 넣은 영상이 확정되거나 실패하기를 기다린다. 아직이면 둘 다 null 이다. */
export function useLibraryVideo(pendingId: string | null, owner: string | null | undefined): { videoId: string | null; error: string | null } {
  const [found, setFound] = useState<{ pendingId: string; video: LibraryVideo } | null>(null);
  useEffect(() => {
    if (!pendingId || !owner) return;
    let alive = true;
    const check = () =>
      void readLibraryVideo(owner, pendingId)
        .then((video) => alive && setFound({ pendingId, video }))
        .catch(() => undefined);
    check();
    const off = onLibraryChange(check);
    return () => {
      alive = false;
      off();
    };
  }, [pendingId, owner]);
  const video = found?.pendingId === pendingId ? found?.video : null;
  return {
    videoId: video?.state === 'ready' ? video.videoId : null,
    error: video?.state === 'failed' ? video.error : null,
  };
}
