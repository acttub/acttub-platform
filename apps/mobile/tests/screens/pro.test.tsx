import { act, fireEvent, render, renderHook, screen, waitFor } from '@testing-library/react-native';
import * as WebBrowser from 'expo-web-browser';
import { AppState, Linking, Platform, Share } from 'react-native';

import ProScreen from '@/app/pro';
import ProDoneScreen from '@/app/pro-done';
import ProManageScreen from '@/app/pro-manage';
import SettingsScreen from '@/app/settings';
import { useStorePurchase } from '@/hooks/use-store-purchase';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';

import { fixToday } from '../helpers/fix-today';

// 결제일이 올해 날짜로 읽히는 날에 고정한다. 해가 바뀌면 문구에 연도가 붙는다.
fixToday('2026-11-01T03:00:00Z');

const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn(), canGoBack: jest.fn(() => true) };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
  useFocusEffect: (effect: () => void) => require('react').useEffect(effect, [effect]),
}));
jest.mock('expo-image', () => ({ Image: () => null }));
const mockRc = {
  isConfigured: jest.fn(() => Promise.resolve(false)),
  configure: jest.fn(),
  getAppUserID: jest.fn(() => Promise.resolve('11111111-1111-4111-8111-111111111111')),
  logIn: jest.fn(() => Promise.resolve({ customerInfo: {}, created: false })),
  logOut: jest.fn(() => Promise.resolve({})),
  isAnonymous: jest.fn(() => Promise.resolve(false)),
  getOfferings: jest.fn(),
  purchasePackage: jest.fn(),
  restorePurchases: jest.fn(() => Promise.resolve({})),
  getCustomerInfo: jest.fn(),
};
jest.mock('react-native-purchases', () => ({
  __esModule: true,
  default: new Proxy({}, { get: (_t, name: string) => (...a: unknown[]) => (mockRc as Record<string, jest.Mock>)[name](...a) }),
}));
jest.mock('expo-application', () => ({ applicationId: 'com.acttub.app' }));
jest.mock('expo-web-browser', () => ({ openAuthSessionAsync: jest.fn(), openBrowserAsync: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ signOut: jest.fn(), user: { id: '11111111-1111-4111-8111-111111111111' } }) }));
jest.mock('@/lib/api', () => ({
  api: {
    billingMe: jest.fn(),
    syncStorePurchases: jest.fn(),
    inviteMe: jest.fn(),
  },
}));

const billingMe = api.billingMe as jest.Mock;
const syncStorePurchases = api.syncStorePurchases as jest.Mock;
const USER = '11111111-1111-4111-8111-111111111111';

const active = {
  status: 'active',
  pro: true,
  amount: 3900,
  period_end: '2026-11-23T01:00:00Z',
  next_billing_at: '2026-11-23T01:00:00Z',
  card_company: '신한',
  card_last4: '1234',
  retry_count: 0,
  limits_enforced: false,
  provider: 'toss',
  app_enabled: false,
};
const none = { ...active, status: 'none', pro: false, provider: null, period_end: null, next_billing_at: null, card_company: null, card_last4: null };

beforeEach(() => {
  jest.clearAllMocks();
  mockRc.isConfigured.mockResolvedValue(false);
  process.env.EXPO_PUBLIC_REVENUECAT_IOS_KEY = 'appl_test';
  process.env.EXPO_PUBLIC_REVENUECAT_ANDROID_KEY = 'goog_test';
  mockParams = {};
  Platform.OS = 'android';
});

test('Pro 안내 — 앱 결제가 닫혀 있으면 제목·혜택 세 줄만 있고 요금제·구매 버튼·웹 결제 링크는 없다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: false });
  await render(<ProScreen />);

  expect(screen.getByText('Pro로 제한 없이 연습해요')).toBeOnTheScreen();
  expect(screen.getByText('코칭·대본 보관 제한 없이')).toBeOnTheScreen();
  expect(screen.getByText('상위 AI 모델로 더 자세한 코칭')).toBeOnTheScreen();
  expect(screen.getByText('발음 보고서 · 고품질 목소리 · 광고 없음')).toBeOnTheScreen();
  await waitFor(() => expect(billingMe).toHaveBeenCalled());
  expect(screen.queryByText('월 구독')).not.toBeOnTheScreen();
  expect(screen.queryByText('Pro 시작하기')).not.toBeOnTheScreen();
  expect(screen.queryByText(/acttub\.com\/pricing/)).not.toBeOnTheScreen();
  expect(mockRc.configure).not.toHaveBeenCalled();
});

