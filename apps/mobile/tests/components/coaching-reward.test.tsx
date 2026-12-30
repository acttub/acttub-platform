import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import * as Haptics from 'expo-haptics';
import { useReducedMotion, withTiming } from 'react-native-reanimated';

import { CoachingLimitSheet } from '@/components/pro-ui';
import { confirmReward } from '@/lib/ads';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { showRewarded } from '@/lib/full-screen-ad';

// 무료 코칭 한도 확인창의 「광고 보고 1회 더」(SOMA-1067) — 서버가 가능하다고 할 때만 보이고, 광고를 다 보고 지급이 확인되면 바로 다시 시작한다.

const mockRouter = { replace: jest.fn(), push: jest.fn() };
const USER = '11111111-1111-4111-8111-111111111111';

jest.mock('expo-router', () => ({ useRouter: () => mockRouter, Stack: { Screen: () => null } }));
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('expo-haptics', () => ({ notificationAsync: jest.fn(() => Promise.resolve()), NotificationFeedbackType: { Success: 'success' } }));
// 「동작 줄이기」와 움직임 호출을 지켜본다 — 나머지는 실제 구현 그대로다.
jest.mock('react-native-reanimated', () => {
  const actual = jest.requireActual('react-native-reanimated');
  return { __esModule: true, ...actual, default: actual.default, useReducedMotion: jest.fn(() => false), withTiming: jest.fn(actual.withTiming) };
});
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: '11111111-1111-4111-8111-111111111111' } }) }));
jest.mock('@/lib/api', () => ({
  api: { coachingRewardStatus: jest.fn(), coachingRewardGranted: jest.fn() },
}));
jest.mock('@/lib/full-screen-ad', () => ({ showRewarded: jest.fn() }));
jest.mock('@/lib/ads', () => ({
  ...jest.requireActual('@/lib/ads'),
  // 시간 간격 없이 곧바로 묻는다.
  confirmReward: jest.fn((check: () => Promise<boolean>) =>
    jest.requireActual('@/lib/ads').confirmReward(check, () => Promise.resolve(), [0, 0]),
  ),
}));

const status = api.coachingRewardStatus as jest.Mock;
const granted = api.coachingRewardGranted as jest.Mock;
/** 광고 보상이 확인된 뒤 부르는 쪽이 코칭을 다시 시작한다. */
const onRewarded = jest.fn();

beforeEach(() => {
  jest.clearAllMocks();
  (useReducedMotion as jest.Mock).mockReturnValue(false);
});

async function hitLimit() {
  await render(<CoachingLimitSheet visible onClose={jest.fn()} from="upload" onRewarded={onRewarded} />);
  expect(await screen.findByText('오늘 무료 코칭 3회를 다 썼어요')).toBeOnTheScreen();
}

test('서버가 보상 가능이라고 하면 Pro 안내와 함께 버튼이 보이고, 광고를 다 보고 지급이 확인되면 다시 시작하게 한다', async () => {
  status.mockResolvedValue({ available: true });
  granted.mockResolvedValueOnce({ granted: false }).mockResolvedValueOnce({ granted: true });
  (showRewarded as jest.Mock).mockResolvedValue('earned');

  await hitLimit();
  expect(screen.getByText('Pro 알아보기')).toBeOnTheScreen();
  await fireEvent.press(await screen.findByText('광고 보고 1회 더'));

  await waitFor(() => expect(onRewarded).toHaveBeenCalledTimes(1));
  const [, , verification] = (showRewarded as jest.Mock).mock.calls[0];
  expect(verification.userId).toBe(USER);
  expect(granted).toHaveBeenCalledWith(verification.customData);
  expect(confirmReward).toHaveBeenCalled();
  const calls = (logEvent as jest.Mock).mock.calls as Parameters<typeof logEvent>[];
  const events = calls.map(([name]) => name);
  expect(events).toEqual(expect.arrayContaining(['coaching_reward_shown', 'coaching_reward_click', 'coaching_reward_earned', 'coaching_reward_confirmed']));
  // 모든 보상 이벤트에 같은 진입점이 붙는다.
  const reward = calls.filter(([name]) => name.startsWith('coaching_reward_'));
  expect(reward.length).toBeGreaterThan(0);
  for (const [, props] of reward) expect(props).toMatchObject({ from: 'upload' });
});

test('서버가 보상 불가라고 하면 버튼이 없다', async () => {
  status.mockResolvedValue({ available: false });
  await hitLimit();
  await waitFor(() => expect(status).toHaveBeenCalled());
  expect(screen.queryByText('광고 보고 1회 더')).not.toBeOnTheScreen();
});

