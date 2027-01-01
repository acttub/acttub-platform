import { act, fireEvent, render, screen } from '@testing-library/react-native';

import PastVideosScreen from '@/app/past-videos';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { forgetLocalCopy } from '@/lib/library/library-runner';
import type { Video } from '@/lib/library/types';
import { takePickedVideo } from '@/lib/practice/picked-video';

const mockRouter = { back: jest.fn(), push: jest.fn() };
jest.mock('expo-router', () => ({ Stack: { Screen: () => null }, useRouter: () => mockRouter }));
jest.mock('@/lib/api', () => ({ api: { listVideos: jest.fn(), deleteVideo: jest.fn(), purgeVideoFile: jest.fn() } }));
jest.mock('@/lib/library/library-runner', () => ({ forgetLocalCopy: jest.fn(async () => undefined) }));

const listVideos = api.listVideos as jest.Mock;
const deleteVideo = api.deleteVideo as jest.Mock;
const purgeVideoFile = api.purgeVideoFile as jest.Mock;

const video = (id: string, overrides: Partial<Video> = {}): Video => ({
  id,
  duration_ms: 42_400,
  byte_size: 1,
  content_type: 'video/mp4',
  favorite: false,
  practice_title: null,
  purged_at: null,
  created_at: new Date().toISOString(),
  usage: { practice_count: 0, entry_count: 0 },
  playback_url: null,
  playback_expires_at: null,
  poster_url: `https://cdn/${id}.jpg?sig=1`,
  ...overrides,
});

const tile = (id: string) => screen.getByTestId(`past-video-${id}`);
const confirmDelete = async () => {
  const buttons = await screen.findAllByRole('button', { name: '지우기' });
  await fireEvent.press(buttons[buttons.length - 1]);
};

beforeEach(() => {
  jest.clearAllMocks();
  takePickedVideo();
  listVideos.mockResolvedValue({ videos: [video('v1'), video('v2', { usage: { practice_count: 2, entry_count: 0 } })], next_cursor: null });
  deleteVideo.mockResolvedValue(undefined);
  purgeVideoFile.mockResolvedValue(undefined);
});

test('영상을 누르면 새 연습 화면에 넘기고 돌아간다', async () => {
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v1');
  expect(screen.getAllByText('0:42')).toHaveLength(2);
  expect(screen.getAllByText('오늘')).toHaveLength(2);

  await fireEvent.press(tile('v2'));
  expect(takePickedVideo()).toEqual({ videoId: 'v2', pendingId: null, uri: null, playbackUrl: null, durationMs: 42_400 });
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
});

test('이미 지운 영상은 빼고, 한 쪽이 모두 지운 영상이면 볼 것이 나올 때까지 이어 받는다', async () => {
  const purged = { purged_at: '2026-12-01T00:00:00Z' };
  listVideos
    .mockResolvedValueOnce({ videos: [video('gone1', purged), video('gone2', purged)], next_cursor: 'c1' })
    .mockResolvedValueOnce({ videos: [video('gone3', purged), video('v3')], next_cursor: null });
  await render(<PastVideosScreen />);

  expect(await screen.findByTestId('past-video-v3')).toBeOnTheScreen();
  expect(screen.queryByTestId('past-video-gone1')).not.toBeOnTheScreen();
  expect(screen.queryByTestId('past-video-gone3')).not.toBeOnTheScreen();
  expect(listVideos.mock.calls).toEqual([['all', undefined], ['all', 'c1']]);
});

test('끝까지 내리면 다음 쪽을 이어 붙인다', async () => {
  listVideos
    .mockResolvedValueOnce({ videos: [video('v1')], next_cursor: 'c1' })
    .mockResolvedValueOnce({ videos: [video('v2')], next_cursor: null });
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v1');

  await act(async () => screen.getByTestId('past-videos').props.onEndReached());
  expect(await screen.findByTestId('past-video-v2')).toBeOnTheScreen();
  expect(tile('v1')).toBeOnTheScreen();
  await act(async () => screen.getByTestId('past-videos').props.onEndReached());
  expect(listVideos).toHaveBeenCalledTimes(2);
});