const pkg = (identifier: string, productId: string, priceString: string, price?: number, pricePerMonthString?: string) => ({
  identifier,
  product: { identifier: productId, priceString, price, pricePerMonthString },
});
const monthlyPkg = pkg('$rc_monthly', 'acttub_pro_monthly', '₩3,900', 3900);
const annualPkg = { ...pkg('$rc_annual', 'acttub_pro_yearly', '₩32,500', 32500, '₩2,708'), product: { identifier: 'acttub_pro_yearly', priceString: '₩32,500', price: 32500, pricePerMonthString: '₩2,708', currencyCode: 'KRW' } };
const offerings = (current: Record<string, unknown> | null) => ({ current, all: {} });
const MONTHLY_BTN = 'Pro 시작하기 · 월 ₩3,900';
const YEARLY_BTN = 'Pro 시작하기 · 1년 ₩32,500';
const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name);

test('스토어 구독(Android) — 요금제·현지화 가격·자동 갱신·해지 방법·약관이 보이고, 우리 user id 로 RevenueCat 을 열어 월 패키지를 산 뒤 서버 동기화로 완료 화면에 간다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: null, availablePackages: [monthlyPkg] }));
  let finishPurchase: () => void = () => undefined;
  mockRc.purchasePackage.mockImplementation(() => new Promise((resolve) => (finishPurchase = () => resolve({ customerInfo: {} }))));
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await render(<ProScreen />);

  expect(await screen.findByText('월 ₩3,900')).toBeOnTheScreen();
  expect(mockRc.configure).toHaveBeenCalledWith({ apiKey: 'goog_test', appUserID: USER });
  expect(screen.getByText('월 구독')).toBeOnTheScreen();
  expect(screen.getByText('매달 결제')).toBeOnTheScreen();
  expect(screen.queryByText('매달 자동 갱신')).not.toBeOnTheScreen();
  expect(screen.getByText('해지는 Play 스토어 > 결제 및 정기 결제에서 언제든 할 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('이용약관')).toBeOnTheScreen();
  expect(screen.getByText('개인정보 처리방침')).toBeOnTheScreen();
  expect(screen.queryByText(/acttub\.com\/pricing/)).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByText(MONTHLY_BTN));
  expect(await screen.findByText('결제창을 여는 중이에요')).toBeOnTheScreen();
  expect(mockRc.purchasePackage).toHaveBeenCalledWith(monthlyPkg);
  await act(async () => finishPurchase());
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/pro-done'));
  expect(syncStorePurchases).toHaveBeenCalledTimes(1);
});

test('구매와 복원을 연달아 눌러도 하나만 시작하고 확인이 끝났을 때 화면에 있는 처리만 부른다', async () => {
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  let confirm: (me: unknown) => void = () => undefined;
  syncStorePurchases.mockImplementation(() => new Promise((resolve) => (confirm = resolve)));
  const before = { onPurchased: jest.fn(), onConfirmed: jest.fn() };
  const after = { onPurchased: jest.fn(), onConfirmed: jest.fn() };
  const { result, rerender } = await renderHook(
    (callbacks: typeof before) => useStorePurchase({ enabled: true, ...callbacks }),
    { initialProps: before },
  );
  await waitFor(() => expect(result.current.prices.monthly).toBe('₩3,900'));
  await act(async () => {
    result.current.begin('monthly');
    result.current.begin('monthly');
    result.current.restore();
  });
  await waitFor(() => expect(syncStorePurchases).toHaveBeenCalledTimes(1));
  expect(mockRc.purchasePackage).toHaveBeenCalledTimes(1);
  expect(mockRc.restorePurchases).not.toHaveBeenCalled();
  expect(result.current.busy).toBe(true);
  await rerender(after);
  const me = { ...active, provider: 'google' };
  await act(async () => confirm(me));
  expect(before.onPurchased).not.toHaveBeenCalled();
  expect(before.onConfirmed).not.toHaveBeenCalled();
  expect(after.onPurchased).toHaveBeenCalledWith('monthly');
  expect(after.onConfirmed).toHaveBeenCalledWith(me);
  expect(after.onPurchased.mock.invocationCallOrder[0]).toBeLessThan(after.onConfirmed.mock.invocationCallOrder[0]);
  expect(result.current.busy).toBe(false);
});

