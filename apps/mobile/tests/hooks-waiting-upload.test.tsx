import { act, renderHook, waitFor } from '@testing-library/react-native';

import { forgetWaitingUpload, rememberWaitingUpload, useWaitingUpload } from '@/hooks/use-waiting-upload';
import { api } from '@/lib/api';
import * as runner from '@/lib/library/library-runner';

const mockRouter = { push: jest.fn() };
jest.mock('expo-router', () => ({
  useRouter: () => mockRouter,
  useFocusEffect: (fn: () => void) => require('react').useEffect(fn, [fn]),
}));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: 'u1' } }) }));
jest.mock('@/lib/api', () => ({
  api: { createPractice: jest.fn(), continuePractice: jest.fn(), getPracticeGroup: jest.fn() },
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/library/library-runner', () => ({
  confirmedVideoFor: jest.fn(async () => null),
  flushLibraryUploads: jest.fn(async () => undefined),
  onLibraryChange: jest.fn(() => () => undefined),
  pendingLibraryUploads: jest.fn(async () => []),
  removePendingUpload: jest.fn(async () => undefined),
}));

const waiting = {
  owner: 'u1',
  pendingId: 'p1',
  requestId: 'r1',
  continueFrom: null as { rootId: string; practiceId: string } | null,
  scene: { situation: '', character: '', goal: '' },
  blockage: { category: null, detail: null, note: '' },
  savedAt: 1,
};
const r = runner as jest.Mocked<typeof runner>;
const a = api as unknown as Record<string, jest.Mock>;

beforeEach(async () => {
  jest.clearAllMocks();
  r.pendingLibraryUploads.mockResolvedValue([]);
  r.confirmedVideoFor.mockResolvedValue(null);
  await forgetWaitingUpload('u1');
});

const entry = (status: 'queued' | 'uploading' | 'failed', lastError: string | null = null) => [{ id: 'p1', status, lastError }] as never;

test('기록이 없으면 카드가 없다', async () => {
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(r.pendingLibraryUploads).toHaveBeenCalled());
  expect(result.current.card).toBeNull();
});

test('올리는 중 → 실패 → 다시 올리기', async () => {
  r.pendingLibraryUploads.mockResolvedValue(entry('uploading'));
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('uploading'));
  r.pendingLibraryUploads.mockResolvedValue(entry('failed', 'video_quota'));
  await act(async () => result.current.retry());
  expect(r.flushLibraryUploads).toHaveBeenCalledWith('u1');
  expect(result.current.card?.video).toEqual({ state: 'failed', error: 'video_quota' });
});

test('큐에서 사라지고 영상도 없으면 기록을 지운다', async () => {
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(r.pendingLibraryUploads).toHaveBeenCalled());
  await waitFor(() => expect(result.current.card).toBeNull());
});

test('다 올라가면 질문 받기로 새 연습을 시작한다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.createPractice.mockResolvedValue({ id: 'pr1' });
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(a.createPractice).toHaveBeenCalledWith(expect.objectContaining({ request_id: 'r1', video_id: 'v1' }));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'pr1' } });
  await waitFor(() => expect(result.current.card).toBeNull());
});

test('같은 순간 두 번 눌러도 한 번만 시작하고, 거절된 뒤에는 같은 번호로 다시 보낸다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.createPractice.mockRejectedValueOnce({ status: 404, code: 'video_not_ready' }).mockResolvedValueOnce({ id: 'pr1' });
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => {
    await Promise.all([result.current.begin(), result.current.begin()]);
  });
  expect(a.createPractice).toHaveBeenCalledTimes(1);
  expect(result.current.busy).toBe(false);
  expect(result.current.error).toBeTruthy();
  expect(mockRouter.push).not.toHaveBeenCalled();
  await act(async () => result.current.begin());
  expect(a.createPractice.mock.calls[1]).toEqual(a.createPractice.mock.calls[0]);
  expect(mockRouter.push).toHaveBeenCalledTimes(1);
  await waitFor(() => expect(result.current.card).toBeNull());
});

test('새 연습 팝업에서 적은 제목은 홈에서 시작할 때도 싣는다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.createPractice.mockResolvedValue({ id: 'pr1' });
  await rememberWaitingUpload({ ...waiting, title: '카페 이별 장면 2차' });
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(a.createPractice).toHaveBeenCalledWith(expect.objectContaining({ video_id: 'v1', title: '카페 이별 장면 2차' }));
});

test('이어하기는 continuePractice 로 시작한다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v9');
  a.continuePractice.mockResolvedValue({ id: 'pr2' });
  await rememberWaitingUpload({ ...waiting, continueFrom: { rootId: 'g1', practiceId: 'pr0' } });
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(a.continuePractice).toHaveBeenCalledWith('pr0', expect.objectContaining({ video_id: 'v9' }));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'pr2' } });
});

test('시작 실패는 오류 문구로 남고 카드는 유지된다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.createPractice.mockRejectedValue({ status: 429, code: 'guest_daily_analysis_limit' });
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(result.current.error).toBeTruthy();
  expect(result.current.card?.video.state).toBe('ready');
  expect(mockRouter.push).not.toHaveBeenCalled();
});

test('무료 한도를 다 썼으면 한도 안내를 띄우고, 닫을 수 있다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.createPractice.mockRejectedValue({ status: 429, code: 'free_daily_coaching_limit' });
  await rememberWaitingUpload(waiting);
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(result.current.limited).toBe(true);
  expect(result.current.error).toBeNull();
  await act(async () => result.current.closeLimit());
  expect(result.current.limited).toBe(false);
});

test('이어 가려던 묶음에 진행 중 회차가 있으면(409) 그 회차로 보낸다', async () => {
  r.confirmedVideoFor.mockResolvedValue('v1');
  a.continuePractice.mockRejectedValue({ status: 409, code: 'practice_in_progress' });
  a.getPracticeGroup.mockResolvedValue({ in_progress_practice_id: 'open' });
  await rememberWaitingUpload({ ...waiting, continueFrom: { rootId: 'g1', practiceId: 'pr0' } });
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card?.video.state).toBe('ready'));
  await act(async () => result.current.begin());
  expect(a.getPracticeGroup).toHaveBeenCalledWith('g1');
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'open' } });
  await waitFor(() => expect(result.current.card).toBeNull());
});

test('7일 동안 못 올린 영상은 기다리던 화면이 없어도 알리고, 확인하면 줄에서 뺀다', async () => {
  r.pendingLibraryUploads.mockResolvedValue(entry('failed', 'expired'));
  const { result } = await renderHook(() => useWaitingUpload());
  await waitFor(() => expect(result.current.card).toEqual({ pendingId: 'p1', waiting: null, video: { state: 'failed', error: 'expired' } }));
  r.pendingLibraryUploads.mockResolvedValue([]);
  await act(async () => result.current.dismiss());
  expect(r.removePendingUpload).toHaveBeenCalledWith('p1');
  await waitFor(() => expect(result.current.card).toBeNull());
});
