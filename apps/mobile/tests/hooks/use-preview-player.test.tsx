import { renderHook } from '@testing-library/react-native';
import { useVideoPlayer } from 'expo-video';
import { Platform } from 'react-native';

import { usePreviewPlayer } from '@/hooks/use-preview-player';

let mockFocused = true;
jest.mock('expo-router/react-navigation', () => ({ useIsFocused: () => mockFocused }));
jest.mock('expo-video', () => ({ useVideoPlayer: jest.fn() }));

const useVideoPlayerMock = useVideoPlayer as jest.Mock;
/** 마지막으로 건 주소와, 그때 재생기에 건 설정. */
function lastPlayer() {
  const [source, setup] = useVideoPlayerMock.mock.calls.at(-1)!;
  const player = { play: jest.fn(), loop: undefined, muted: undefined, bufferOptions: undefined };
  setup(player);
  return { source, player };
}

beforeEach(() => {
  jest.clearAllMocks();
  mockFocused = true;
});

test('소리 없이 되풀이해 틀고, 안드로이드에서는 미리 받는 양을 줄인다', async () => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  await renderHook(() => usePreviewPlayer('file:///a.mp4'));
  const { source, player } = lastPlayer();
  expect(source).toBe('file:///a.mp4');
  expect(player).toMatchObject({ loop: true, muted: true, bufferOptions: { maxBufferBytes: 10 * 1024 * 1024 } });
  expect(player.play).toHaveBeenCalledTimes(1);
  os.restore();
});

test('직접 눌러 보는 미리보기는 저절로 틀지 않고 소리도 끄지 않는다', async () => {
  await renderHook(() => usePreviewPlayer('file:///a.mp4', { autoplay: false }));
  const { player } = lastPlayer();
  expect(player).toMatchObject({ loop: false, muted: false });
  expect(player.play).not.toHaveBeenCalled();
});

test('위에 다른 화면이 쌓이면 영상을 내려놓고 돌아오면 다시 건다', async () => {
  const { rerender } = await renderHook(() => usePreviewPlayer('file:///a.mp4'));
  mockFocused = false;
  await rerender({});
  expect(lastPlayer().source).toBeNull();
  mockFocused = true;
  await rerender({});
  expect(lastPlayer().source).toBe('file:///a.mp4');
});
