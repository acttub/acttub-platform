import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import ReminderOpenScreen from '@/app/reminder-open';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { localCopyFor } from '@/lib/library/library-runner';
import { peekPickedVideo, clearPickedVideo } from '@/lib/practice/picked-video';
import { takeContinueOrigin } from '@/lib/practice/session-state';
import { openIntoCurrent } from '@/lib/reading/store';

jest.mock('@/lib/api', () => ({ api: { getVideo: jest.fn(), getPractice: jest.fn() } }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/library/library-runner', () => ({ localCopyFor: jest.fn() }));
jest.mock('@/lib/reading/store', () => ({ openIntoCurrent: jest.fn() }));
const mockReplace = jest.fn();
const mockDismissTo = jest.fn();
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useRouter: () => ({ replace: mockReplace, dismissTo: mockDismissTo }),
  useLocalSearchParams: () => mockParams,
}));

const id = '12345678-1234-1234-1234-123456789abc';

beforeEach(() => {
  mockReplace.mockReset();
  mockDismissTo.mockReset();
  clearPickedVideo();
  takeContinueOrigin();
});

test('안 읽은 대본 알림은 그 대본의 리딩 준비 화면을 연다', async () => {
  mockParams = { kind: 'unread_script', id };
  (openIntoCurrent as jest.Mock).mockResolvedValue({ id });
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/reading/detail'));
  expect(openIntoCurrent).toHaveBeenCalledWith(id);
});

test('대본 나누기 완료 알림은 그 대본을 불러 목소리 정하기를 연다(SOMA-960)', async () => {
  mockParams = { kind: 'script_ready', id };
  (openIntoCurrent as jest.Mock).mockResolvedValue({ id });
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/reading/roles?from=new'));
  expect(openIntoCurrent).toHaveBeenCalledWith(id);
});

test('지워진 대본이면 홈으로 간다', async () => {
  mockParams = { kind: 'unread_script', id };
  (openIntoCurrent as jest.Mock).mockRejectedValue(Object.assign(new Error('nf'), { status: 404 }));
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/(tabs)'));
});

test('안 쓴 영상 알림은 그 영상을 얹은 새 연습 준비 화면을 연다', async () => {
  mockParams = { kind: 'pending_video', id };
  (api.getVideo as jest.Mock).mockResolvedValue({ id, purged_at: null, playback_url: 'https://v', duration_ms: 9000 });
  (localCopyFor as jest.Mock).mockResolvedValue('file://v.mp4');
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/upload'));
  expect(peekPickedVideo()).toEqual({ videoId: id, pendingId: null, uri: 'file://v.mp4', playbackUrl: 'https://v', durationMs: 9000 });
  expect(takeContinueOrigin()).toBeNull();
});

test('파일을 파기했거나 못 찾는 영상이면 홈으로 간다', async () => {
  mockParams = { kind: 'pending_video', id };
  (api.getVideo as jest.Mock).mockResolvedValue({ id, purged_at: '2026-10-27T00:00:00Z', playback_url: null, duration_ms: 0 });
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/(tabs)'));
  mockReplace.mockReset();
  (api.getVideo as jest.Mock).mockRejectedValue(Object.assign(new Error('nf'), { status: 404 }));
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/(tabs)'));
  expect(peekPickedVideo()).toBeNull();
});

test('연결이 끊겨 못 불러오면 홈으로 보내지 않고 다시 시도와 홈으로를 보인다', async () => {
  mockParams = { kind: 'unread_script', id };
  (openIntoCurrent as jest.Mock).mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ id });
  await render(<ReminderOpenScreen />);
  expect(await screen.findByText('알림 내용을 불러오지 못했어요')).toBeOnTheScreen();
  expect(mockReplace).not.toHaveBeenCalled();
  expect(logEvent).toHaveBeenLastCalledWith('reminder_target', { reminder_kind: 'unread_script', result: 'failed' });

  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/reading/detail'));

  mockReplace.mockReset();
  (openIntoCurrent as jest.Mock).mockRejectedValue(new Error('offline'));
  await render(<ReminderOpenScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '홈으로' }));
  expect(mockDismissTo).toHaveBeenCalledWith('/(tabs)');
});

test('숙제 알림은 그 묶음의 다음 테이크 준비 화면을 연다', async () => {
  mockParams = { kind: 'homework', id };
  (api.getPractice as jest.Mock).mockResolvedValue({ id, root_id: 'root-1' });
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/upload'));
  expect(takeContinueOrigin()).toEqual({ kind: 'group', rootId: 'root-1', practiceId: id });
});

test('모르는 종류나 빈 id는 바로 홈으로 간다', async () => {
  mockParams = { kind: 'other', id };
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/(tabs)'));
  mockReplace.mockReset();
  mockParams = { kind: 'homework' };
  await render(<ReminderOpenScreen />);
  await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/(tabs)'));
});