test('결제를 확인하는 사이 화면을 떠났으면 열어 둔 화면을 완료 화면으로 바꾸지 않는다. 구매 기록은 남긴다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: null, availablePackages: [monthlyPkg] }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  let confirm: (me: unknown) => void = () => undefined;
  syncStorePurchases.mockImplementation(() => new Promise((resolve) => (confirm = resolve)));
  const view = await render(<ProScreen />);
  await fireEvent.press(await screen.findByText(MONTHLY_BTN));
  await waitFor(() => expect(syncStorePurchases).toHaveBeenCalled());
  await view.unmount();
  await act(async () => confirm({ ...active, provider: 'google' }));

  expect(logged('pro_purchase_done')).toHaveLength(1);
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('스토어 구독(iOS) — 결제가 끝나도 서버가 Pro 라고 할 때만 완료 화면에 가고, 서버가 거절하면 안내만 한다', async () => {
  Platform.OS = 'ios';
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  syncStorePurchases.mockRejectedValue(Object.assign(new Error('taken'), { status: 409, code: 'already_subscribed' }));
  await render(<ProScreen />);
  expect(await screen.findByText('월 ₩3,900')).toBeOnTheScreen();
  expect(mockRc.configure).toHaveBeenCalledWith({ apiKey: 'appl_test', appUserID: USER });
  expect(screen.getByText('해지는 설정 > Apple 계정 > 구독에서 언제든 할 수 있어요.')).toBeOnTheScreen();
  // 두 요금제 모두 「월 ₩○○」로 비교하고, 연 구독 칸에 실제 청구액과 아끼는 금액을 보인다.
  expect(screen.getByText('월 ₩2,708')).toBeOnTheScreen();
  expect(screen.getByText('1년 ₩32,500')).toBeOnTheScreen();
  expect(screen.getByText(/1년에 .*14,300 아껴요/)).toBeOnTheScreen();
  expect(screen.queryByText('1년에 한 번 결제')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByText(YEARLY_BTN));
  expect(await screen.findByText('이미 Pro를 이용 중이에요.')).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
  expect(logged('pro_purchase_done')).toEqual([]);
});

test('스토어 구독 — 사용자가 결제를 취소하면 오류 없이 버튼이 돌아오고 서버를 부르지 않는다. 결제 대기는 안내한다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  mockRc.purchasePackage.mockRejectedValueOnce(Object.assign(new Error('cancel'), { code: '1', userCancelled: true }));
  await render(<ProScreen />);
  await fireEvent.press(await screen.findByText(MONTHLY_BTN));
  expect(await screen.findByText(MONTHLY_BTN)).toBeOnTheScreen();
  expect(screen.queryByText(/스토어에 연결하지 못했어요/)).not.toBeOnTheScreen();
  expect(syncStorePurchases).not.toHaveBeenCalled();

  mockRc.purchasePackage.mockRejectedValueOnce(Object.assign(new Error('pending'), { code: '20', userCancelled: false }));
  await fireEvent.press(screen.getByText(MONTHLY_BTN));
  expect(await screen.findByText(/결제가 아직 끝나지 않았어요/)).toBeOnTheScreen();
  expect(syncStorePurchases).not.toHaveBeenCalled();
});