test('광고를 중간에 닫거나 광고가 없거나 지급이 확인되지 않으면 짧은 안내만 보이고 다시 시작하지 않는다', async () => {
  status.mockResolvedValue({ available: true });
  granted.mockResolvedValue({ granted: false });
  await hitLimit();

  (showRewarded as jest.Mock).mockResolvedValueOnce('closed');
  await fireEvent.press(await screen.findByText('광고 보고 1회 더'));
  expect(await screen.findByText('광고를 끝까지 봐야 1회가 더해져요.')).toBeOnTheScreen();

  (showRewarded as jest.Mock).mockResolvedValueOnce('failed');
  await fireEvent.press(screen.getByText('광고 보고 1회 더'));
  expect(await screen.findByText('지금은 볼 수 있는 광고가 없어요. 잠시 뒤에 다시 해 주세요.')).toBeOnTheScreen();

  (showRewarded as jest.Mock).mockResolvedValueOnce('earned');
  await fireEvent.press(screen.getByText('광고 보고 1회 더'));
  expect(await screen.findByText('아직 확인하지 못했어요. 잠시 뒤에 코칭을 다시 시작해 보세요.')).toBeOnTheScreen();

  expect(onRewarded).not.toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('coaching_reward_failed', { from: 'upload', reason: 'closed' });
  expect(logEvent).toHaveBeenCalledWith('coaching_reward_failed', { from: 'upload', reason: 'no_ad' });
  expect(logEvent).toHaveBeenCalledWith('coaching_reward_failed', { from: 'upload', reason: 'unconfirmed' });
});

// SOMA-1258 — 지급이 확인된 순간 확인창에 「+1」이 짧게 튀어나오고 성공 진동이 한 번 온 뒤 다시 시작한다.
async function earnReward() {
  status.mockResolvedValue({ available: true });
  granted.mockResolvedValue({ granted: true });
  (showRewarded as jest.Mock).mockResolvedValue('earned');
  await hitLimit();
  await fireEvent.press(await screen.findByText('광고 보고 1회 더'));
}

test('지급이 확인되면 +1 이 motion 토큰 길이로 짧게 움직이고 성공 진동이 한 번 온 뒤에 다시 시작한다', async () => {
  await earnReward();
  expect(await screen.findByText('+1')).toBeOnTheScreen();
  expect(screen.getByText('코칭 1회가 더해졌어요')).toBeOnTheScreen();
  expect(Haptics.notificationAsync).toHaveBeenCalledTimes(1);
  expect(Haptics.notificationAsync).toHaveBeenCalledWith('success');
  const durations = (withTiming as jest.Mock).mock.calls.map(([, config]) => config?.duration);
  expect(durations.length).toBeGreaterThan(0);
  expect(durations.every((d) => d === 150 || d === 250)).toBe(true);
  // +1 을 볼 틈을 준 뒤에 코칭이 다시 시작된다.
  expect(onRewarded).not.toHaveBeenCalled();
  await waitFor(() => expect(onRewarded).toHaveBeenCalledTimes(1));
});

test('「동작 줄이기」를 켜 두면 +1 은 움직이지 않고 글자만 바뀐다', async () => {
  (useReducedMotion as jest.Mock).mockReturnValue(true);
  await earnReward();
  expect(await screen.findByText('+1')).toBeOnTheScreen();
  expect(withTiming).not.toHaveBeenCalled();
  await waitFor(() => expect(onRewarded).toHaveBeenCalledTimes(1));
});

test('지급이 확인되지 않으면 +1 도 진동도 없다', async () => {
  status.mockResolvedValue({ available: true });
  granted.mockResolvedValue({ granted: false });
  (showRewarded as jest.Mock).mockResolvedValue('earned');
  await hitLimit();
  await fireEvent.press(await screen.findByText('광고 보고 1회 더'));
  expect(await screen.findByText('아직 확인하지 못했어요. 잠시 뒤에 코칭을 다시 시작해 보세요.')).toBeOnTheScreen();
  await act(async () => {});
  expect(screen.queryByText('+1')).not.toBeOnTheScreen();
  expect(Haptics.notificationAsync).not.toHaveBeenCalled();
});

test('지급 표시 중 화면이 바뀌면 마지막 처리만 부르고 닫았다 열면 지난 광고로 시작하지 않는다', async () => {
  jest.useFakeTimers();
  try {
    const next = jest.fn();
    const sheet = (visible: boolean) => (
      <CoachingLimitSheet visible={visible} onClose={jest.fn()} from="upload" onRewarded={next} />
    );
    await earnReward();
    expect(await screen.findByText('+1')).toBeOnTheScreen();
    await screen.rerender(sheet(true));
    await act(async () => jest.advanceTimersByTimeAsync(1500));
    expect(onRewarded).not.toHaveBeenCalled();
    expect(next).toHaveBeenCalledTimes(1);

    await screen.rerender(sheet(false));
    await screen.rerender(sheet(true));
    await fireEvent.press(await screen.findByText('광고 보고 1회 더'));
    expect(await screen.findByText('+1')).toBeOnTheScreen();
    await screen.rerender(sheet(false));
    await screen.rerender(sheet(true));
    await act(async () => jest.advanceTimersByTimeAsync(1500));
    expect(next).toHaveBeenCalledTimes(1);
    expect(screen.getByText('광고 보고 1회 더')).toBeOnTheScreen();
  } finally {
    jest.useRealTimers();
  }
});
