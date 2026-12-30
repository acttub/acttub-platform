import { Platform } from 'react-native';

/**
 * 안드로이드 영상 플레이어가 미리 받아 두는 양(SOMA-699). 기본은 20초·크기 제한 없음이라 플레이어 하나가 앱 메모리를
 * 20MB 넘게 잡았고, 영상 화면이 여러 개 겹친 긴 세션에서 앱 메모리(256MB)가 차 꺼졌다. 연습·참여작 영상은 1분 남짓이라
 * 10초·10MB 면 끊기지 않고 볼 수 있다.
 */
export const ANDROID_VIDEO_BUFFER = {
  preferredForwardBufferDuration: 10,
  minBufferForPlayback: 2,
  maxBufferBytes: 10 * 1024 * 1024,
} as const;

type BufferedPlayer = { bufferOptions: object };

/** useVideoPlayer 의 setup 에서 부른다. iOS 는 시스템이 알아서 정하므로 손대지 않는다. */
export function limitVideoBuffer(player: BufferedPlayer): void {
  if (Platform.OS !== 'android') return;
  player.bufferOptions = { ...ANDROID_VIDEO_BUFFER };
}
