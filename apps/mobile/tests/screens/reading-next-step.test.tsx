import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import { ReadingNextStep } from '@/components/reading/next-step';
import { logEvent } from '@/lib/analytics';
import { openNotificationPermissionSettings, readReminderStatus, setNotificationToggle } from '@/lib/notifications';
import type { NextStep } from '@/lib/reading/next-step';

let mockMe: { account_type: string } | null = { account_type: 'member' };

jest.mock('@/lib/auth', () => ({ useAuth: () => ({ profile: { me: mockMe } }) }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/notifications', () => ({
  readReminderStatus: jest.fn(),
  setNotificationToggle: jest.fn(),
  openNotificationPermissionSettings: jest.fn(async () => undefined),
  syncNotificationsAfterGate: jest.fn(async () => undefined),
}));

const readStatus = readReminderStatus as jest.Mock;
const toggle = setNotificationToggle as jest.Mock;
const settings = (evening: boolean) => ({ analysis_done: true, challenge: true, evening_reminder: evening });
const mask: NextStep = { kind: 'mask', titleKey: 'reading.nextStepMaskTitle', bodyKey: 'reading.nextStepMaskBody', scene: null };
const nextScene: NextStep = { kind: 'next_scene', titleKey: 'reading.nextStepSceneTitle', bodyKey: 'reading.nextStepSceneBody', scene: '2막 1장' };

beforeEach(() => {
  jest.clearAllMocks();
  mockMe = { account_type: 'member' };
});

test('요약 상자 안에 내일 할 것을 그리고, 이을 장면 이름을 설명에 넣는다', async () => {
  readStatus.mockResolvedValue({ granted: true, canAskAgain: true, settings: settings(true) });
  await render(<ReadingNextStep step={nextScene} />);
  expect(screen.getByText('내일은 다음 장면을 이어 읽어 봐요')).toBeOnTheScreen();
  expect(screen.getByText('2막 1장부터 시작해요')).toBeOnTheScreen();
  expect(await screen.findByText('연습 알림이 켜져 있어요')).toBeOnTheScreen();
  await waitFor(() => expect(logEvent).toHaveBeenCalledWith('reading_next_step_shown', { kind: 'next_scene', notify_state: 'on' }));
});

test('권한을 물을 수 있으면 체크 상자를 보이고, 허용되면 켜짐 표시로 바꾼다', async () => {
  readStatus.mockResolvedValue({ granted: false, canAskAgain: true, settings: settings(true) });
  toggle.mockResolvedValue({ kind: 'saved', settings: settings(true) });
  await render(<ReadingNextStep step={mask} />);
  expect(screen.getByText('내일은 내 대사 가리고 읽어 봐요')).toBeOnTheScreen();
  await fireEvent.press(await screen.findByText('연습 알림 받기'));
  expect(toggle).toHaveBeenCalledWith(settings(true), 'evening_reminder', true);
  expect(await screen.findByText('연습 알림이 켜져 있어요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_next_step_notify', { result: 'granted' });
});

test('권한 창에서 거부하면 꺼짐 안내와 설정 버튼으로 바꾼다', async () => {
  readStatus.mockResolvedValue({ granted: false, canAskAgain: true, settings: settings(true) });
  toggle.mockResolvedValue({ kind: 'permission_blocked', settings: settings(true) });
  await render(<ReadingNextStep step={mask} />);
  await fireEvent.press(await screen.findByText('연습 알림 받기'));
  expect(await screen.findByText('알림이 꺼져 있어요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_next_step_notify', { result: 'denied' });
});

test('권한은 있고 저녁 리마인드만 꺼져 있으면 체크해서 토글만 켠다', async () => {
  readStatus.mockResolvedValue({ granted: true, canAskAgain: true, settings: settings(false) });
  toggle.mockResolvedValue({ kind: 'saved', settings: settings(true) });
  await render(<ReadingNextStep step={mask} />);
  await fireEvent.press(await screen.findByText('연습 알림 받기'));
  expect(await screen.findByText('연습 알림이 켜져 있어요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_next_step_notify', { result: 'enabled_setting' });
});

test('다시 물을 수 없게 거부돼 있으면 설정에서 켜기 버튼으로 OS 설정을 연다', async () => {
  readStatus.mockResolvedValue({ granted: false, canAskAgain: false, settings: settings(true) });
  await render(<ReadingNextStep step={mask} />);
  expect(await screen.findByText('알림이 꺼져 있어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('설정에서 켜기'));
  expect(openNotificationPermissionSettings).toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('reading_next_step_notify', { result: 'open_settings' });
});

test('게스트면 알림 행 없이 내일 할 것만 그리고 상태를 묻지 않는다', async () => {
  mockMe = { account_type: 'guest' };
  await render(<ReadingNextStep step={mask} />);
  expect(screen.getByText('같은 장면을 안 보고 말해 보는 거예요')).toBeOnTheScreen();
  expect(readStatus).not.toHaveBeenCalled();
  await waitFor(() => expect(logEvent).toHaveBeenCalledWith('reading_next_step_shown', { kind: 'mask', notify_state: 'hidden' }));
  expect(screen.queryByText('연습 알림 받기')).toBeNull();
});
