import { useIsFocused } from 'expo-router/react-navigation';
import { useVideoPlayer, type VideoPlayer } from 'expo-video';

import { limitVideoBuffer } from '@/lib/video-memory';

/**
 * 화면 안에 두는 미리보기 영상의 재생기. 소리 없이 되풀이해 틀고, `autoplay: false` 면 직접 눌러 볼 때까지 세워 둔다.
 * 위에 다른 화면이 쌓인 동안은 영상을 내려놓는다 — useVideoPlayer 는 주소가 바뀌면 옛 재생기를 놓으므로 아래 화면이 메모리를
 * 잡고 있지 않는다. 돌아오면 다시 불러온다(SOMA-699).
 */
export function usePreviewPlayer(uri: string | null, { autoplay = true }: { autoplay?: boolean } = {}): VideoPlayer {
  const focused = useIsFocused();
  return useVideoPlayer(focused ? uri : null, (p) => {
    limitVideoBuffer(p);
    p.loop = autoplay;
    p.muted = autoplay;
    if (autoplay) p.play();
  });
}
