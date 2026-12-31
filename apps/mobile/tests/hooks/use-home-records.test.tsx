import { act, renderHook, waitFor } from '@testing-library/react-native';

import { useHomeRecords } from '@/hooks/use-home-records';
import { api } from '@/lib/api';
import { readHomeSnapshot, writeHomeSnapshot } from '@/lib/home-snapshot';
import { rememberPracticeDays } from '@/lib/practice-days';

jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return { useFocusEffect: (effect: () => void | (() => void)) => useEffect(effect, [effect]) };
});
jest.mock('@/lib/api', () => ({
  api: { listPracticeGroups: jest.fn(), listReadingScripts: jest.fn(), practiceDays: jest.fn() },
}));
jest.mock('@/lib/home-snapshot', () => ({ readHomeSnapshot: jest.fn(), writeHomeSnapshot: jest.fn(async () => undefined) }));
jest.mock('@/lib/practice-days', () => ({
  ...jest.requireActual('@/lib/practice-days'),
  rememberPracticeDays: jest.fn(async (records: { created_at: string }[]) => records),
}));

const calls = api as unknown as Record<string, jest.Mock>;
const answered = { days: ['2026-12-20'], counts: [{ day: '2026-12-20', coaching: 1, reading: 0, challenge: 2 }] };
const answeredDay = '2026-12-20T12:00:00+09:00';
const snapshot = { owner: 'u1', savedAt: 0, groups: [], scripts: [], counts: [], activityDays: [{ created_at: '2026-12-01T03:00:00Z' }] };
const days = (hook: { current: ReturnType<typeof useHomeRecords> }) => hook.current.days.map((d) => d.created_at);

beforeEach(() => {
  jest.clearAllMocks();
  calls.listPracticeGroups.mockResolvedValue({ groups: [] });
  calls.listReadingScripts.mockResolvedValue({ scripts: [] });
  calls.practiceDays.mockResolvedValue(answered);
  (readHomeSnapshot as jest.Mock).mockResolvedValue(null);
});

test('지난번 홈을 먼저 주고, 새로 받으면 바꾸고 다음을 위해 남긴다', async () => {
  (readHomeSnapshot as jest.Mock).mockResolvedValue(snapshot);
  let answer: (v: unknown) => void = () => undefined;
  calls.practiceDays.mockReturnValue(new Promise((r) => (answer = r)));
  const { result } = await renderHook(() => useHomeRecords({ gateOpen: true, userId: 'u1' }));
  await waitFor(() => expect(result.current.status).toBe('ready'));
  expect(days(result)).toEqual(['2026-12-01T03:00:00Z']);
  expect(writeHomeSnapshot).not.toHaveBeenCalled();

  await act(async () => answer(answered));
  await waitFor(() => expect(days(result)).toEqual([answeredDay]));
  expect(writeHomeSnapshot).toHaveBeenCalledWith(expect.objectContaining({ owner: 'u1', counts: answered.counts, activityDays: [{ created_at: answeredDay }] }));
});

test('새 답이 지난번 홈보다 먼저 왔으면 덮지 않는다', async () => {
  let answer: (v: unknown) => void = () => undefined;
  (readHomeSnapshot as jest.Mock).mockReturnValue(new Promise((r) => (answer = r)));
  let counted: (v: unknown) => void = () => undefined;
  calls.practiceDays.mockReturnValue(new Promise((r) => (counted = r)));
  const { result } = await renderHook(() => useHomeRecords({ gateOpen: true, userId: 'u1' }));
  expect(result.current.status).toBe('loading');
  await act(async () => counted(answered));
  await waitFor(() => expect(result.current.status).toBe('ready'));
  await act(async () => answer(snapshot));
  expect(days(result)).toEqual([answeredDay]);
});

test.each([
  ['실패가 나중에 와도', true],
  ['실패가 먼저 와도', false],
])('연결이 끊긴 채 앱을 켜면 %s 지난번 홈을 보인다', async (_name, snapshotFirst) => {
  let snap: (v: unknown) => void = () => undefined;
  let fail: (e: Error) => void = () => undefined;
  (readHomeSnapshot as jest.Mock).mockReturnValue(new Promise((r) => (snap = r)));
  calls.practiceDays.mockReturnValue(new Promise((_, r) => (fail = r)));
  const { result } = await renderHook(() => useHomeRecords({ gateOpen: true, userId: 'u1' }));
  const steps = [async () => snap(snapshot), async () => fail(new Error('offline'))];
  for (const step of snapshotFirst ? steps : steps.reverse()) await act(step);
  await waitFor(() => expect(result.current.status).toBe('ready'));
  expect(days(result)).toEqual(['2026-12-01T03:00:00Z']);
});

test.each([
  ['연습 묶음', 'listPracticeGroups', false],
  ['대본 목록', 'listReadingScripts', true],
  ['연습한 날', 'practiceDays', true],
])('%s을 못 받으면 일부만 받은 것이고, 다음에 먼저 그릴 홈으로 남기지 않는다', async (_name, call, recordsFailed) => {
  calls[call].mockRejectedValue(new Error('down'));
  const { result } = await renderHook(() => useHomeRecords({ gateOpen: true, userId: 'u1' }));
  await waitFor(() => expect(result.current.status).toBe('partial'));
  expect(result.current.recordsFailed).toBe(recordsFailed);
  expect(writeHomeSnapshot).not.toHaveBeenCalled();
});

test('기기에 쌓는 기록의 주인은 지금 로그인한 계정이고, 계정이 바뀌면 앞 계정의 홈을 보이지 않는다', async () => {
  const { result, rerender } = await renderHook(({ userId }: { userId: string }) => useHomeRecords({ gateOpen: true, userId }), { initialProps: { userId: 'u1' } });
  await waitFor(() => expect(result.current.status).toBe('ready'));
  expect(rememberPracticeDays).toHaveBeenLastCalledWith(expect.anything(), 'u1');

  let answer: (v: unknown) => void = () => undefined;
  calls.practiceDays.mockReturnValue(new Promise((r) => (answer = r)));
  await rerender({ userId: 'u2' });
  expect(result.current.status).toBe('loading');
  expect(days(result)).toEqual([]);

  await act(async () => answer({ days: [], counts: [] }));
  await waitFor(() => expect(result.current.status).toBe('ready'));
  expect(rememberPracticeDays).toHaveBeenLastCalledWith([], 'u2');
  expect(writeHomeSnapshot).toHaveBeenLastCalledWith(expect.objectContaining({ owner: 'u2' }));
});
