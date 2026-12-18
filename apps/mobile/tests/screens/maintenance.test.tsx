import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { AppState, BackHandler } from 'react-native';

import MaintenanceScreen from '@/app/maintenance';
import { useAuth } from '@/lib/auth';
import { saveLanguagePreference } from '@/lib/i18n';

jest.mock('@/lib/auth', () => ({ useAuth: jest.fn() }));

const recheckMaintenance = jest.fn(async () => undefined);
let maintenance: { message: string | null; until: string | null } | null;
let foreground: ((state: string) => void) | null;
const removeForeground = jest.fn();

beforeEach(() => {
  jest.useFakeTimers();
  recheckMaintenance.mockClear();
  removeForeground.mockClear();
  maintenance = { message: null, until: null };
  (useAuth as jest.Mock).mockImplementation(() => ({ maintenance, recheckMaintenance }));
  jest.spyOn(AppState, 'addEventListener').mockImplementation(((_: string, fn: (state: string) => void) => {
    foreground = fn;
    return { remove: removeForeground };
  }) as never);
});

afterEach(async () => {
  jest.useRealTimers();
  await saveLanguagePreference('system');
});

test('기본 문구와 다시 확인하기를 보여 주고, 누르면 다시 묻는다', async () => {
  await render(<MaintenanceScreen />);

  expect(screen.getByText('지금은 점검 중이에요')).toBeOnTheScreen();
  expect(screen.getByText('더 안정적인 Acttub을 위해 서버를 손보고 있어요. 연습 기록은 그대로 남아 있어요.')).toBeOnTheScreen();
  expect(screen.queryByText(/예정이에요/)).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '다시 확인하기' }));
  expect(recheckMaintenance).toHaveBeenCalledTimes(1);
});

test('켤 때 넘긴 문구와 끝나는 예정 시각을 보여 준다', async () => {
  maintenance = { message: 'DB를 옮기고 있어요.', until: '2026-12-01T18:00:00Z' };
  await render(<MaintenanceScreen />);

  expect(screen.getByText('DB를 옮기고 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('12월 2일 오전 3:00까지 예정이에요')).toBeOnTheScreen();
});

test('영어로 보는 사람에게는 한국어 안내 대신 앱 문구를 보인다', async () => {
  await saveLanguagePreference('en');
  maintenance = { message: 'DB를 옮기고 있어요.', until: '2026-12-01T18:00:00Z' };
  await render(<MaintenanceScreen />);

  expect(screen.getByText('We’re doing some maintenance')).toBeOnTheScreen();
  expect(screen.queryByText('DB를 옮기고 있어요.')).not.toBeOnTheScreen();
  expect(screen.getByText('Expected to finish by December 2 at 3:00 AM')).toBeOnTheScreen();
});

test('30초마다, 앱이 앞으로 올 때 다시 묻고, 화면을 떠나면 멈춘다', async () => {
  const view = await render(<MaintenanceScreen />);

  await act(async () => { jest.advanceTimersByTime(29_999); });
  expect(recheckMaintenance).not.toHaveBeenCalled();
  await act(async () => { jest.advanceTimersByTime(1); });
  expect(recheckMaintenance).toHaveBeenCalledTimes(1);

  await act(async () => { foreground?.('background'); });
  expect(recheckMaintenance).toHaveBeenCalledTimes(1);
  await act(async () => { foreground?.('active'); });
  expect(recheckMaintenance).toHaveBeenCalledTimes(2);

  await view.unmount();
  expect(removeForeground).toHaveBeenCalledTimes(1);
  await act(async () => { jest.advanceTimersByTime(60_000); });
  expect(recheckMaintenance).toHaveBeenCalledTimes(2);
});

test('하드웨어 뒤로 가기를 막는다', async () => {
  let handler: Parameters<typeof BackHandler.addEventListener>[1] | undefined;
  const remove = jest.fn();
  jest.spyOn(BackHandler, 'addEventListener').mockImplementation((_event, fn) => {
    handler = fn;
    return { remove };
  });
  const view = await render(<MaintenanceScreen />);

  expect(handler?.({ type: 'hardwareBackPress', timeStamp: 0 })).toBe(true);
  await view.unmount();
  expect(remove).toHaveBeenCalledTimes(1);
});
