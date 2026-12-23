import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import { FeedbackVideoCard } from '@/components/community/feedback-video-card';
import { api } from '@/lib/api';

jest.mock('@/lib/api', () => ({ api: { communityFeedbackVideo: jest.fn() } }));
const mockModal = jest.fn((_props: { uri: string | null }) => null);
jest.mock('@/components/practice-video-modal', () => ({
  PracticeVideoModal: (props: { uri: string | null; onClose: () => void }) => mockModal(props),
}));

const video = api.communityFeedbackVideo as jest.Mock;

beforeEach(() => {
  jest.clearAllMocks();
  video.mockReset();
});

test('재생 가능하면 영상 보기로 새로 받은 주소를 재생하고, 글쓴이에게만 공개 철회가 보인다', async () => {
  video.mockResolvedValue({ status: 'available', playback_url: 'https://play/x', playback_expires_at: null, duration_ms: 42_000 });
  const onWithdraw = jest.fn().mockResolvedValue(true);
  await render(<FeedbackVideoCard postId="p1" mine onWithdraw={onWithdraw} />);

  await fireEvent.press(await screen.findByRole('button', { name: '연습 영상 보기' }));
  expect(screen.getByText('0:42')).toBeOnTheScreen();
  await waitFor(() => expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: 'https://play/x' })));

  video.mockResolvedValue({ status: 'withdrawn', playback_url: null, playback_expires_at: null, duration_ms: null });
  await fireEvent.press(screen.getByRole('button', { name: '영상 공개 철회' }));
  await waitFor(() => expect(onWithdraw).toHaveBeenCalled());
  expect(await screen.findByText('영상 공개를 철회했어요. 다른 사람은 이 영상을 볼 수 없어요.')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '연습 영상 보기' })).not.toBeOnTheScreen();
});

test('다른 사람에게는 공개 철회 버튼이 없다', async () => {
  video.mockResolvedValue({ status: 'available', playback_url: 'https://play/x', playback_expires_at: null, duration_ms: 1000 });
  const view = await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);
  await screen.findByRole('button', { name: '연습 영상 보기' });
  expect(screen.queryByRole('button', { name: '영상 공개 철회' })).not.toBeOnTheScreen();
  await view.unmount();
});

test('원본이 삭제되거나 파기돼 쓸 수 없는 영상은 재생 없이 안내만 보인다', async () => {
  video.mockResolvedValue({ status: 'unavailable', playback_url: null, playback_expires_at: null, duration_ms: null });
  await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);
  expect(await screen.findByText(/더 이상 볼 수 없어요/)).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '연습 영상 보기' })).not.toBeOnTheScreen();
});

test('불러오지 못하면 다시 시도할 수 있다', async () => {
  video.mockRejectedValueOnce(new Error('offline'));
  await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);
  video.mockResolvedValue({ status: 'available', playback_url: 'https://play/x', playback_expires_at: null, duration_ms: null });
  await fireEvent.press(await screen.findByRole('button', { name: '다시 시도' }));
  expect(await screen.findByRole('button', { name: '연습 영상 보기' })).toBeOnTheScreen();
});

test('글을 연 지 오래됐어도 누를 때 받은 새 주소로 재생한다', async () => {
  video.mockResolvedValueOnce({ status: 'available', playback_url: 'https://play/old', playback_expires_at: null, duration_ms: 1000 });
  video.mockResolvedValueOnce({ status: 'available', playback_url: 'https://play/new', playback_expires_at: null, duration_ms: 1000 });
  await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);

  await fireEvent.press(await screen.findByRole('button', { name: '연습 영상 보기' }));

  await waitFor(() => expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: 'https://play/new' })));
  expect(mockModal).not.toHaveBeenCalledWith(expect.objectContaining({ uri: 'https://play/old' }));
});

test('글을 연 뒤 볼 수 없게 된 영상은 누르면 재생 대신 안내로 바뀐다', async () => {
  video.mockResolvedValueOnce({ status: 'available', playback_url: 'https://play/old', playback_expires_at: null, duration_ms: 1000 });
  video.mockResolvedValueOnce({ status: 'unavailable', playback_url: null, playback_expires_at: null, duration_ms: null });
  await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);

  await fireEvent.press(await screen.findByRole('button', { name: '연습 영상 보기' }));

  expect(await screen.findByText(/더 이상 볼 수 없어요/)).toBeOnTheScreen();
  expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: null }));
});

test('누를 때 주소를 못 받으면 재생 창을 열지 않고 다시 시도를 보인다', async () => {
  video.mockResolvedValueOnce({ status: 'available', playback_url: 'https://play/old', playback_expires_at: null, duration_ms: 1000 });
  video.mockRejectedValueOnce(new Error('offline'));
  await render(<FeedbackVideoCard postId="p1" mine={false} onWithdraw={jest.fn()} />);

  await fireEvent.press(await screen.findByRole('button', { name: '연습 영상 보기' }));

  expect(await screen.findByRole('button', { name: '다시 시도' })).toBeOnTheScreen();
  expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: null }));
});
