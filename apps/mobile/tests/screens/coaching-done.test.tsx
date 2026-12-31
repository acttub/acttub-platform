import AsyncStorage from '@react-native-async-storage/async-storage';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Share } from 'react-native';

import CoachingDoneScreen from '@/app/coaching-done';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { showRewarded } from '@/lib/full-screen-ad';
import { practiceNote } from '../helpers/practice-note';

const mockRouter = { dismissTo: jest.fn(), replace: jest.fn() };
let mockParams: { practiceId?: string; startedAt?: string } = {};
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
jest.mock('@react-native-async-storage/async-storage', () =>
  jest.requireActual('@react-native-async-storage/async-storage/jest/async-storage-mock'),
);
jest.mock('@/lib/api', () => ({
  api: { getPracticeNote: jest.fn(), putNoteRating: jest.fn(), coachingRewardStatus: jest.fn(), coachingRewardGranted: jest.fn() },
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: '11111111-1111-4111-8111-111111111111' } }) }));
jest.mock('@/lib/full-screen-ad', () => ({ showRewarded: jest.fn() }));
jest.mock('@/lib/ads', () => {
  const ads = jest.requireActual('@/lib/ads');
  // 이 시험의 모듈에서만 실제 지급 확인을 두 번, 대기 없이 실행한다.
  ads.REWARD_CONFIRM_DELAYS_MS.splice(0, Infinity, 0, 0);
  return { ...ads, confirmReward: jest.fn(ads.confirmReward) };
});
jest.mock('@/lib/practice/first-use-graduation', () => ({ markFirstUseDone: jest.fn(async () => undefined), currentFirstUseOwner: () => 'u1' }));
jest.mock('@/lib/practice-days', () => ({ rememberSessionPracticeDay: jest.fn() }));

const getPracticeNote = api.getPracticeNote as jest.Mock;
const status = api.coachingRewardStatus as jest.Mock;
const granted = api.coachingRewardGranted as jest.Mock;
const ad = showRewarded as jest.Mock;
const REWARD = '광고 보고 1회 더';
const rewardEvents = () => ((logEvent as jest.Mock).mock.calls as Parameters<typeof logEvent>[]).filter(([name]) => name.startsWith('coaching_reward_'));
const { rememberSessionPracticeDay } = jest.requireMock('@/lib/practice-days');

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = { practiceId: 'p1' };
  getPracticeNote.mockRejectedValue(Object.assign(new Error('nf'), { code: 'note_not_found' }));
  status.mockReset().mockResolvedValue({ available: false });
  granted.mockReset();
  ad.mockReset();
});

test('오늘 코칭 끝 — DoneScreen 틀, 코칭 평가(노트에 남김), 「홈으로 가기」는 홈', async () => {
  const { markFirstUseDone } = jest.requireMock('@/lib/practice/first-use-graduation');
  getPracticeNote.mockResolvedValue(practiceNote());
  await render(<CoachingDoneScreen />);

  // 코칭을 마무리까지 왔으니 첫 사용자 화면은 졸업이다(SOMA-827).
  expect(markFirstUseDone).toHaveBeenCalledWith('coach');
  expect(await screen.findByText('첫 줄 전에 한 박자 쉬기')).toBeOnTheScreen();
  expect(screen.getByText('다음에 해 볼 것')).toBeOnTheScreen();
  expect(await screen.findByText('이 코칭 어땠어요?')).toBeOnTheScreen();
  expect(screen.getByText('도움 됐어요')).toBeOnTheScreen();
  expect(screen.getByText('아쉬웠어요')).toBeOnTheScreen();
  expect(getPracticeNote).toHaveBeenCalledWith('p1');

  await fireEvent.press(screen.getByRole('button', { name: '홈으로 가기' }));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
});

test('노트가 없으면 평가 칸을 두지 않고, 공유는 시스템 공유 창을 연다', async () => {
  getPracticeNote.mockRejectedValue(Object.assign(new Error('nf'), { code: 'note_not_found' }));
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: 'sharedAction', activityType: undefined });
  await render(<CoachingDoneScreen />);

  expect(screen.queryByText('이 코칭 어땠어요?')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('SNS에 공유하기'));
  expect(share).toHaveBeenCalledWith({ message: '오늘 Acttub에서 연기 연습을 했어요.' });
});

