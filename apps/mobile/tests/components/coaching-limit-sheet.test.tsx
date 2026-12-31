import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { useState } from 'react';
import { Platform, Share } from 'react-native';

import { CoachingLimitSheet } from '@/components/pro-ui';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { showRewarded } from '@/lib/full-screen-ad';

const mockRouter = { push: jest.fn() };

jest.mock('expo-router', () => ({ useRouter: () => mockRouter }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
// 확인창이 「광고 보고 1회 더」(SOMA-1067)를 위해 부르는 것들. onRewarded 를 주지 않으므로 서버에 묻지 않는다.
jest.mock('@/lib/api', () => ({
  api: { coachingRewardStatus: jest.fn(), coachingRewardGranted: jest.fn(), inviteMe: jest.fn(), billingMe: jest.fn() },
}));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: '11111111-1111-4111-8111-111111111111' } }) }));
jest.mock('@/lib/full-screen-ad', () => ({ showRewarded: jest.fn() }));

const modal = () => screen.container.queryAll((node) => typeof node.props.onRequestClose === 'function')[0];
const logs = () => jest.mocked(logEvent).mock.calls.filter(([name]) => name.startsWith('free_limit_'));

beforeEach(() => {
  jest.clearAllMocks();
});

test('뜰 때 free_limit_shown 을 한 번 남기고, 다시 그려져도 더 남기지 않는다(11/27)', async () => {
  const onClose = jest.fn();
  const view = await render(<CoachingLimitSheet visible onClose={onClose} from="upload" />);
  await view.rerender(<CoachingLimitSheet visible onClose={jest.fn()} from="upload" />);
  expect(logs()).toEqual([['free_limit_shown', { kind: 'coaching', from: 'upload' }]]);
});

test('보이지 않으면 아무것도 남기지 않는다', async () => {
  await render(<CoachingLimitSheet visible={false} onClose={jest.fn()} from="upload" />);
  expect(logs()).toEqual([]);
});

test('[Pro 알아보기]는 한 번만 기록하고 코칭 한도 Pro 안내로 간다', async () => {
  const onClose = jest.fn();
  await render(<CoachingLimitSheet visible onClose={onClose} from="upload" />);
  await fireEvent.press(screen.getByText('Pro 알아보기'));
  await fireEvent.press(screen.getByText('Pro 알아보기'));
  expect(logs()).toEqual([
    ['free_limit_shown', { kind: 'coaching', from: 'upload' }],
    ['free_limit_action', { kind: 'coaching', action: 'pro' }],
  ]);
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/pro', params: { from: 'coaching' } });
  expect(onClose).toHaveBeenCalled();
});

test('[내일 할게요]는 later, 다시 뜬 뒤 바깥을 누르면 close 로 남긴다', async () => {
  const onClose = jest.fn();
  const view = await render(<CoachingLimitSheet visible onClose={onClose} from="upload" />);
  await fireEvent.press(screen.getByText('내일 할게요'));
  await view.rerender(<CoachingLimitSheet visible={false} onClose={onClose} from="upload" />);
  await view.rerender(<CoachingLimitSheet visible onClose={onClose} from="upload" />);
  await fireEvent(modal(), 'requestClose');
  expect(logs()).toEqual([
    ['free_limit_shown', { kind: 'coaching', from: 'upload' }],
    ['free_limit_action', { kind: 'coaching', action: 'later' }],
    ['free_limit_shown', { kind: 'coaching', from: 'upload' }],
    ['free_limit_action', { kind: 'coaching', action: 'close' }],
  ]);
  expect(onClose).toHaveBeenCalledTimes(2);
});

// SOMA-1270 — 버튼 아래 가운데 친구 초대 한 줄.
const INVITE_LINE = '친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›';

function LimitHost() {
  const [visible, setVisible] = useState(true);
  return <CoachingLimitSheet visible={visible} onClose={() => setVisible(false)} from="upload" />;
}
const shares = () => jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'invite_share');

test('iOS 는 친구 초대 줄을 누르면 확인창을 닫고, 완전히 닫힌 뒤(onDismiss)에 공유를 한 번 연다', async () => {
  jest.mocked(api.inviteMe).mockResolvedValue({ code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0, pro_until: null });
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<LimitHost />);
  const line = await screen.findByText(INVITE_LINE);
  expect(logEvent).toHaveBeenCalledWith('invite_card_view', { from: 'coaching_limit' });
  const onDismiss = modal().props.onDismiss as () => void;

  await fireEvent.press(line);
  // 확인창이 닫히는 중에는 아직 열지 않는다 — 확인창 위에서 열면 시트를 닫을 때 화면이 멈춘다.
  expect(screen.queryByText(INVITE_LINE)).not.toBeOnTheScreen();
  expect(share).not.toHaveBeenCalled();

  await act(async () => onDismiss());
  await act(async () => onDismiss());
  expect(share).toHaveBeenCalledTimes(1);
  expect(shares()).toEqual([['invite_share', { from: 'coaching_limit', result: 'shared' }]]);
  expect(logs()).toEqual([
    ['free_limit_shown', { kind: 'coaching', from: 'upload' }],
    ['free_limit_action', { kind: 'coaching', action: 'invite' }],
  ]);
  expect(screen.queryByText(INVITE_LINE)).not.toBeOnTheScreen(); // 공유 뒤 다시 뜨지 않는다
});

