import { VideoView } from 'expo-video';
import { useState } from 'react';
import { StyleSheet } from 'react-native';

import { usePreviewPlayer } from '@/hooks/use-preview-player';

/** 이번 주 대사 카드 바탕에 까는 참여작 예시 영상. 터치는 카드가 받는다. */
export function ExampleVideo({ uri }: { uri: string }) {
  const player = usePreviewPlayer(uri);
  /** 첫 장면이 그려지기 전의 VideoView 는 검은 상자다 — 그려질 때까지 숨겨 카드 바탕만 보이게 한다. */
  const [drawn, setDrawn] = useState<string | null>(null);
  return (
    <VideoView
      style={[StyleSheet.absoluteFill, { opacity: drawn === uri ? 1 : 0 }]}
      player={player}
      contentFit="cover"
      nativeControls={false}
      pointerEvents="none"
      onFirstFrameRender={() => setDrawn(uri)}
    />
  );
}
