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

/** 넘겨 볼 다음 영상은 앞부분만 받아 둔다. 보기 시작하면 {@link fullVideoBuffer} 로 되돌린다. */
const NEXT_VIDEO_BUFFER = { preferredForwardBufferDuration: 3, minBufferForPlayback: 1, maxBufferBytes: 2 * 1024 * 1024 } as const;

export function nextVideoBuffer(player: BufferedPlayer): void {
  player.bufferOptions = { ...NEXT_VIDEO_BUFFER };
}

/** 보는 영상의 받아 두는 양. iOS 는 0 이면 시스템이 정한다. */
export function fullVideoBuffer(player: BufferedPlayer): void {
  player.bufferOptions = Platform.OS === 'android' ? { ...ANDROID_VIDEO_BUFFER } : { preferredForwardBufferDuration: 0 };
}