// SOMA-1075 — 노트가 있으면 서버도 연습 1회로 센다. 시작한 날을 메모리에 적어 홈이 서버를 기다리지 않고 불꽃을 띄운다.
describe('연습한 날 미리 적기', () => {
  test('자정 전에 시작해 자정을 넘겨 끝낸 코칭은 끝낸 날이 아니라 시작 시각으로 적는다', async () => {
    mockParams = { practiceId: 'p1', startedAt: '2026-10-31T14:50:00.000Z' };
    getPracticeNote.mockResolvedValue(practiceNote());
    await render(<CoachingDoneScreen />);
    await screen.findByText('이 코칭 어땠어요?');
    expect(rememberSessionPracticeDay).toHaveBeenCalledWith('2026-10-31T14:50:00.000Z', 'u1');
  });

  test('며칠 전에 시작한 코칭을 이어 마치면 그 시작 시각으로 적는다', async () => {
    mockParams = { practiceId: 'p1', startedAt: '2026-10-25T03:00:00.000Z' };
    getPracticeNote.mockResolvedValue(practiceNote());
    await render(<CoachingDoneScreen />);
    await screen.findByText('이 코칭 어땠어요?');
    expect(rememberSessionPracticeDay).toHaveBeenCalledWith('2026-10-25T03:00:00.000Z', 'u1');
  });

  test('노트가 없는 회차(그만·영상 아님·생성 실패)는 적지 않는다', async () => {
    mockParams = { practiceId: 'p1', startedAt: '2026-10-31T14:50:00.000Z' };
    getPracticeNote.mockRejectedValue(Object.assign(new Error('nf'), { code: 'note_not_found' }));
    await render(<CoachingDoneScreen />);
    await waitFor(() => expect(getPracticeNote).toHaveBeenCalled());
    await act(async () => undefined);
    expect(rememberSessionPracticeDay).not.toHaveBeenCalled();
  });

  test('노트를 읽기 전에 화면을 떠나면 적지 않는다', async () => {
    mockParams = { practiceId: 'p1', startedAt: '2026-10-31T14:50:00.000Z' };
    let resolve: (v: unknown) => void = () => undefined;
    getPracticeNote.mockReturnValue(new Promise((r) => (resolve = r)));
    const view = await render(<CoachingDoneScreen />);
    await view.unmount();
    await act(async () => resolve(practiceNote()));
    expect(rememberSessionPracticeDay).not.toHaveBeenCalled();
  });
});

describe('앱 평가 부탁', () => {
  const CARD = 'Acttub 어떠셨어요?';
  const finish = async (practiceId: string) => {
    mockParams = { practiceId };
    const view = await render(<CoachingDoneScreen />);
    await act(async () => undefined);
    const asked = screen.queryByText(CARD) !== null;
    await view.unmount();
    return asked;
  };
  beforeEach(() => AsyncStorage.clear());

  test('코칭을 두 번째 마치면 묻는다. 같은 회차를 다시 열면 세지 않는다', async () => {
    getPracticeNote.mockResolvedValue(practiceNote());
    expect(await finish('p1')).toBe(false);
    expect(await finish('p1')).toBe(false);
    expect(await finish('p2')).toBe(true);
  });

  test('노트가 없는 회차는 마친 것으로 세지 않는다', async () => {
    expect(await finish('p1')).toBe(false);
    expect(await finish('p2')).toBe(false);
    expect(await finish('p3')).toBe(false);
  });
});

