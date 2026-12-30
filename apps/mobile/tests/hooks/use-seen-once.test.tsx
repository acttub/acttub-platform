import { act, renderHook } from '@testing-library/react-native';

import { useNextTakes } from '@/hooks/use-next-takes';
import { useSeenOnce } from '@/hooks/use-seen-once';
import { api } from '@/lib/api';
import { useExampleUrl } from '@/lib/challenge/use-example-url';

jest.mock('@/hooks/use-seen-once', () => jest.requireActual('@/hooks/use-seen-once'));
let mockFocused = false;
jest.mock('expo-router/react-navigation', () => ({ useIsFocused: () => mockFocused }));
jest.mock('@/lib/api', () => ({
  api: { getPracticeJournal: jest.fn(), getPracticeNote: jest.fn(), listChallengeEntries: jest.fn() },
}));

beforeEach(() => {
  jest.clearAllMocks();
  mockFocused = false;
  (api.getPracticeJournal as jest.Mock).mockResolvedValue(null);
  (api.getPracticeNote as jest.Mock).mockRejectedValue(new Error('none'));
  (api.listChallengeEntries as jest.Mock).mockResolvedValue({ entries: [] });
});

test('처음 보이기 전에는 거짓이고, 한 번 보인 뒤에는 가려져도 참이다', async () => {
  const { result, rerender } = await renderHook(() => useSeenOnce());
  expect(result.current).toBe(false);
  mockFocused = true;
  await rerender(undefined);
  expect(result.current).toBe(true);
  mockFocused = false;
  await rerender(undefined);
  expect(result.current).toBe(true);
});

test('미리 만든 탭은 보이기 전에 노트와 예시 영상을 묻지 않고, 보이면 한 번 묻는다', async () => {
  const { rerender } = await renderHook(() => {
    useNextTakes(['p1']);
    useExampleUrl('c1', null);
  });
  await act(async () => undefined);
  expect(api.getPracticeNote).not.toHaveBeenCalled();
  expect(api.listChallengeEntries).not.toHaveBeenCalled();

  mockFocused = true;
  await rerender(undefined);
  await act(async () => undefined);
  mockFocused = false;
  await rerender(undefined);
  mockFocused = true;
  await rerender(undefined);
  expect(api.getPracticeNote).toHaveBeenCalledTimes(1);
  expect(api.listChallengeEntries).toHaveBeenCalledTimes(1);
});