test.each(['1', '20'])('복원 실패는 결제 취소·대기 코드(%s)라도 스토어 오류를 보이고 다시 시도할 수 있다', async (code) => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  mockRc.restorePurchases.mockRejectedValueOnce(Object.assign(new Error('restore'), { code }));
  await render(<ProScreen />);
  await fireEvent.press(await screen.findByText('구매 복원'));
  expect(await screen.findByText(/스토어에 연결하지 못했어요/)).toBeOnTheScreen();
  expect(syncStorePurchases).not.toHaveBeenCalled();
  syncStorePurchases.mockResolvedValueOnce({ ...active, provider: 'google' });
  await fireEvent.press(screen.getByText('구매 복원'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/pro-done'));
  expect(logged('pro_purchase_done')).toEqual([]);
});

test('구매 복원 — RevenueCat 복원 뒤 서버 동기화로 확인하고, 서버가 Pro 가 아니라고 하면 없다고 안내한다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  syncStorePurchases.mockResolvedValueOnce({ ...none, app_enabled: true });
  await render(<ProScreen />);
  await fireEvent.press(await screen.findByText('구매 복원'));
  expect(await screen.findByText('복원할 구독이 없어요')).toBeOnTheScreen();
  expect(mockRc.restorePurchases).toHaveBeenCalledTimes(1);

  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await fireEvent.press(screen.getByText('구매 복원'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/pro-done'));
  expect(mockRc.restorePurchases).toHaveBeenCalledTimes(2);
  expect(logged('pro_purchase_done')).toEqual([]);
});

test('RevenueCat 키가 없는 빌드는 스토어에 연결하지 않고 구매 버튼을 누를 수 없다', async () => {
  process.env.EXPO_PUBLIC_REVENUECAT_ANDROID_KEY = '';
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  await render(<ProScreen />);
  expect(await screen.findByText('Pro 시작하기')).toBeOnTheScreen();
  expect(mockRc.configure).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByText('Pro 시작하기'));
  expect(mockRc.purchasePackage).not.toHaveBeenCalled();
});

test('이미 Pro(웹 결제 등)이면 요금제·구매 버튼 대신 상태 상자만 보이고 스토어에 연결하지 않는다', async () => {
  billingMe.mockResolvedValue({ ...active, app_enabled: true });
  await render(<ProScreen />);
  expect(await screen.findByText('이미 Pro를 이용 중이에요')).toBeOnTheScreen();
  expect(screen.queryByText('Pro 시작하기')).not.toBeOnTheScreen();
  expect(screen.queryByText('월 구독')).not.toBeOnTheScreen();
  expect(screen.queryByText('이용약관')).not.toBeOnTheScreen();
  expect(screen.queryByText('구매 복원')).not.toBeOnTheScreen();
  expect(mockRc.configure).not.toHaveBeenCalled();
  expect(logged('pro_view')).toEqual([]);
});

test('구독 관리에 돌아오면 해가 달라진 결제일을 갱신하고 스토어 동기화는 30초부터 다시 한다', async () => {
  const start = Date.parse('2026-12-31T23:59:59+09:00');
  const now = jest.spyOn(Date, 'now').mockReturnValue(start);
  try {
    const me = { ...active, provider: 'google', next_billing_at: '2027-01-23T01:00:00Z' };
    billingMe.mockImplementation(async () => ({ ...me }));
    syncStorePurchases.mockImplementation(async () => ({ ...me }));
    await render(<ProManageScreen />);
    expect(await screen.findByText('다음 결제 2027년 1월 23일')).toBeOnTheScreen();
    expect(syncStorePurchases).toHaveBeenCalledTimes(1);
    const resume = async (ms: number) => {
      now.mockReturnValue(start + ms);
      await act(async () => {
        for (const [event, handle] of jest.mocked(AppState.addEventListener).mock.calls) {
          if (event === 'change') handle('active');
        }
      });
    };
    await resume(29_999);
    expect(screen.getByText('다음 결제 1월 23일')).toBeOnTheScreen();
    expect(syncStorePurchases).toHaveBeenCalledTimes(1);
    await resume(30_000);
    expect(syncStorePurchases).toHaveBeenCalledTimes(2);
    expect(billingMe).toHaveBeenCalledTimes(3);
  } finally {
    now.mockRestore();
  }
});

test('구독 관리 — 이 기기 스토어 구독이면 PRO · 요금제 · 다음 결제와 스토어 구독 관리 줄이 스토어 화면을 연다(Android 는 이 앱의 정기 결제 목록)', async () => {
  billingMe.mockResolvedValue({ ...active, provider: 'google' });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  const openURL = jest.spyOn(Linking, 'openURL').mockResolvedValue(undefined);
  const { unmount } = await render(<ProManageScreen />);
  expect(await screen.findByText('월 구독 · 3,900원')).toBeOnTheScreen();
  expect(screen.getByText('PRO')).toBeOnTheScreen();
  expect(screen.getByText('다음 결제 11월 23일')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('Play 스토어에서 구독 관리'));
  expect(openURL).toHaveBeenCalledWith('https://play.google.com/store/account/subscriptions?package=com.acttub.app');
  await unmount();

  Platform.OS = 'ios';
  billingMe.mockResolvedValue({ ...active, provider: 'apple' });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'apple' });
  await render(<ProManageScreen />);
  await fireEvent.press(await screen.findByText('App Store에서 구독 관리'));
  expect(openURL).toHaveBeenLastCalledWith('https://apps.apple.com/account/subscriptions');
  openURL.mockRestore();
});

