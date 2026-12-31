import { beforeEach, jest, test } from '@jest/globals';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import * as Haptics from 'expo-haptics';
import { Platform, Share } from 'react-native';
import { useReducedMotion, withSpring, withTiming } from 'react-native-reanimated';

import { InviteCard, InviteLine, InviteProStrip, InviteShareRow } from '@/components/invite-card';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';

// 탭을 떠났다 돌아오는 것(다시 포커스)은 mockFocusCount 를 올리고 같은 칸을 다시 그려 흉내 낸다 — 칸은 내려가지 않는다.
let mockFocusCount = 0;
jest.mock('expo-router', () => ({
  useFocusEffect: (effect: () => void) => require('react').useEffect(effect, [effect, mockFocusCount]),
}));
jest.mock('expo-constants', () => ({ __esModule: true, default: { expoConfig: { android: { package: 'com.acttub.app' } } } }));
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('expo-haptics', () => ({ notificationAsync: jest.fn(() => Promise.resolve()), NotificationFeedbackType: { Success: 'success' } }));
// 「동작 줄이기」와 움직임 호출을 지켜본다 — 나머지는 실제 구현 그대로다.
jest.mock('react-native-reanimated', () => {
  const actual = jest.requireActual<typeof import('react-native-reanimated')>('react-native-reanimated');
  return {
    __esModule: true,
    ...actual,
    default: actual.default,
    useReducedMotion: jest.fn(() => false),
    withTiming: jest.fn(actual.withTiming),
    withSpring: jest.fn(actual.withSpring),
  };
});
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
let mockUserId = '11111111-1111-4111-8111-111111111111';
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: mockUserId } }) }));
jest.mock('@/lib/api', () => ({ api: { inviteMe: jest.fn(), redeemInviteCode: jest.fn(), billingMe: jest.fn() } }));
const mockStorage = new Map<string, string>();
jest.mock('@react-native-async-storage/async-storage', () => ({
  __esModule: true,
  default: {
    getItem: jest.fn(async (key: string) => mockStorage.get(key) ?? null),
    setItem: jest.fn(async (key: string, value: string) => void mockStorage.set(key, value)),
    removeItem: jest.fn(async (key: string) => void mockStorage.delete(key)),
  },
}));

const inviteMe = jest.mocked(api.inviteMe);
const redeem = jest.mocked(api.redeemInviteCode);
const log = jest.mocked(logEvent);
const billingMe = api.billingMe as unknown as jest.Mock<(...args: unknown[]) => Promise<unknown>>;

const me = {
  code: 'ABC234',
  can_redeem: true,
  redeem_until: '2026-11-30T00:00:00.000000Z',
  redeemed: false,
  rewarded: false,
  reward_count: 0,
  pro_until: null as string | null,
};

beforeEach(() => {
  jest.clearAllMocks();
  mockStorage.clear();
  mockUserId = '11111111-1111-4111-8111-111111111111';
  mockFocusCount = 0;
  (useReducedMotion as jest.Mock).mockReturnValue(false);
});

test('서버가 기능을 닫아 두었으면(404) 프로필 칸과 리딩 줄을 그리지 않는다', async () => {
  inviteMe.mockRejectedValue(Object.assign(new Error('invite_unavailable'), { status: 404, code: 'invite_unavailable' }));
  const card = await render(<InviteCard />);
  await act(async () => {});
  expect(inviteMe).toHaveBeenCalled();
  expect(screen.toJSON()).toBeNull();
  await card.unmount();

  await render(<InviteShareRow />);
  await act(async () => {});
  expect(inviteMe).toHaveBeenCalledTimes(2);
  expect(screen.toJSON()).toBeNull();
});

test('보상 조건 한 줄과 내 코드를 보이고, 공유 시트로 스토어 주소·코드·조건을 보낸다', async () => {
  inviteMe.mockResolvedValue({ ...me, can_redeem: false, redeem_until: null });
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<InviteCard />);

  expect(await screen.findByText('친구가 가입하고 첫 연습을 끝내면 둘 다 Pro 1개월')).toBeTruthy();
  expect(screen.getByText('내 초대 코드 ABC234')).toBeTruthy();
  expect(screen.queryByText('초대 코드 입력')).toBeNull();

  await fireEvent.press(screen.getByText('친구 초대하기'));
  await act(async () => {});
  const message = share.mock.calls[0][0].message as string;
  expect(message).toContain('초대 코드: ABC234');
  expect(message).toContain('가입하고 첫 연습을 끝내면 둘 다 Pro 1개월을 받아요.');
  expect(message).toContain('https://play.google.com/store/apps/details?id=com.acttub.app');
  expect(Platform.OS).toBe('ios'); // iOS 의 sharedAction 은 실제 공유다
  expect(log).toHaveBeenCalledWith('invite_share', { from: 'profile_top', result: 'shared' });
  expect(log.mock.calls.filter(([name]) => name === 'invite_card_view')).toEqual([['invite_card_view', { from: 'profile_top' }]]);
});

