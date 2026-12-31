import { act, renderHook } from '@testing-library/react-native';
import { createAudioPlayer } from 'expo-audio';

import { useRecordingPlayer } from '@/hooks/use-recording-player';
import type { SessionRecording } from '@/lib/reading/types';

jest.mock('expo-router', () => {
  const { useEffect } = jest.requireActual('react');
  return { useFocusEffect: (effect: () => void | (() => void)) => useEffect(effect, [effect]) };
});
type Status = { didJustFinish?: boolean; currentTime?: number; playbackState?: string };
type Player = { uri: string; play: jest.Mock; release: jest.Mock; seekTo: jest.Mock; emit: (status: Status) => void };
const mockPlayers: Player[] = [];
jest.mock('expo-audio', () => ({
  createAudioPlayer: jest.fn((source: { uri: string }) => {
    let listener: (status: Status) => void = () => undefined;
    const player = {
      uri: source.uri,
      play: jest.fn(),
      pause: jest.fn(),
      remove: jest.fn(),
      release: jest.fn(),
      seekTo: jest.fn(async () => undefined),
      addListener: (_event: string, fn: typeof listener) => {
        listener = fn;
      },
      emit: (status: Status) => listener(status),
    };
    mockPlayers.push(player);
    return player;
  }),
}));

const rec = (id: string, over: Partial<SessionRecording> = {}): SessionRecording => ({
  id,
  line_id: id,
  attempt_no: 1,
  duration_ms: 1500,
  content_type: 'audio/mp4',
  byte_size: 1000,
  transcript: null,
  transcript_source: 'none',
  matched: null,
  playback_url: `https://cdn.test/${id}.m4a`,
  playback_expires_at: '2999-01-01T00:00:00Z',
  ...over,
});
const expired = (id: string) => rec(id, { playback_expires_at: '2000-01-01T00:00:00Z' });

const refresh = jest.fn<Promise<SessionRecording[]>, []>();
const onFailed = jest.fn();

beforeEach(() => {
  jest.clearAllMocks();
  mockPlayers.length = 0;
  refresh.mockResolvedValue([]);
});

const open = () => renderHook(() => useRecordingPlayer({ refresh, onFailed }));

test('누르면 틀고, 다시 누르거나 끝까지 들으면 멈춘다', async () => {
  const { result } = await open();
  await act(async () => result.current.toggle('a', rec('a')));
  expect(result.current.playingKey).toBe('a');
  expect(mockPlayers[0].play).toHaveBeenCalledTimes(1);

  await act(async () => result.current.toggle('a', rec('a')));
  expect(result.current.playingKey).toBeNull();
  expect(mockPlayers[0].release).toHaveBeenCalled();

  await act(async () => result.current.toggle('a', rec('a')));
  await act(async () => mockPlayers[1].emit({ didJustFinish: true }));
  expect(result.current.playingKey).toBeNull();
  expect(refresh).not.toHaveBeenCalled();
  expect(onFailed).not.toHaveBeenCalled();
});

test('주소가 만료됐으면 새 주소로 틀고, 새 주소도 없으면 알린다', async () => {
  const { result } = await open();
  refresh.mockResolvedValueOnce([rec('b'), rec('a', { playback_url: 'https://cdn.test/fresh.m4a' })]);
  await act(async () => result.current.toggle('a', expired('a')));
  expect(mockPlayers.map((p) => p.uri)).toEqual(['https://cdn.test/fresh.m4a']);

  await act(async () => result.current.toggle('b', expired('b')));
  expect(onFailed).toHaveBeenCalledTimes(1);
  expect(result.current.playingKey).toBeNull();
  expect(mockPlayers).toHaveLength(1);
});

test('틀다가 재생기가 실패하면 알린다', async () => {
  const { result } = await open();
  await act(async () => result.current.toggle('a', rec('a')));
  await act(async () => mockPlayers[0].emit({ playbackState: 'failed' }));
  expect(onFailed).toHaveBeenCalledTimes(1);
  expect(result.current.playingKey).toBeNull();
});

test('주소를 다시 받는 사이 다른 것을 틀거나 멈추거나 화면을 떠나면, 늦게 온 답은 틀지도 알리지도 않는다', async () => {
  const { result, unmount } = await open();
  const answers: ((list: SessionRecording[]) => void)[] = [];
  refresh.mockImplementation(() => new Promise((resolve) => answers.push(resolve)));

  await act(async () => result.current.toggle('a', expired('a')));
  await act(async () => result.current.toggle('b', rec('b')));
  await act(async () => answers[0]([rec('a')]));
  expect(mockPlayers.map((p) => p.uri)).toEqual(['https://cdn.test/b.m4a']);
  expect(result.current.playingKey).toBe('b');

  await act(async () => result.current.toggle('a', expired('a')));
  await act(async () => result.current.toggle('a', expired('a')));
  await act(async () => answers[1]([]));

  await act(async () => result.current.toggle('a', expired('a')));
  await unmount();
  await act(async () => answers[2]([]));
  expect(mockPlayers).toHaveLength(1);
  expect(mockPlayers[0].release).toHaveBeenCalled();
  expect(onFailed).not.toHaveBeenCalled();
});

test('구간만 들을 때는 그 자리로 옮긴 뒤 틀고, 시계가 아니라 재생 위치가 끝을 지나면 멈춘다', async () => {
  jest.useFakeTimers();
  try {
    const { result } = await open();
    await act(async () => result.current.toggle('word', rec('a'), { range: { fromMs: 250, toMs: 950 } }));
    expect(createAudioPlayer).toHaveBeenCalledWith({ uri: 'https://cdn.test/a.m4a' }, { updateInterval: 50 });
    expect(mockPlayers[0].seekTo).toHaveBeenCalledWith(0.25, 0, 0);
    expect(mockPlayers[0].play).toHaveBeenCalled();

    // 소리를 불러오느라 오래 걸려도 아직 듣지 않은 단어를 끊지 않는다.
    await act(async () => jest.advanceTimersByTime(10_000));
    await act(async () => mockPlayers[0].emit({ currentTime: 0.94 }));
    expect(result.current.playingKey).toBe('word');
    await act(async () => mockPlayers[0].emit({ currentTime: 0.95 }));
    expect(result.current.playingKey).toBeNull();
    expect(mockPlayers[0].release).toHaveBeenCalled();
  } finally {
    jest.useRealTimers();
  }
});