test('구독 관리 — 결제하지 못한(past_due) 스토어 구독은 결제 수단 확인을 말하고 환불·복원 줄과 [결제 수단 확인하기]가 스토어를 연다', async () => {
  Platform.OS = 'ios';
  billingMe.mockResolvedValue({ ...active, provider: 'apple', status: 'past_due', pro: false, app_enabled: true });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'apple', status: 'past_due', pro: false, app_enabled: true });
  const openURL = jest.spyOn(Linking, 'openURL').mockResolvedValue(undefined);
  await render(<ProManageScreen />);
  expect(await screen.findByText('결제하지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('월 구독')).toBeOnTheScreen();
  expect(screen.getByText('App Store에서 결제 수단을 확인해 주세요')).toBeOnTheScreen();
  expect(screen.getByText('환불 기준')).toBeOnTheScreen();
  expect(screen.getByText('구매 복원')).toBeOnTheScreen();
  expect(screen.queryByText('PRO')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('결제 수단 확인하기'));
  expect(openURL).toHaveBeenLastCalledWith('https://apps.apple.com/account/subscriptions');
  openURL.mockRestore();
});

test('구독 관리 — 무료면 「무료 이용 중」과 [Pro 알아보기], 구매 복원은 스토어 복원 뒤 서버가 없다고 하면 알린다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  syncStorePurchases.mockResolvedValue({ ...none, app_enabled: true });
  await render(<ProManageScreen />);
  expect(await screen.findByText('무료 이용 중')).toBeOnTheScreen();
  expect(screen.getByText('지금 요금제')).toBeOnTheScreen();
  expect(screen.getByText('코칭 하루 3회 · 대본 3개 보관')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('구매 복원'));
  expect(await screen.findByText('복원할 구독이 없어요')).toBeOnTheScreen();
  expect(mockRc.restorePurchases).toHaveBeenCalledTimes(1);
  await fireEvent.press(screen.getByText('환불 기준'));
  expect(WebBrowser.openBrowserAsync).toHaveBeenLastCalledWith('https://acttub.com/refund');
  await fireEvent.press(screen.getByText('Pro 알아보기'));
  expect(mockRouter.push).toHaveBeenCalledWith('/pro');
});

test('연 구독(스토어 가격으로 할인율·월 환산) — 두 요금제 모두 오른쪽에 「월 ₩○○」, 연 구독 설명에 1년 가격과 아끼는 금액, 버튼에 1년 가격을 보이고 연 패키지($rc_annual)로 결제한다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await render(<ProScreen />);
  expect(await screen.findByText('1년 ₩32,500')).toBeOnTheScreen();
  expect(screen.getByText('30% 할인')).toBeOnTheScreen();
  expect(screen.getByText('월 ₩2,708')).toBeOnTheScreen();
  expect(screen.getByText(/1년에 .*14,300 아껴요/)).toBeOnTheScreen();
  expect(screen.getByText('월 ₩3,900')).toBeOnTheScreen();
  expect(screen.getByText('매달 결제')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('월 구독'));
  expect(screen.getByText(MONTHLY_BTN)).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('연 구독'));
  expect(screen.getByRole('radio', { name: /연 구독/ })).toBeSelected();

  await fireEvent.press(screen.getByText(YEARLY_BTN));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/pro-done'));
  expect(mockRc.purchasePackage).toHaveBeenCalledWith(annualPkg);
});

test('연 패키지가 오퍼링에 아직 없으면 가격을 받은 뒤 월 구독으로 골라지고, 연 구독은 고를 수 없으며 월 구독은 그대로 살 수 있다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: null, availablePackages: [monthlyPkg] }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await render(<ProScreen />);
  expect(await screen.findByText('월 ₩3,900')).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: /월 구독/ })).toBeSelected();
  await fireEvent.press(screen.getByText('연 구독'));
  expect(screen.getByRole('radio', { name: /월 구독/ })).toBeSelected();
  expect(screen.getByRole('radio', { name: /연 구독/ })).toBeDisabled();
  await fireEvent.press(screen.getByText(MONTHLY_BTN));
  await waitFor(() => expect(mockRc.purchasePackage).toHaveBeenCalledWith(monthlyPkg));
});