test('가입 7일 안이면 코드 입력 칸이 있고, 넣으면 서버 결과를 칸 아래 짧은 문구로 보인다', async () => {
  inviteMe.mockResolvedValue(me);
  redeem.mockRejectedValueOnce(Object.assign(new Error('own'), { status: 409, code: 'own_invite_code' }));
  await render(<InviteCard />);

  const input = await screen.findByLabelText('초대 코드 입력');
  await fireEvent.changeText(input, 'xy-z 789');
  expect(screen.getByLabelText('초대 코드 입력').props.value).toBe('XYZ789');
  await fireEvent.press(screen.getByText('확인'));
  await act(async () => {});
  expect(redeem).toHaveBeenCalledWith('XYZ789');
  expect(screen.getByText('내 코드는 넣을 수 없어요.')).toBeTruthy();
  expect(log).toHaveBeenCalledWith('invite_redeem_fail', { reason: 'own_code' });

  redeem.mockResolvedValueOnce({ ...me, can_redeem: false, redeem_until: null, redeemed: true });
  await fireEvent.press(screen.getByText('확인'));
  await act(async () => {});
  expect(screen.getByText('초대 코드를 넣었어요. 첫 연습을 끝내면 Pro 1개월을 받아요.')).toBeTruthy();
  expect(screen.queryByLabelText('초대 코드 입력')).toBeNull();
  expect(log).toHaveBeenCalledWith('invite_redeem_success');
});

test('딥링크로 받은 코드를 넣기 칸에 채워 두고, 자동으로 넣지는 않는다', async () => {
  mockStorage.set('acttub.invite.pendingCode', 'XYZ789');
  inviteMe.mockResolvedValue(me);
  await render(<InviteCard />);

  await waitFor(() => expect(screen.getByLabelText('초대 코드 입력').props.value).toBe('XYZ789'));
  expect(redeem).not.toHaveBeenCalled();
  expect(mockStorage.has('acttub.invite.pendingCode')).toBe(false);
});

test('보상 수가 늘었으면 지급 이벤트를 한 번 남긴다', async () => {
  inviteMe.mockResolvedValue({ ...me, can_redeem: false, redeem_until: null, redeemed: true, rewarded: true, reward_count: 1 });
  await render(<InviteCard />);

  expect(await screen.findByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
  await waitFor(() => expect(log).toHaveBeenCalledWith('invite_reward_granted', { count: 1 }));
});

test('리딩 끝 화면 줄은 같은 공유를 리딩에서 연 것으로 남긴다', async () => {
  inviteMe.mockResolvedValue(me);
  jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.dismissedAction, activityType: undefined });
  await render(<InviteShareRow />);

  await fireEvent.press(await screen.findByText('친구 초대하기'));
  await act(async () => {});
  expect(Platform.OS).toBe('ios');
  expect(log).toHaveBeenCalledWith('invite_share', { from: 'reading_done', result: 'dismissed' });
});

// ── Pro 에 막히는 자리의 친구 초대 줄(SOMA-1270) ───────────────────────

const free = { status: 'none', pro: false, app_enabled: true };
const forbidden = () => Object.assign(new Error('invite_member_required'), { status: 403, code: 'invite_member_required' });
const closed = () => Object.assign(new Error('invite_unavailable'), { status: 404, code: 'invite_unavailable' });
const views = () => log.mock.calls.filter(([name]) => name === 'invite_card_view');

const LINES = [
  { spot: 'reading_voice', label: '친구 초대하면 Pro 1개월 무료 · 초대하기 ›' },
  { spot: 'coaching_limit', label: '친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›' },
  { spot: 'script_limit', label: '친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›' },
] as const;