// SOMA-1297 — 무료 3회를 다 쓴 뒤에도 완료 화면에서 선택형 광고로 추가 코칭 1회를 받는다.
describe('광고 보고 1회 더', () => {
  test('서버가 보상 불가라고 하면 버튼이 없고, 홈은 그대로 쓴다', async () => {
    await render(<CoachingDoneScreen />);
    await waitFor(() => expect(status).toHaveBeenCalled());
    await act(async () => undefined);
    expect(screen.queryByText(REWARD)).not.toBeOnTheScreen();
    expect(rewardEvents()).toEqual([]);
    await fireEvent.press(screen.getByRole('button', { name: '홈으로 가기' }));
    expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
  });

  test('조회가 실패해도 버튼 없이 홈을 쓸 수 있다', async () => {
    status.mockRejectedValue(new Error('network'));
    await render(<CoachingDoneScreen />);
    await waitFor(() => expect(status).toHaveBeenCalled());
    await act(async () => undefined);
    expect(screen.queryByText(REWARD)).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '홈으로 가기' }));
    expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
  });

  test('가능하면 보이고, 광고를 다 보고 지급이 확인된 뒤에만 일반 코칭 시작 화면(/upload)으로 간다', async () => {
    status.mockResolvedValue({ available: true });
    granted.mockResolvedValueOnce({ granted: false }).mockResolvedValueOnce({ granted: true });
    ad.mockImplementationOnce(async (...args: Parameters<typeof showRewarded>) => {
      await args[4]?.beforeShow?.();
      args[4]?.onOpened?.();
      return 'earned';
    });
    await render(<CoachingDoneScreen />);
    await fireEvent.press(await screen.findByText(REWARD));

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(mockRouter.replace).toHaveBeenCalledTimes(1);
    const [, , verification] = ad.mock.calls[0];
    expect(granted).toHaveBeenCalledWith(verification.customData);
    expect(granted).toHaveBeenCalledTimes(2);
    expect(rewardEvents().map(([name]) => name)).toEqual([
      'coaching_reward_shown',
      'coaching_reward_click',
      'coaching_reward_ad_shown',
      'coaching_reward_earned',
      'coaching_reward_confirmed',
    ]);
    for (const [, props] of rewardEvents()) expect(props).toEqual({ from: 'coaching_done' });
  });

  test('지급이 확인되면 「+1」을 먼저 보여 준 뒤에 이동한다', async () => {
    status.mockResolvedValue({ available: true });
    granted.mockResolvedValue({ granted: true });
    ad.mockResolvedValue('earned');
    await render(<CoachingDoneScreen />);
    await fireEvent.press(await screen.findByText(REWARD));

    expect(await screen.findByText('+1')).toBeOnTheScreen();
    expect(screen.getByText('코칭 1회가 더해졌어요')).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
  });

  test('광고를 닫거나 광고가 없거나 지급이 확인되지 않으면 안내만 보이고 이동하지 않는다', async () => {
    status.mockResolvedValue({ available: true });
    granted.mockResolvedValue({ granted: false });
    await render(<CoachingDoneScreen />);

    ad.mockResolvedValueOnce('closed');
    await fireEvent.press(await screen.findByText(REWARD));
    expect(await screen.findByText('광고를 끝까지 봐야 1회가 더해져요.')).toBeOnTheScreen();

    ad.mockResolvedValueOnce('failed');
    await fireEvent.press(screen.getByText(REWARD));
    expect(await screen.findByText('지금은 볼 수 있는 광고가 없어요. 잠시 뒤에 다시 해 주세요.')).toBeOnTheScreen();

    ad.mockResolvedValueOnce('earned');
    await fireEvent.press(screen.getByText(REWARD));
    expect(await screen.findByText('아직 확인하지 못했어요. 잠시 뒤에 코칭을 다시 시작해 보세요.')).toBeOnTheScreen();

    expect(mockRouter.replace).not.toHaveBeenCalled();
    for (const reason of ['closed', 'no_ad', 'unconfirmed']) {
      expect(logEvent).toHaveBeenCalledWith('coaching_reward_failed', { from: 'coaching_done', reason });
    }
  });

  test('연타해도 광고는 한 번만 띄운다', async () => {
    status.mockResolvedValue({ available: true });
    ad.mockReturnValue(new Promise(() => undefined));
    await render(<CoachingDoneScreen />);
    const button = await screen.findByText(REWARD);
    await fireEvent.press(button);
    await fireEvent.press(button);
    expect(ad).toHaveBeenCalledTimes(1);
    expect(rewardEvents().filter(([name]) => name === 'coaching_reward_click')).toHaveLength(1);
  });

  test('광고를 보는 동안 화면을 떠나면 늦은 응답으로 이동하거나 지급을 묻지 않는다', async () => {
    status.mockResolvedValue({ available: true });
    let finish: (v: string) => void = () => undefined;
    ad.mockReturnValue(new Promise((r) => (finish = r)));
    const view = await render(<CoachingDoneScreen />);
    await fireEvent.press(await screen.findByText(REWARD));
    await view.unmount();
    await act(async () => finish('earned'));
    expect(granted).not.toHaveBeenCalled();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(logEvent).not.toHaveBeenCalledWith('coaching_reward_earned', expect.anything());
  });

  test('지급 확인 중 화면을 떠나면 확인이 끝나도 이동하지 않는다', async () => {
    status.mockResolvedValue({ available: true });
    ad.mockResolvedValue('earned');
    let answer: (v: { granted: boolean }) => void = () => undefined;
    granted.mockReturnValue(new Promise((r) => (answer = r)));
    const view = await render(<CoachingDoneScreen />);
    await fireEvent.press(await screen.findByText(REWARD));
    await waitFor(() => expect(granted).toHaveBeenCalled());
    await view.unmount();
    await act(async () => answer({ granted: true }));
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(logEvent).not.toHaveBeenCalledWith('coaching_reward_confirmed', expect.anything());
  });

  test('불러오는 동안 떠났으면 광고를 띄우기 직전에 막는다', async () => {
    status.mockResolvedValue({ available: true });
    let beforeShow: () => Promise<void> = () => Promise.resolve();
    ad.mockImplementation((...args: Parameters<typeof showRewarded>) => {
      if (args[4]?.beforeShow) beforeShow = args[4].beforeShow;
      return new Promise(() => undefined);
    });
    const view = await render(<CoachingDoneScreen />);
    await fireEvent.press(await screen.findByText(REWARD));
    await view.unmount();
    await expect(beforeShow()).rejects.toThrow();
  });
});