test('결제 완료 — 요금제·다음 결제를 요약하고 [확인]은 들어온 곳으로 돌아간다', async () => {
  billingMe.mockResolvedValue({ ...active, provider: 'apple', amount: 32500 });
  await render(<ProDoneScreen />);
  expect(screen.getByText('이제 Pro예요')).toBeOnTheScreen();
  expect(screen.getByText('코칭과 대본 보관을 제한 없이 쓸 수 있어요.')).toBeOnTheScreen();
  expect(await screen.findByText('연 구독 · 32,500원')).toBeOnTheScreen();
  expect(screen.getByText('다음 결제')).toBeOnTheScreen();
  expect(screen.getByText('11월 23일')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('확인'));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('구독 관리 — 웹에서 결제한 구독은 상태와 환불 기준 줄만, 변경·해지·복원 버튼과 웹 링크는 없다', async () => {
  billingMe.mockResolvedValue(active);
  await render(<ProManageScreen />);
  expect(await screen.findByText('웹에서 결제한 구독이에요')).toBeOnTheScreen();
  expect(screen.getByText('월 구독 · 다음 결제 11월 23일')).toBeOnTheScreen();
  expect(screen.getByText('환불 기준')).toBeOnTheScreen();
  expect(screen.queryByText('구매 복원')).not.toBeOnTheScreen();
  expect(screen.queryByText('자동결제 해지')).not.toBeOnTheScreen();
  expect(screen.queryByText('결제 수단 바꾸기')).not.toBeOnTheScreen();
  expect(screen.queryByText(/acttub\.com/)).not.toBeOnTheScreen();
});

test('구독 관리 — 서버가 결제 기능을 닫았으면 나간다', async () => {
  billingMe.mockRejectedValue(Object.assign(new Error('closed'), { status: 404, code: 'billing_unavailable' }));
  await render(<ProManageScreen />);
  await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
});

test('설정 — 앱 Pro 스위치가 켜져 있으면 「ACTTUB Pro」 줄이 Pro 안내로 간다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  await render(<SettingsScreen />);
  await fireEvent.press(await screen.findByText('Pro로 제한 없이 연습해요'));
  expect(mockRouter.push).toHaveBeenCalledWith('/pro');
});

test('설정 — 앱 스위치가 꺼져 있어도 웹에서 결제한 사람에게는 구독 관리 줄이 보인다', async () => {
  billingMe.mockResolvedValueOnce(active);
  await render(<SettingsScreen />);
  await fireEvent.press(await screen.findByText('Pro 이용 중'));
  expect(mockRouter.push).toHaveBeenCalledWith('/pro-manage');
});

test('설정 — 앱 스위치가 꺼져 있고 Pro 도 아니면 구매 진입이 없다', async () => {
  billingMe.mockResolvedValue(none);
  await render(<SettingsScreen />);
  await waitFor(() => expect(billingMe).toHaveBeenCalled());
  expect(screen.queryByText('ACTTUB Pro')).not.toBeOnTheScreen();
});

test('설정 — 결제 기능이 닫혀 있으면(404) 줄이 없다', async () => {
  billingMe.mockRejectedValue(Object.assign(new Error('closed'), { status: 404, code: 'billing_unavailable' }));
  await render(<SettingsScreen />);
  await waitFor(() => expect(billingMe).toHaveBeenCalled());
  expect(screen.queryByText('ACTTUB Pro')).not.toBeOnTheScreen();
});

test('Pro 안내 — 요금제는 연 구독이 먼저이고 기본으로 골라져 있어 바로 연 패키지로 결제한다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await render(<ProScreen />);
  await screen.findByText('월 ₩3,900');
  const radios = screen.getAllByRole('radio');
  expect(radios.map((r) => r.props.accessibilityState)).toEqual([
    { selected: true, disabled: false },
    { selected: false, disabled: false },
  ]);
  expect(screen.getByRole('radio', { name: /연 구독/ })).toBeSelected();
  await fireEvent.press(screen.getByText(YEARLY_BTN));
  await waitFor(() => expect(mockRc.purchasePackage).toHaveBeenCalledWith(annualPkg));
});