test.each(LINES)('$spot 줄 — 무료 회원에게 보이고, 보일 때 한 번 기록하고, 누르면 바로 공유를 연다', async ({ spot, label }) => {
  inviteMe.mockResolvedValue(me);
  billingMe.mockResolvedValue(free);
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  const view = await render(<InviteLine spot={spot} />);

  await fireEvent.press(await screen.findByText(label));
  await act(async () => {});
  expect(share).toHaveBeenCalledTimes(1);
  expect(share.mock.calls[0][0].message as string).toContain('초대 코드: ABC234');
  expect(log).toHaveBeenCalledWith('invite_share', { from: spot, result: 'shared' });
  await view.rerender(<InviteLine spot={spot} />);
  expect(views()).toEqual([['invite_card_view', { from: spot }]]);
});

test('Pro 화면 띠 — 제목·조건·[친구 초대하기], 누르면 from=pro 로 공유를 연다', async () => {
  inviteMe.mockResolvedValue(me);
  billingMe.mockResolvedValue(free);
  jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.dismissedAction, activityType: undefined });
  await render(<InviteProStrip />);

  expect(await screen.findByText('돈 안 내고 써 보려면')).toBeTruthy();
  expect(screen.getByText('친구가 가입하고 첫 연습을 끝내면 둘 다 Pro 1개월')).toBeTruthy();
  await fireEvent.press(screen.getByText('친구 초대하기'));
  await act(async () => {});
  expect(log).toHaveBeenCalledWith('invite_share', { from: 'pro', result: 'dismissed' });
  expect(views()).toEqual([['invite_card_view', { from: 'pro' }]]);
});

test.each([
  ['이미 Pro', () => billingMe.mockResolvedValue({ ...free, pro: true, status: 'active' })],
  ['게스트(403)', () => inviteMe.mockRejectedValue(forbidden())],
  ['초대가 닫힌 서버(404)', () => inviteMe.mockRejectedValue(closed())],
])('%s 이면 Pro 띠와 줄을 그리지 않고 기록도 남기지 않는다', async (_name, arrange) => {
  inviteMe.mockResolvedValue(me);
  billingMe.mockResolvedValue(free);
  arrange();
  const strip = await render(<InviteProStrip />);
  await act(async () => {});
  expect(inviteMe).toHaveBeenCalled();
  expect(screen.toJSON()).toBeNull();
  await strip.unmount();

  await render(<InviteLine spot="coaching_limit" />);
  await act(async () => {});
  expect(screen.toJSON()).toBeNull();
  expect(views()).toEqual([]);
});

test('결제 기능이 닫힌 서버(billing 404)에서는 아무도 Pro 가 아니므로 줄을 보인다', async () => {
  inviteMe.mockResolvedValue(me);
  billingMe.mockRejectedValue(Object.assign(new Error('billing_unavailable'), { status: 404, code: 'billing_unavailable' }));
  await render(<InviteLine spot="script_limit" />);
  expect(await screen.findByText('친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›')).toBeTruthy();
});

// SOMA-1257 — 친구 초대 보상을 처음 보는 순간 액티가 폴짝 뛰고 성공 진동이 한 번 온다. 기기에 계정별로 기억해 다시 열면 없다.
const rewardedMe = { ...me, can_redeem: false, redeem_until: null, redeemed: true, rewarded: true, reward_count: 1 };