test('안드로이드는 확인창이 내려간 뒤 onDismiss 없이 공유를 한 번 연다', async () => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  jest.mocked(api.inviteMe).mockResolvedValue({ code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0, pro_until: null });
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  const seen: boolean[] = [];
  jest.spyOn(Share, 'share').mockImplementation(async () => {
    seen.push(screen.queryByText(INVITE_LINE) !== null);
    return { action: Share.sharedAction, activityType: undefined };
  });
  await render(<LimitHost />);
  await fireEvent.press(await screen.findByText(INVITE_LINE));
  await act(async () => {});
  expect(seen).toEqual([false]);
  expect(shares()).toEqual([['invite_share', { from: 'coaching_limit', result: 'sheet_opened' }]]);
  os.restore();
});

test('그냥 닫으면(내일 할게요) 공유를 열지 않는다', async () => {
  jest.mocked(api.inviteMe).mockResolvedValue({ code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0, pro_until: null });
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<LimitHost />);
  await screen.findByText(INVITE_LINE);
  const onDismiss = modal().props.onDismiss as () => void;
  await fireEvent.press(screen.getByText('내일 할게요'));
  await act(async () => onDismiss());
  expect(share).not.toHaveBeenCalled();
});

test('초대가 닫혀 있으면(404) 친구 초대 줄이 없다', async () => {
  jest.mocked(api.inviteMe).mockRejectedValue(Object.assign(new Error('closed'), { status: 404, code: 'invite_unavailable' }));
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  await render(<CoachingLimitSheet visible onClose={jest.fn()} from="upload" />);
  await act(async () => {});
  expect(screen.getByText('Pro 알아보기')).toBeOnTheScreen();
  expect(screen.queryByText(INVITE_LINE)).not.toBeOnTheScreen();
});

// SOMA-1413 — 광고도 확인창이 완전히 닫힌 뒤에 띄운다. iOS 는 닫히는 중인 창 위에 광고를 올리면 거절한다.
describe.each(['home_card', 'upload'] as const)('광고 보고 1회 더 (%s)', (from) => {
  const REWARD = '광고 보고 1회 더';
  let beforeShow: () => Promise<void>;

  /** 광고를 불러온 직후까지 간다 — beforeShow 가 끝나야 광고가 뜬다. */
  async function loadAd() {
    jest.mocked(api.inviteMe).mockRejectedValue(new Error('closed'));
    jest.mocked(api.coachingRewardStatus).mockResolvedValue({ available: true } as never);
    jest.mocked(showRewarded).mockImplementation((...args) => {
      beforeShow = args[4]!.beforeShow!;
      return new Promise(() => undefined);
    });
    const view = await render(<CoachingLimitSheet visible onClose={jest.fn()} from={from} onRewarded={jest.fn()} />);
    await fireEvent.press(await screen.findByText(REWARD));
    return view;
  }
  const watch = (promise: Promise<void>) => {
    const seen = { result: 'waiting' };
    promise.then(() => (seen.result = 'show'), () => (seen.result = 'blocked'));
    return seen;
  };

  test('iOS 는 시간이 얼마나 지나든 확인창이 완전히 닫혔다고 알려야 광고를 띄운다', async () => {
    await loadAd();
    const onDismiss = modal().props.onDismiss as () => void;
    jest.useFakeTimers();
    try {
      let seen = { result: '' };
      await act(async () => {
        seen = watch(beforeShow());
      });
      expect(screen.queryByText(REWARD)).not.toBeOnTheScreen();
      await act(async () => {
        jest.advanceTimersByTime(5000);
      });
      expect(seen.result).toBe('waiting');
      await act(async () => onDismiss());
      expect(seen.result).toBe('show');
    } finally {
      jest.useRealTimers();
    }
  });

  test('안드로이드는 닫힘 알림 없이도 확인창이 내려가면 광고를 띄운다', async () => {
    const os = jest.replaceProperty(Platform, 'OS', 'android');
    await loadAd();
    let seen = { result: '' };
    await act(async () => {
      seen = watch(beforeShow());
    });
    expect(screen.queryByText(REWARD)).not.toBeOnTheScreen();
    expect(seen.result).toBe('show');
    os.restore();
  });

  test('확인창이 닫히는 사이 화면을 떠나면 광고를 띄우지 않는다', async () => {
    const view = await loadAd();
    let seen = { result: '' };
    await act(async () => {
      seen = watch(beforeShow());
    });
    await view.unmount();
    await act(async () => undefined);
    expect(seen.result).toBe('blocked');
  });
});
