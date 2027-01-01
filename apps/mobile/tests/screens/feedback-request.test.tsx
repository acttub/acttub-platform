import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import FeedbackRequestScreen from '@/app/feedback-request';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';

const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
const mockNavigation = { setOptions: jest.fn() };
jest.mock('expo-router/react-navigation', () => ({ useNavigation: () => mockNavigation, usePreventRemove: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: { getVideo: jest.fn(), createFeedbackRequest: jest.fn() },
}));
const mockModal = jest.fn((_props: { uri: string | null }) => null);
jest.mock('@/components/practice-video-modal', () => ({
  PracticeVideoModal: (props: { uri: string | null; onClose: () => void }) => mockModal(props),
}));

const getVideo = api.getVideo as jest.Mock;
const create = api.createFeedbackRequest as jest.Mock;
/** 지금 화면이 나가기를 막고 있는가와, 막혔을 때 불리는 콜백(뒤로 버튼·안드로이드 뒤로 키가 같은 길로 온다). */
const preventRemove = () => (jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock).mock.lastCall as [boolean, (event: { repeat: () => void }) => void];
const leave = async () => {
  const repeat = jest.fn();
  await act(async () => preventRemove()[1]({ repeat }));
  return repeat;
};
const submit = () => screen.getByRole('button', { name: '피드백 요청 올리기' });

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = { videoId: 'v1' };
  getVideo.mockResolvedValue({ id: 'v1', duration_ms: 42_000, purged_at: null, playback_url: 'https://play/x' });
});

test('영상·질문 미리보기와 공개 안내를 보여 주고, 안내를 확인해야 올리기가 켜지며, 올리면 그 글로 간다', async () => {
  create.mockResolvedValue({ post_id: 'p9' });
  await render(<FeedbackRequestScreen />);

  expect(await screen.findByText('연습 영상 1개')).toBeOnTheScreen();
  expect(screen.getByText('0:42')).toBeOnTheScreen();
  expect(screen.getByText(/얼굴과 목소리가 그대로 드러날 수 있어요/)).toBeOnTheScreen();
  expect(screen.getByText(/다른 연습 기록·대본·AI 코칭 대화는 올라가지 않아요/)).toBeOnTheScreen();
  expect(screen.getByText('궁금한 점을 적으면 여기에 보여요')).toBeOnTheScreen();
  expect(submit()).toBeDisabled();

  await fireEvent.changeText(screen.getByLabelText('궁금한 점'), '첫 대사가 빨라 보이나요?');
  expect(screen.getAllByText('첫 대사가 빨라 보이나요?').length).toBeGreaterThan(0);
  expect(submit()).toBeDisabled();
  await fireEvent.press(screen.getByRole('checkbox', { name: '얼굴과 목소리가 공개되는 것을 확인했어요' }));
  expect(submit()).toBeEnabled();
  expect(create).not.toHaveBeenCalled();

  await fireEvent.press(submit());
  await waitFor(() => expect(create).toHaveBeenCalledWith({ video_id: 'v1', question: '첫 대사가 빨라 보이나요?', request_id: expect.any(String) }));
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p9' } });
});

test('취소하면 아무것도 올리지 않고 돌아간다', async () => {
  await render(<FeedbackRequestScreen />);
  await screen.findByText('연습 영상 1개');
  await fireEvent.press(screen.getByRole('button', { name: '취소' }));
  expect(mockRouter.back).toHaveBeenCalled();
  expect(create).not.toHaveBeenCalled();
});

test('쓰던 질문이 있으면 나가기 전에 버릴지 묻고, 올린 뒤에는 묻지 않는다', async () => {
  create.mockResolvedValue({ post_id: 'p9' });
  await render(<FeedbackRequestScreen />);
  await screen.findByText('연습 영상 1개');
  expect(preventRemove()[0]).toBe(false);
  await fireEvent.changeText(screen.getByLabelText('궁금한 점'), '첫 대사가 빨라 보이나요?');
  expect(preventRemove()[0]).toBe(true);
  expect(await leave()).not.toHaveBeenCalled();
  await fireEvent.press(screen.getAllByRole('button', { name: '취소' }).at(-1)!);

  await fireEvent.press(screen.getByRole('checkbox', { name: '얼굴과 목소리가 공개되는 것을 확인했어요' }));
  await fireEvent.press(submit());
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
  expect(await leave()).toHaveBeenCalledTimes(1);
});

test('연락처가 든 질문은 질문 칸에 이유를 보이고, 영상이 파기됐으면 올릴 수 없다', async () => {
  create.mockRejectedValue(new ApiError(422, 'x', 'community_contact_info', 'community_contact_info'));
  await render(<FeedbackRequestScreen />);
  await screen.findByText('연습 영상 1개');
  await fireEvent.changeText(screen.getByLabelText('궁금한 점'), '카톡 abc 로 연락 주세요');
  await fireEvent.press(screen.getByRole('checkbox', { name: '얼굴과 목소리가 공개되는 것을 확인했어요' }));
  await fireEvent.press(submit());
  expect(await screen.findByText('연락처는 올릴 수 없어요. 지우고 다시 올려 주세요.')).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('파기된 영상은 안내만 보이고 올리기는 꺼져 있다', async () => {
  getVideo.mockResolvedValue({ id: 'v1', duration_ms: 42_000, purged_at: '2026-12-01T00:00:00Z', playback_url: null });
  await render(<FeedbackRequestScreen />);
  expect(await screen.findByText(/더 이상 쓸 수 없어요/)).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('궁금한 점'), '질문');
  await fireEvent.press(screen.getByRole('checkbox', { name: '얼굴과 목소리가 공개되는 것을 확인했어요' }));
  expect(submit()).toBeDisabled();
});

test('미리 보기는 누를 때 받은 새 주소로 재생하고, 못 받으면 다시 시도를 보인다', async () => {
  await render(<FeedbackRequestScreen />);
  const preview = () => screen.findByRole('button', { name: '선택한 연습 영상 미리 보기' });

  getVideo.mockResolvedValueOnce({ id: 'v1', duration_ms: 42_000, purged_at: null, playback_url: 'https://play/new' });
  await fireEvent.press(await preview());
  await waitFor(() => expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: 'https://play/new' })));
  expect(mockModal).not.toHaveBeenCalledWith(expect.objectContaining({ uri: 'https://play/x' }));

  getVideo.mockRejectedValueOnce(new Error('offline'));
  await fireEvent.press(await preview());
  expect(await screen.findByText('영상을 불러오지 못했어요')).toBeOnTheScreen();
  expect(mockModal).toHaveBeenLastCalledWith(expect.objectContaining({ uri: null }));
});