test('보상을 처음 볼 때 액티 축하와 성공 진동을 한 번 띄우고, 다시 열면 띄우지 않는다', async () => {
  inviteMe.mockResolvedValue(rewardedMe);
  const first = await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();
  expect(screen.getByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
  expect(Haptics.notificationAsync).toHaveBeenCalledTimes(1);
  expect(Haptics.notificationAsync).toHaveBeenCalledWith('success');
  expect(mockStorage.get(`acttub.invite.rewardSeen.${mockUserId}`)).toBe('1');
  await first.unmount();

  await render(<InviteCard />);
  expect(await screen.findByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
  await act(async () => {});
  expect(screen.queryByTestId('invite-reward-acty')).toBeNull();
  expect(Haptics.notificationAsync).toHaveBeenCalledTimes(1);
});

test('같은 기기라도 다른 계정은 자기 보상을 처음 볼 때 따로 축하한다', async () => {
  mockStorage.set('acttub.invite.rewardSeen.11111111-1111-4111-8111-111111111111', '1');
  mockUserId = '22222222-2222-4222-8222-222222222222';
  inviteMe.mockResolvedValue(rewardedMe);
  await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();
});

test('초대한 사람도 보상 수가 늘면 받은 문구와 함께 축하한다', async () => {
  inviteMe.mockResolvedValue({ ...me, can_redeem: false, redeem_until: null, reward_count: 1 });
  await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();
  expect(screen.getByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
});

test('보상이 없으면 액티도 진동도 없다', async () => {
  inviteMe.mockResolvedValue({ ...me, redeemed: true });
  await render(<InviteCard />);
  expect(await screen.findByText('초대 코드를 넣었어요. 첫 연습을 끝내면 Pro 1개월을 받아요.')).toBeTruthy();
  await act(async () => {});
  expect(screen.queryByTestId('invite-reward-acty')).toBeNull();
  expect(Haptics.notificationAsync).not.toHaveBeenCalled();
});

test('「동작 줄이기」를 켜 두면 액티는 멈춘 그림으로 보인다', async () => {
  (useReducedMotion as jest.Mock).mockReturnValue(true);
  inviteMe.mockResolvedValue(rewardedMe);
  await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();
  expect(withTiming).not.toHaveBeenCalled();
  expect(withSpring).not.toHaveBeenCalled();
});

test('「동작 줄이기」가 꺼져 있으면 액티가 움직인다', async () => {
  inviteMe.mockResolvedValue(rewardedMe);
  await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();
  expect(withTiming).toHaveBeenCalled();
});

test('초대받은 보상을 기다리는 중이면, 초대한 보상을 받았어도 기다림 문구를 같이 보인다', async () => {
  inviteMe.mockResolvedValue({ ...me, can_redeem: false, redeem_until: null, redeemed: true, rewarded: false, reward_count: 1 });
  await render(<InviteCard />);
  expect(await screen.findByText('초대 코드를 넣었어요. 첫 연습을 끝내면 Pro 1개월을 받아요.')).toBeTruthy();
  expect(screen.getByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
});

test('탭에 다시 돌아와 새 보상이 없으면 액티는 사라지고 받은 문구는 남는다', async () => {
  inviteMe.mockResolvedValue(rewardedMe);
  const card = await render(<InviteCard />);
  expect(await screen.findByTestId('invite-reward-acty')).toBeOnTheScreen();

  mockFocusCount += 1;
  await card.rerender(<InviteCard />);
  await waitFor(() => expect(inviteMe).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(screen.queryByTestId('invite-reward-acty')).toBeNull());
  expect(screen.getByText('친구 초대 보상으로 Pro 1개월을 받았어요.')).toBeTruthy();
  expect(Haptics.notificationAsync).toHaveBeenCalledTimes(1);
  // 칸이 보인 기록과 보상 지급 기록도 한 번씩만 남는다.
  expect(views()).toEqual([['invite_card_view', { from: 'profile_top' }]]);
  expect(log.mock.calls.filter(([name]) => name === 'invite_reward_granted')).toEqual([['invite_reward_granted', { count: 1 }]]);
});

test('안드로이드는 공유 창을 닫아도 sharedAction 이 오므로 창이 열린 것(sheet_opened)으로만 남기고 공유로 세지 않는다', async () => {
  // SOMA-1286: 안드로이드 Share.share 는 사용자가 아무 앱도 고르지 않고 닫아도 sharedAction 으로 끝난다.
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  inviteMe.mockResolvedValue(me);
  jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<InviteShareRow />);

  await fireEvent.press(await screen.findByText('친구 초대하기'));
  await act(async () => {});
  expect(log).toHaveBeenCalledWith('invite_share', { from: 'reading_done', result: 'sheet_opened' });
  expect(log).not.toHaveBeenCalledWith('invite_share', expect.objectContaining({ result: 'shared' }));
  os.restore();
});

test('공유 창을 못 열면 failed 로 남긴다', async () => {
  inviteMe.mockResolvedValue({ ...me, can_redeem: false, redeem_until: null });
  jest.spyOn(Share, 'share').mockRejectedValue(new Error('share_failed'));
  await render(<InviteCard />);

  await fireEvent.press(await screen.findByText('친구 초대하기'));
  await act(async () => {});
  expect(log).toHaveBeenCalledWith('invite_share', { from: 'profile_top', result: 'failed' });
});