test('Pro 안내 — 들어온 곳을 붙여 열림·결제 누름·결제 완료를 한 번씩 남긴다', async () => {
  mockParams = { from: 'coaching' };
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  mockRc.purchasePackage.mockResolvedValue({ customerInfo: {} });
  syncStorePurchases.mockResolvedValue({ ...active, provider: 'google' });
  await render(<ProScreen />);
  await screen.findByText('월 ₩3,900');
  expect(logged('pro_view')).toEqual([['pro_view', { from: 'coaching' }]]);
  expect(logged('pro_purchase_tap')).toEqual([]);

  await fireEvent.press(screen.getByText(YEARLY_BTN));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/pro-done'));
  expect(logged('pro_view')).toHaveLength(1);
  expect(logged('pro_purchase_tap')).toEqual([['pro_purchase_tap', { from: 'coaching', plan: 'yearly' }]]);
  expect(logged('pro_purchase_done')).toEqual([['pro_purchase_done', { from: 'coaching', plan: 'yearly' }]]);
});

test('Pro 안내 — 대본 만들기 무료 한도에서 오면(from=sample_script) 한도 상자·하루 20번 혜택을 보이고 열림에 그 들어온 곳을 남긴다', async () => {
  mockParams = { from: 'sample_script' };
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  await render(<ProScreen />);
  await screen.findByText('월 ₩3,900');
  expect(screen.getByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByText('내일 다시 무료로 만들 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('대본을 하루 20번까지 만들어요')).toBeOnTheScreen();
  expect(screen.getByText('대본 만들기 하루 20번')).toBeOnTheScreen();
  expect(logged('pro_view')).toEqual([['pro_view', { from: 'sample_script' }]]);
});

test('Pro 안내 — 앱 결제가 닫혀 있으면 열림을 남기지 않는다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: false });
  await render(<ProScreen />);
  await waitFor(() => expect(billingMe).toHaveBeenCalled());
  expect(logged('pro_view')).toEqual([]);
});

test('Pro 안내 — 코칭 한도에서 오면 위 상자에 오늘 한도를 말하고 코칭 제목·혜택을 보인다', async () => {
  mockParams = { from: 'coaching' };
  billingMe.mockResolvedValue({ ...none, app_enabled: false });
  await render(<ProScreen />);
  expect(screen.getByText('오늘 무료 코칭 3회를 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByText('내일 다시 무료로 받을 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('코칭을 제한 없이 받아요')).toBeOnTheScreen();
  expect(screen.getByText('코칭 횟수 제한 없이')).toBeOnTheScreen();
  expect(screen.getByText('반복되는 버릇을 기억해 짚어 줘요')).toBeOnTheScreen();
  expect(screen.queryByText('Pro로 제한 없이 연습해요')).not.toBeOnTheScreen();
  await waitFor(() => expect(billingMe).toHaveBeenCalled());
});

test('Pro 안내 — 대본 한도·발음 보고서에서 오면 그 제목을 보이고, 모르는 값은 기본 안내다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: false });
  mockParams = { from: 'script' };
  const { unmount } = await render(<ProScreen />);
  expect(screen.getByText('무료는 대본 3개까지 보관해요')).toBeOnTheScreen();
  expect(screen.getByText('대본을 제한 없이 보관해요')).toBeOnTheScreen();
  expect(screen.getByText('리딩 대본 보관 제한 없이')).toBeOnTheScreen();
  await unmount();

  mockParams = { from: 'pron' };
  const second = await render(<ProScreen />);
  expect(screen.getByText('발음 보고서를 받아 보세요')).toBeOnTheScreen();
  expect(screen.getByText('리딩이 끝나면 발음 보고서')).toBeOnTheScreen();
  await second.unmount();

  mockParams = { from: 'nope' };
  await render(<ProScreen />);
  expect(screen.getByText('Pro로 제한 없이 연습해요')).toBeOnTheScreen();
  await waitFor(() => expect(billingMe).toHaveBeenCalledTimes(3));
});

test('Pro 안내 — 가격을 받는 동안은 가격 자리가 뼈대이고 [Pro 시작하기]는 눌리지 않는다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockReturnValue(new Promise(() => undefined));
  await render(<ProScreen />);
  await waitFor(() => expect(mockRc.getOfferings).toHaveBeenCalled());
  expect(screen.getByText('매달 결제')).toBeOnTheScreen();
  expect(screen.getByText('1년에 한 번 결제')).toBeOnTheScreen();
  expect(screen.queryByText(/아껴요/)).not.toBeOnTheScreen();
  expect(screen.getByRole('button', { name: 'Pro 시작하기' })).toBeDisabled();
});