test('다음 쪽을 다시 받는 동안 오류를 걷고 보던 영상을 그대로 둔다', async () => {
  let finish!: () => void;
  listVideos
    .mockResolvedValueOnce({ videos: [video('v1')], next_cursor: 'c1' })
    .mockRejectedValueOnce(new Error('down'))
    .mockReturnValueOnce(new Promise((resolve) => {
      finish = () => resolve({ videos: [video('v2')], next_cursor: null });
    }));
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v1');
  await act(async () => screen.getByTestId('past-videos').props.onEndReached());
  await fireEvent.press(await screen.findByRole('button', { name: '다시 시도' }));
  expect(screen.queryByText('영상을 불러오지 못했어요.')).not.toBeOnTheScreen();
  expect(tile('v1')).toBeOnTheScreen();
  expect(listVideos.mock.calls).toEqual([['all', undefined], ['all', 'c1'], ['all', 'c1']]);
  await act(async () => finish());
  expect(tile('v2')).toBeOnTheScreen();
});

test('아무 데도 쓰지 않은 영상은 통째로 지우고 폰의 사본도 지운다', async () => {
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v1');
  await fireEvent.press(screen.getByRole('button', { name: '지우기' }));
  expect(screen.getByText('지울 영상을 누르세요.')).toBeOnTheScreen();
  await fireEvent.press(tile('v1'));

  expect(await screen.findByText('영상을 지울까요?')).toBeOnTheScreen();
  expect(deleteVideo).not.toHaveBeenCalled();
  await confirmDelete();
  expect(deleteVideo).toHaveBeenCalledWith('v1');
  expect(purgeVideoFile).not.toHaveBeenCalled();
  expect(forgetLocalCopy).toHaveBeenCalledWith('v1');
  expect(screen.queryByTestId('past-video-v1')).not.toBeOnTheScreen();
  expect(tile('v2')).toBeOnTheScreen();
  // 지우는 동안에는 눌러도 고르지 않는다.
  expect(mockRouter.back).not.toHaveBeenCalled();
  expect(takePickedVideo()).toBeNull();
});

test('연습에 쓴 영상은 기록을 남기고 영상 파일만 지운다', async () => {
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v2');
  await fireEvent.press(screen.getByRole('button', { name: '지우기' }));
  await fireEvent.press(tile('v2'));
  expect(await screen.findByText('노트와 대화는 남아요. 영상은 다시 볼 수 없어요.')).toBeOnTheScreen();
  await confirmDelete();

  expect(purgeVideoFile).toHaveBeenCalledWith('v2');
  expect(deleteVideo).not.toHaveBeenCalled();
  expect(screen.queryByTestId('past-video-v2')).not.toBeOnTheScreen();
});

test('챌린지에 공개한 영상은 지우지 못하는 까닭을 알리고 목록에 남긴다', async () => {
  purgeVideoFile.mockRejectedValue(new ApiError(409, 'video_in_public_entry', 'video_in_public_entry', 'video_in_public_entry'));
  await render(<PastVideosScreen />);
  await screen.findByTestId('past-video-v2');
  await fireEvent.press(screen.getByRole('button', { name: '지우기' }));
  await fireEvent.press(tile('v2'));
  await confirmDelete();

  expect(await screen.findByText('영상을 지우지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('챌린지에 공개한 영상이에요. 챌린지 기록에서 비공개로 바꾸거나 지운 뒤에 지울 수 있어요.')).toBeOnTheScreen();
  expect(tile('v2')).toBeOnTheScreen();
  expect(forgetLocalCopy).not.toHaveBeenCalled();
});

test('영상이 없으면 그렇게 알리고 지우기 버튼을 두지 않는다', async () => {
  listVideos.mockResolvedValue({ videos: [], next_cursor: null });
  await render(<PastVideosScreen />);
  expect(await screen.findByText('아직 찍은 영상이 없어요')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '지우기' })).not.toBeOnTheScreen();
});

test('못 불러오면 다시 시도할 수 있다', async () => {
  listVideos.mockRejectedValueOnce(new Error('down'));
  await render(<PastVideosScreen />);
  expect(await screen.findByText('영상을 불러오지 못했어요.')).toBeOnTheScreen();
  expect(screen.queryByText('아직 찍은 영상이 없어요')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByTestId('past-video-v1')).toBeOnTheScreen();
});
