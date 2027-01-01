import { useState } from 'react';

import { PracticeVideoModal } from '@/components/practice-video-modal';
import { useLoad } from '@/hooks/use-load';

/**
 * 재생 주소가 10분만 사는 영상 하나. 열 때 상태를 받고, 재생을 누를 때마다 주소를 새로 받아 연다 — 받아 둔 주소로 재생하지
 * 않으므로 화면을 오래 열어 둬도 재생되고, 그사이 없어진 영상은 재생되지 않는다. `player` 를 화면 맨 아래에 그린다.
 */
export function useFreshVideo<Video extends { playback_url?: string | null; purged_at?: string | null }, Key>(
  key: Key,
  fetch: (key: NonNullable<Key>) => Promise<Video>,
) {
  const video = useLoad(key, fetch);
  const [opening, setOpening] = useState(false);
  const [playing, setPlaying] = useState<string | null>(null);
  const play = async () => {
    setOpening(true);
    const latest = await video.reload();
    setOpening(false);
    setPlaying(latest?.purged_at ? null : (latest?.playback_url ?? null));
  };
  return { ...video, opening, play, player: <PracticeVideoModal uri={playing} onClose={() => setPlaying(null)} /> };
}
