import { act, render, screen } from '@testing-library/react-native';
import { AppState, Text } from 'react-native';

import { refreshUnreadNotifications, useUnreadNotifications } from '@/hooks/use-unread-notifications';
import { api } from '@/lib/api';
import { FRESH_MS, noteWrite, resetLastReads } from '@/lib/last-reads';

let mockPush: (data: unknown) => void = () => undefined;
jest.mock('@/lib/notifications', () => ({
  onPushReceived: (listener: (data: unknown) => void) => {
    mockPush = listener;
    return () => undefined;
  },
}));
jest.mock('@/lib/api', () => ({ api: { unreadNotificationCount: jest.fn() } }));

const unread = api.unreadNotificationCount as jest.Mock;

function Host() {
  const { count, badge } = useUnreadNotifications();
  return <Text>{`${count}/${badge ?? '-'}`}</Text>;
}

let onChange: (state: string) => void;
let removed: boolean;
beforeEach(() => {
  resetLastReads();
  removed = false;
  jest.spyOn(AppState, 'addEventListener').mockImplementation(((_: string, handler: (state: string) => void) => {
    onChange = handler;
    return { remove: () => { removed = true; } };
  }) as never);
});
const flush = () => act(async () => { await Promise.resolve(); await Promise.resolve(); });

test('열 때 읽지 않은 묶음 수를 읽어 배지를 단다', async () => {
  unread.mockResolvedValue({ count: 3 });
  await render(<Host />);
  await flush();
  expect(screen.getByText('3/3')).toBeOnTheScreen();
});

test('계정이 바뀌면 앞 계정의 수를 이어 쓰지 않고, 늦게 온 앞 계정의 답은 버린다', async () => {
  unread.mockResolvedValue({ count: 4 });
  const before = await render(<Host />);
  await flush();
  expect(screen.getByText('4/4')).toBeOnTheScreen();
  let answerOld: (value: { count: number }) => void = () => undefined;
  unread.mockReturnValueOnce(new Promise((resolve) => { answerOld = resolve; }));
  await act(async () => onChange('active'));
  await before.unmount();

  resetLastReads();
  unread.mockReturnValue(new Promise(() => undefined));
  await render(<Host />);
  expect(screen.getByText('0/-')).toBeOnTheScreen();
  await act(async () => answerOld({ count: 9 }));
  await flush();
  expect(screen.getByText('0/-')).toBeOnTheScreen();
});

test('99개가 넘으면 99+로 줄인다', async () => {
  unread.mockResolvedValue({ count: 120 });
  await render(<Host />);
  await flush();
  expect(screen.getByText('120/99+')).toBeOnTheScreen();
});

test('배경에서 돌아올 때만 다시 읽고, 실패하면 배지를 뗀다', async () => {
  unread.mockResolvedValue({ count: 2 });
  const view = await render(<Host />);
  await flush();
  expect(screen.getByText('2/2')).toBeOnTheScreen();

  unread.mockResolvedValue({ count: 5 });
  await act(async () => onChange('background'));
  await flush();
  expect(screen.getByText('2/2')).toBeOnTheScreen();

  await act(async () => onChange('active'));
  await flush();
  expect(screen.getByText('5/5')).toBeOnTheScreen();

  unread.mockRejectedValue(new Error('down'));
  await act(async () => onChange('active'));
  await flush();
  expect(screen.getByText('0/-')).toBeOnTheScreen();

  await view.unmount();
  expect(removed).toBe(true);
});

test('서버가 음수를 주면 0으로 본다', async () => {
  unread.mockResolvedValue({ count: -1 });
  await render(<Host />);
  await flush();
  expect(screen.getByText('0/-')).toBeOnTheScreen();
});

test('여러 화면이 같이 써도 한 번만 읽고, 같은 수를 보인다 (SOMA-829)', async () => {
  unread.mockClear();
  const addSpy = AppState.addEventListener as jest.Mock;
  addSpy.mockClear();
  let resolve: (value: { count: number }) => void = () => undefined;
  unread.mockReturnValue(new Promise((r) => { resolve = r; }));
  const view = await render(<><Host /><Host /><Host /></>);
  expect(unread).toHaveBeenCalledTimes(1);
  expect(addSpy).toHaveBeenCalledTimes(1);
  await act(async () => resolve({ count: 4 }));
  await flush();
  expect(screen.getAllByText('4/4')).toHaveLength(3);

  unread.mockResolvedValue({ count: 6 });
  await act(async () => onChange('active'));
  await flush();
  expect(unread).toHaveBeenCalledTimes(2);
  expect(screen.getAllByText('6/6')).toHaveLength(3);
  await view.unmount();
  expect(removed).toBe(true);
});

test('새로 붙은 화면은 방금 받은 수를 또 묻지 않고, 앱이 서버를 바꿨거나 30초가 지났으면 묻는다', async () => {
  const now = jest.spyOn(Date, 'now');
  unread.mockClear();
  unread.mockResolvedValue({ count: 3 });
  const open = async () => {
    await render(<Host />);
    await flush();
  };
  await open();
  await open();
  expect(screen.getAllByText('3/3')).not.toHaveLength(0);
  expect(unread).toHaveBeenCalledTimes(1);

  noteWrite();
  await open();
  expect(unread).toHaveBeenCalledTimes(2);

  now.mockReturnValue(Date.now() + FRESH_MS + 1);
  await open();
  expect(unread).toHaveBeenCalledTimes(3);
  now.mockRestore();
});

test('알림을 읽은 뒤 다시 받고, 받는 중이면 끝난 뒤 한 번 더 받는다', async () => {
  let resolve: (value: { count: number }) => void = () => undefined;
  unread.mockReturnValueOnce(new Promise((r) => { resolve = r; }));
  await render(<Host />);
  await flush();
  // 읽기 전에 나간 요청의 답은 옛 수다.
  unread.mockResolvedValue({ count: 0 });
  const refreshed = refreshUnreadNotifications();
  await act(async () => {
    resolve({ count: 3 });
    await refreshed;
  });
  expect(screen.getByText('0/-')).toBeOnTheScreen();
});

test('챌린지·게시판 푸시가 오면 다시 받고, 다른 푸시에는 받지 않는다', async () => {
  unread.mockResolvedValue({ count: 0 });
  await render(<Host />);
  await flush();
  unread.mockClear();
  unread.mockResolvedValue({ count: 1 });
  await act(async () => mockPush({ kind: 'analysis_complete' }));
  expect(unread).not.toHaveBeenCalled();
  await act(async () => mockPush({ type: 'challenge_notification', kind: 'entry_liked', group_key: 'g1' }));
  await flush();
  expect(screen.getByText('1/1')).toBeOnTheScreen();
});