test('Pro 안내 — 스토어에서 가격을 못 받으면 요금제 대신 「가격을 불러오지 못했어요」 상자이고 버튼은 눌리지 않는다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockRejectedValue(new Error('offline'));
  await render(<ProScreen />);
  expect(await screen.findByText('가격을 불러오지 못했어요')).toBeOnTheScreen();
  expect(screen.queryByText('월 구독')).not.toBeOnTheScreen();
  expect(screen.getByRole('button', { name: 'Pro 시작하기' })).toBeDisabled();
  expect(screen.getByText('구매 복원')).toBeOnTheScreen();
});

test('Pro 안내 — 결제가 실패하면 버튼 바로 위에 한 줄로 알리고 다시 누를 수 있다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  mockRc.purchasePackage.mockRejectedValueOnce(Object.assign(new Error('store'), { code: '2', userCancelled: false }));
  await render(<ProScreen />);
  await fireEvent.press(await screen.findByText(MONTHLY_BTN));
  expect(await screen.findByText('스토어에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: MONTHLY_BTN })).toBeEnabled();
});

test('Pro 안내 — 이용약관·개인정보 처리방침은 웹 문서를 열고, 뒤로 꺾쇠는 들어온 곳으로 간다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg }));
  await render(<ProScreen />);
  await fireEvent.press(await screen.findByText('개인정보 처리방침'));
  expect(WebBrowser.openBrowserAsync).toHaveBeenLastCalledWith('https://acttub.com/privacy');
  await fireEvent.press(screen.getByText('이용약관'));
  expect(WebBrowser.openBrowserAsync).toHaveBeenLastCalledWith('https://acttub.com/terms');
  await fireEvent.press(screen.getByLabelText('뒤로'));
  expect(mockRouter.back).toHaveBeenCalled();
});

// SOMA-1270 — 결제 버튼 위 「돈 안 내고 써 보려면」 친구 초대 띠.
const inviteMe = api.inviteMe as jest.Mock;
const invite = { code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0 };

test('Pro 안내 — 무료 회원이고 초대가 열려 있으면 결제 버튼 위에 친구 초대 띠가 있고, 누르면 OS 공유를 연다', async () => {
  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  inviteMe.mockResolvedValue(invite);
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<ProScreen />);

  expect(await screen.findByText('돈 안 내고 써 보려면')).toBeOnTheScreen();
  expect(await screen.findByText(YEARLY_BTN)).toBeOnTheScreen();
  const hosts = screen.container.queryAll((node) => typeof node.type === 'string');
  expect(hosts.indexOf(screen.getByText('돈 안 내고 써 보려면') as never)).toBeLessThan(hosts.indexOf(screen.getByText(YEARLY_BTN) as never));
  await fireEvent.press(screen.getByText('친구 초대하기'));
  await act(async () => {});
  expect(share).toHaveBeenCalledTimes(1);
  // 이 파일 기본은 안드로이드다. 안드로이드의 sharedAction 은 공유 창이 열린 것까지만 안다(SOMA-1286).
  expect(logged('invite_share')).toEqual([['invite_share', { from: 'pro', result: 'sheet_opened' }]]);
  expect(logged('invite_card_view')).toEqual([['invite_card_view', { from: 'pro' }]]);
});

test('Pro 안내 — 이미 Pro 이거나 초대가 닫혀 있으면(404) 친구 초대 띠가 없다', async () => {
  billingMe.mockResolvedValue(active);
  inviteMe.mockResolvedValue(invite);
  const view = await render(<ProScreen />);
  expect(await screen.findByText('이미 Pro를 이용 중이에요')).toBeOnTheScreen();
  await act(async () => {});
  expect(screen.queryByText('돈 안 내고 써 보려면')).not.toBeOnTheScreen();
  await view.unmount();

  billingMe.mockResolvedValue({ ...none, app_enabled: true });
  inviteMe.mockRejectedValue(Object.assign(new Error('invite_unavailable'), { status: 404, code: 'invite_unavailable' }));
  mockRc.getOfferings.mockResolvedValue(offerings({ monthly: monthlyPkg, annual: annualPkg }));
  await render(<ProScreen />);
  expect(await screen.findByText(YEARLY_BTN)).toBeOnTheScreen();
  await act(async () => {});
  expect(screen.queryByText('돈 안 내고 써 보려면')).not.toBeOnTheScreen();
  expect(logged('invite_card_view')).toEqual([]);
});
