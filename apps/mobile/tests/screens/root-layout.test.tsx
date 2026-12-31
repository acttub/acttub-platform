jest.mock('@react-native-async-storage/async-storage', () => require('@react-native-async-storage/async-storage/jest/async-storage-mock'));
jest.mock('@/hooks/use-store-recovery', () => ({ useStoreRecovery: jest.fn() }));
import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { createContext, useContext } from 'react';
import { AppState, Platform } from 'react-native';
import * as SplashScreen from 'expo-splash-screen';
import AsyncStorage from '@react-native-async-storage/async-storage';
import { getTrackingPermissionsAsync, requestTrackingPermissionsAsync } from 'expo-tracking-transparency';
import { TRACKING_INTRO_KEY } from '@/lib/tracking-intro';

import { flushPendingPushTokenDeletions, configureNotificationHandling, onPushTapped, takeColdStartPushTap } from '@/lib/notifications';
import { sweepDeviceFiles, trimVoiceFiles } from '@/lib/account-files';
import { api } from '@/lib/api';
import { setVoiceModelSource } from '@/lib/reading/tts/assets';
import { installNavigationGuard } from '@/lib/navigation-guard';
import { initCrashlytics, markScreen } from '@/lib/crashlytics';
import { initMetaSdk } from '@/lib/meta-events';
import { startSignupAttributionListener } from '@/lib/signup-attribution-runtime';
import { logEvent, logScreenView } from '@/lib/analytics';
import { postHog, syncPostHog } from '@/lib/posthog';
import { pendingAnalysisStore } from '@/lib/analysis-storage';
import { useAuth } from '@/lib/auth';
import { consentGate } from '@/lib/consent-gate';
import RootLayout from '@/app/_layout';
import { markHomeReady, resetHomeReadyForTest } from '@/lib/launch-splash';

type AuthState = {
  status: 'loading' | 'signedIn' | 'signedOut';
  user: { id: string } | null;
  consentEntry: { status: string; entry?: object | null };
  consentBlocked: boolean;
  profile: { status: string };
  signup: object | null;
  updateRequired: boolean;
  maintenance: { message: string | null; until: string | null } | null;
};

// 알림은 이미 있는 탭으로 돌아간다(dismissTo). 여기서는 어디로 가는지만 보므로 replace 와 같은 기록에 남긴다.
const mockReplace = jest.fn();
const mockRouter = { replace: mockReplace, dismissTo: mockReplace, push: jest.fn(), dismissAll: jest.fn(), canDismiss: jest.fn() };
const mockNav = { segments: ['(tabs)'] as string[], pathname: '/', params: {} as Record<string, string> };
let mockFontsLoaded = true;
jest.mock('expo-router', () => {
  const { Text, View } = require('react-native');
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const Stack = ({ screenOptions, children }: { screenOptions: any; children: any }) => (
    <View>
      {screenOptions.header ? (screenOptions.header({ options: {} }) as never) : <Text>네이티브 머리</Text>}
      {screenOptions.headerLeft ? (screenOptions.headerLeft() as never) : null}
      <Text>{`상태 줄 ${screenOptions.statusBarStyle ?? '안 정함'}`}</Text>
      {children as never}
    </View>
  );
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  Stack.Screen = ({ name, options }: { name: string; options: any }) =>
    typeof options === 'function' ? (
      <Text>{`${name} 제목 ${options({ route: {} }).title}`}</Text>
    ) : options?.statusBarStyle ? (
      <Text>{`${name} 상태 줄 ${options.statusBarStyle}`}</Text>
    ) : null;
  return {
    router: { tag: 'global-router' },
    Stack,
    useRouter: () => mockRouter,
    useSegments: () => mockNav.segments,
    usePathname: () => mockNav.pathname,
    useGlobalSearchParams: () => mockNav.params,
  };
});
jest.mock('expo-router/react-navigation', () => ({
  DefaultTheme: { colors: {} },
  ThemeProvider: ({ children }: { children: unknown }) => children,
  getFocusedRouteNameFromRoute: () => 'profile',
}));
jest.mock('expo-font', () => ({ useFonts: () => [mockFontsLoaded] }));
jest.mock('expo-splash-screen', () => ({ preventAutoHideAsync: jest.fn(), hideAsync: jest.fn() }));
jest.mock('expo-status-bar', () => ({ StatusBar: () => null }));
jest.mock('react-native-reanimated', () => ({}));
jest.mock('@/lib/global-font', () => ({}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn(), logScreenView: jest.fn() }));
jest.mock('expo-tracking-transparency', () => ({
  getTrackingPermissionsAsync: jest.fn(),
  requestTrackingPermissionsAsync: jest.fn(),
}));
jest.mock('@/lib/meta-events', () => ({ initMetaSdk: jest.fn() }));
jest.mock('@/lib/posthog', () => ({ postHog: { touch: jest.fn() }, syncPostHog: jest.fn() }));
jest.mock('@/lib/signup-attribution-runtime', () => ({ startSignupAttributionListener: jest.fn() }));
jest.mock('@/lib/crashlytics', () => ({ initCrashlytics: jest.fn(), markScreen: jest.fn() }));
jest.mock('@/lib/navigation-guard', () => ({ installNavigationGuard: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { getVoiceModel: jest.fn() } }));
jest.mock('@/lib/reading/tts/assets', () => ({ setVoiceModelSource: jest.fn() }));
jest.mock('@/lib/account-files', () => ({ sweepDeviceFiles: jest.fn(), trimVoiceFiles: jest.fn() }));
jest.mock('@/lib/analysis-storage', () => ({ pendingAnalysisStore: { loadForOwner: jest.fn() } }));
jest.mock('@/lib/notifications', () => ({
  configureNotificationHandling: jest.fn(),
  flushPendingPushTokenDeletions: jest.fn(),
  onPushTapped: jest.fn(),
  capturePushOpen: jest.fn(),
  takeColdStartPushTap: jest.fn(),
  setPushOpenSignedIn: jest.fn(),
}));
jest.mock('@/lib/auth', () => ({ AuthProvider: ({ children }: { children: unknown }) => children, useAuth: jest.fn() }));
jest.mock('@/components/app-header', () => ({ AppHeader: () => require('react').createElement(require('react-native').Text, null, '앱 머리') }));
jest.mock('@/components/header-back', () => ({ HeaderBack: () => require('react').createElement(require('react-native').Text, null, '뒤로 꺾쇠') }));
jest.mock('@/components/spotlight-guide', () => ({ SpotlightHost: () => null }));
// 진입 화면은 onShown 을 부르지 않는다 — 여기서 hideAsync 는 진입 화면을 닫았다는 뜻이다.
jest.mock('@/components/launch-splash-screen', () => ({ LaunchSplashScreen: () => require('react').createElement(require('react-native').Text, null, '진입 화면') }));
jest.mock('@/components/reconsent-popup', () => ({
  ReconsentPopup: ({ visible }: { visible: boolean }) =>
    visible ? require('react').createElement(require('react-native').Text, null, '재동의 팝업') : null,
}));

const loadForOwner = pendingAnalysisStore.loadForOwner as jest.Mock;
let pushListener: ((data: unknown) => void) | null = null;
let auth: AuthState;
// 실제 useAuth처럼 구독한 화면에 변경을 알린다. 컴파일러가 부모의 같은 자식을 재사용해도 게이트는 새 값을 읽는다.
const TestAuth = createContext<AuthState | null>(null);
function useTestAuth() {
  return useContext(TestAuth);
}
const layout = () => <TestAuth.Provider value={auth}><RootLayout /></TestAuth.Provider>;

const signedIn = (overrides: Partial<AuthState> = {}): AuthState => ({
  status: 'signedIn',
  user: { id: 'u1' },
  consentEntry: { status: 'allowed' },
  consentBlocked: false,
  profile: { status: 'complete' },
  signup: null,
  updateRequired: false,
  maintenance: null,
  ...overrides,
});

const startupCalls = {
  prevent: (SplashScreen.preventAutoHideAsync as jest.Mock).mock.calls.length,
  configure: (configureNotificationHandling as jest.Mock).mock.calls.length,
  flush: (flushPendingPushTokenDeletions as jest.Mock).mock.calls.length,
  sweep: (sweepDeviceFiles as jest.Mock).mock.calls.length,
  trim: (trimVoiceFiles as jest.Mock).mock.calls.length,
  guard: [...(installNavigationGuard as jest.Mock).mock.calls],
  voiceModel: (setVoiceModelSource as jest.Mock).mock.calls[0]?.[0] as (() => unknown) | undefined,
};

beforeEach(() => {
  jest.clearAllMocks();
  // 게이트 테스트는 홈이 이미 준비된 상태로 본다. 홈을 기다리는 로고는 아래 「홈을 기다리는 로고」에서 따로 본다.
  resetHomeReadyForTest();
  markHomeReady();
  mockFontsLoaded = true;
  mockNav.segments = ['(tabs)'];
  mockNav.pathname = '/';
  mockNav.params = {};
  mockRouter.canDismiss.mockReturnValue(false);
  consentGate.open();
  auth = signedIn();
  (useAuth as jest.Mock).mockImplementation(useTestAuth);
  loadForOwner.mockResolvedValue(null);
  (onPushTapped as jest.Mock).mockImplementation((fn: (data: unknown) => void) => {
    pushListener = fn;
    return () => undefined;
  });
  (takeColdStartPushTap as jest.Mock).mockResolvedValue(null);
  setAppState('active');
});

const originalAppState = Object.getOwnPropertyDescriptor(AppState, 'currentState')!;
function setAppState(value: string) {
  Object.defineProperty(AppState, 'currentState', { value, configurable: true, writable: true });
}

afterEach(() => {
  jest.restoreAllMocks();
  Object.defineProperty(AppState, 'currentState', originalAppState);
});

async function renderLayout() {
  const view = await render(layout());
  await act(async () => undefined);
  return view;
}

async function update(next: Partial<AuthState>, view: Awaited<ReturnType<typeof render>>) {
  auth = { ...auth, ...next };
  await view.rerender(layout());
  await act(async () => undefined);
}

test('앱을 열면 스플래시를 붙잡고 알림·남은 파일·이중 이동 방지를 준비한다', () => {
  const { voiceModel, ...calls } = startupCalls;
  expect(calls).toEqual({ prevent: 1, configure: 1, flush: 1, sweep: 1, trim: 1, guard: [[{ tag: 'global-router' }]] });
  // 꽂지 않으면 기기 목소리 모델을 두 배 큰 원본으로 받는다(SOMA-747).
  voiceModel?.();
  expect(api.getVoiceModel).toHaveBeenCalledTimes(1);
});

test('크래시 수집·가입 귀속·메타 SDK를 켜고 지금 화면을 기록한다', async () => {
  mockNav.segments = ['(tabs)', 'profile'];
  await renderLayout();

  expect(initCrashlytics).toHaveBeenCalledTimes(1);
  expect(startSignupAttributionListener).toHaveBeenCalledTimes(1);
  expect(initMetaSdk).toHaveBeenCalledTimes(1);
  expect(logScreenView).toHaveBeenCalledWith('/(tabs)/profile');
  expect(markScreen).toHaveBeenCalledWith('/(tabs)/profile');
});

test('앱이 아직 활성이 아니면 활성이 되는 순간 한 번만 메타 SDK를 켠다', async () => {
  setAppState('background');
  const remove = jest.fn();
  let onChange: ((state: string) => void) | undefined;
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, fn) => {
    onChange = fn as (state: string) => void;
    return { remove } as never;
  });
  const view = await renderLayout();

  expect(initMetaSdk).not.toHaveBeenCalled();
  onChange?.('inactive');
  expect(initMetaSdk).not.toHaveBeenCalled();
  onChange?.('active');
  expect(initMetaSdk).toHaveBeenCalledTimes(1);
  expect(remove).toHaveBeenCalledTimes(1);

  await view.unmount();
  expect(remove).toHaveBeenCalledTimes(2);
});

test('글꼴을 읽기 전에는 화면을 그리지 않는다', async () => {
  mockFontsLoaded = false;
  await renderLayout();
  expect(screen.queryByText('앱 머리')).not.toBeOnTheScreen();
  expect(logScreenView).not.toHaveBeenCalled();
  expect(initCrashlytics).toHaveBeenCalledTimes(1);
});

test('손을 뗄 때마다 탭 기록으로 넘긴다', async () => {
  await renderLayout();
  const event = { nativeEvent: { pageX: 1, pageY: 2 } };
  await fireEvent(screen.getByText('앱 머리'), 'touchEndCapture', event);
  expect(postHog.touch).toHaveBeenCalledWith(event);
});

describe('머리', () => {
  test('iOS는 직접 그린 머리와 뒤로 버튼을 쓴다', async () => {
    await renderLayout();
    expect(screen.getByText('앱 머리')).toBeOnTheScreen();
    expect(screen.getByText('뒤로 꺾쇠')).toBeOnTheScreen();
    expect(screen.getByText('(tabs) 제목 프로필')).toBeOnTheScreen();
  });

  test('안드로이드는 네이티브 머리를 쓴다', async () => {
    jest.replaceProperty(Platform, 'OS', 'android');
    await renderLayout();
    expect(screen.getByText('네이티브 머리')).toBeOnTheScreen();
    expect(screen.queryByText('뒤로 꺾쇠')).not.toBeOnTheScreen();
  });
});

// iOS 는 <StatusBar> 가 아니라 화면 스택 옵션이 상태 줄 글자색을 정한다. 안 정하면 기기 다크 모드를 따라 흰 바탕에 흰 글자가 된다.
describe('상태 줄', () => {
  test('iOS는 화면 스택이 어두운 글자로 정하고, 촬영 화면만 밝은 글자로 정한다', async () => {
    await renderLayout();
    expect(screen.getByText('상태 줄 dark')).toBeOnTheScreen();
    expect(screen.getByText('record-video 상태 줄 light')).toBeOnTheScreen();
  });

  test('iOS는 파란 진입 화면이 덮는 동안 밝은 글자였다가 걷히면 어두운 글자로 바뀐다', async () => {
    resetHomeReadyForTest();
    await renderLayout();
    expect(screen.getByText('상태 줄 light')).toBeOnTheScreen();
    await act(async () => markHomeReady());
    expect(screen.getByText('상태 줄 dark')).toBeOnTheScreen();
  });

  test('안드로이드는 화면 스택으로 정하지 않는다 — <StatusBar> 가 정한다', async () => {
    jest.replaceProperty(Platform, 'OS', 'android');
    await renderLayout();
    expect(screen.getByText('상태 줄 안 정함')).toBeOnTheScreen();
    expect(screen.queryByText('record-video 상태 줄 light')).not.toBeOnTheScreen();
  });
});

describe('게이트', () => {
  test('인증을 읽는 중에는 아무것도 그리거나 옮기지 않는다', async () => {
    auth = signedIn({ status: 'loading', user: null });
    const view = await renderLayout();

    expect(screen.queryByText('앱 머리')).not.toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(SplashScreen.hideAsync).not.toHaveBeenCalled();

    await update({ status: 'signedOut' }, view);
    expect(mockRouter.replace).toHaveBeenCalledWith('/login');
    expect(screen.getByText('앱 머리')).toBeOnTheScreen();
  });

  test('업데이트가 필요하면 업데이트 안내로 보내고, 이미 거기면 그대로 둔다', async () => {
    auth = signedIn({ status: 'loading', updateRequired: true });
    const view = await renderLayout();

    expect(mockRouter.replace).toHaveBeenCalledWith('/update-required');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();

    mockNav.segments = ['update-required'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('점검 중이면 재동의 팝업 없이 점검 화면으로 보내고, 풀리면 홈부터 다시 연다', async () => {
    const notice = { message: null, until: null };
    auth = signedIn({ consentEntry: { status: 'error' }, profile: { status: 'error' }, maintenance: notice });
    const view = await renderLayout();

    expect(mockRouter.replace).toHaveBeenCalledWith('/maintenance');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();

    mockNav.segments = ['maintenance'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();

    // 풀린 뒤 동의·프로필을 다시 읽는 동안은 점검 화면에 둔다.
    await update({ maintenance: null, consentEntry: { status: 'checking' }, profile: { status: 'checking' } }, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
    await update({ consentEntry: { status: 'allowed' }, profile: { status: 'complete' } }, view);
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
  });

  test('로그아웃한 사람의 점검이 풀리면 로그인으로 보낸다', async () => {
    auth = signedIn({ status: 'signedOut', user: null, maintenance: { message: null, until: null } });
    mockNav.segments = ['maintenance'];
    const view = await renderLayout();
    expect(mockRouter.replace).not.toHaveBeenCalled();

    await update({ maintenance: null }, view);
    expect(mockRouter.replace).toHaveBeenCalledWith('/login');
  });

  test('업데이트와 점검이 겹치면 업데이트 안내가 먼저다', async () => {
    auth = signedIn({ updateRequired: true, maintenance: { message: null, until: null } });
    await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/update-required');
    expect(mockRouter.replace).not.toHaveBeenCalledWith('/maintenance');
  });

  test('로그아웃 상태면 쌓인 화면을 닫고 로그인으로 보낸다', async () => {
    mockRouter.canDismiss.mockReturnValue(true);
    auth = signedIn({ status: 'signedOut', user: null });
    await renderLayout();

    expect(mockRouter.dismissAll).toHaveBeenCalled();
    expect(mockRouter.replace).toHaveBeenCalledWith('/login');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('닫을 화면이 없으면 로그인으로 바꾸기만 하고, 로그인 화면이면 그대로 둔다', async () => {
    auth = signedIn({ status: 'signedOut', user: null });
    const view = await renderLayout();
    expect(mockRouter.dismissAll).not.toHaveBeenCalled();
    expect(mockRouter.replace).toHaveBeenCalledWith('/login');

    mockNav.segments = ['login'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('처음 온 신원은 가입 동의로 보낸다', async () => {
    auth = signedIn({ status: 'signedOut', user: null, signup: { documents: [] } });
    const view = await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/consent');

    mockNav.segments = ['consent'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('재동의가 필요하면 홈을 깔고 재동의 팝업을 띄운다', async () => {
    mockNav.segments = ['login'];
    auth = signedIn({ consentEntry: { status: 'decision_required' } });
    const view = await renderLayout();

    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    expect((syncPostHog as jest.Mock).mock.calls).toEqual([[false]]);
    expect(SplashScreen.hideAsync).toHaveBeenCalled();

    await update({ consentEntry: { status: 'checking' } }, view);
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    await update({ consentEntry: { status: 'allowed' } }, view);
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();
  });

  test('화면 녹화는 서버가 동의를 확인한 동안만 켠다 — 지난번에 통과한 것으로 먼저 연 동안에는 켜지 않는다', async () => {
    auth = signedIn({ consentEntry: { status: 'allowed', entry: null } });
    const view = await renderLayout();
    expect(syncPostHog).toHaveBeenLastCalledWith(false);

    await update({ consentEntry: { status: 'allowed', entry: {} } }, view);
    expect(syncPostHog).toHaveBeenLastCalledWith(true);

    await update({ consentEntry: { status: 'decision_required', entry: {} } }, view);
    expect(syncPostHog).toHaveBeenLastCalledWith(false);
  });

  test('재동의가 필요해도 다른 탭에서는 팝업을 미루고 요청을 붙잡지 않다가, 홈에 오면 띄우고 붙잡는다', async () => {
    mockNav.segments = ['(tabs)', 'practice'];
    mockNav.pathname = '/practice';
    auth = signedIn({ consentEntry: { status: 'decision_required' } });
    const view = await renderLayout();
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(false);
    expect(mockRouter.replace).not.toHaveBeenCalled();

    mockNav.segments = ['(tabs)'];
    mockNav.pathname = '/';
    await update({}, view);
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(true);
  });

  test('다른 화면에서 요청이 동의 때문에 막히면 홈으로 옮기지 않고 그 자리에서 띄운다', async () => {
    mockNav.segments = ['coach'];
    mockNav.pathname = '/coach';
    auth = signedIn({ consentEntry: { status: 'decision_required' } });
    const view = await renderLayout();
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();

    consentGate.close(); // lib/auth.tsx 가 403 을 받은 그 자리에서 닫는다.
    await update({ consentBlocked: true }, view);
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(true);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('막힌 요청이 판정을 다시 읽게 해도 읽는 동안 붙잡은 요청을 놓지 않는다', async () => {
    mockNav.segments = ['coach'];
    mockNav.pathname = '/coach';
    const view = await renderLayout();
    consentGate.close();
    await update({ consentBlocked: true, consentEntry: { status: 'checking' } }, view);
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(true);
  });

  test('팝업을 띄운 채 링크로 다른 화면에 가면 팝업을 접고 붙잡았던 요청을 놓아준다', async () => {
    auth = signedIn({ consentEntry: { status: 'decision_required' } });
    const view = await renderLayout();
    expect(consentGate.isClosed()).toBe(true);

    mockNav.segments = ['invite'];
    mockNav.pathname = '/invite';
    await update({}, view);
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(false);
  });

  test('팝업에서 동의를 저장하고 다시 읽는 동안 붙잡은 요청을 놓지 않는다', async () => {
    auth = signedIn({ consentEntry: { status: 'decision_required' } });
    const view = await renderLayout();
    await update({ consentEntry: { status: 'checking' } }, view);
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    expect(consentGate.isClosed()).toBe(true);
  });

  test('동의 판정을 읽는 중에는 팝업도 이동도 없다', async () => {
    auth = signedIn({ consentEntry: { status: 'checking' } });
    const view = await renderLayout();
    expect(screen.queryByText('재동의 팝업')).not.toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(SplashScreen.hideAsync).not.toHaveBeenCalled();

    await update({ consentEntry: { status: 'decision_required' } }, view);
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
  });

  test('동의 판정을 못 읽었으면 팝업을 띄우되 다른 화면에서는 옮기지 않는다', async () => {
    auth = signedIn({ consentEntry: { status: 'error' } });
    await renderLayout();
    expect(screen.getByText('재동의 팝업')).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('프로필이 비었으면 프로필 설정으로 보내고, 이미 거기면 그대로 둔다', async () => {
    auth = signedIn({ profile: { status: 'required' } });
    const view = await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/profile-name');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();

    mockNav.segments = ['profile-name'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('프로필을 읽는 중에는 스플래시를 내리지 않는다', async () => {
    auth = signedIn({ profile: { status: 'checking' } });
    const view = await renderLayout();
    expect(SplashScreen.hideAsync).not.toHaveBeenCalled();
    expect(mockRouter.replace).not.toHaveBeenCalled();

    await update({ profile: { status: 'complete' } }, view);
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('프로필을 못 읽었으면 프로필 화면에서 다시 읽게 한다', async () => {
    auth = signedIn({ profile: { status: 'error' } });
    await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/profile-name');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('모두 통과하면 로그인 화면에서 홈으로 한 번 보내고, 다시 로그인 화면에 오면 홈으로 돌린다', async () => {
    mockNav.segments = ['login'];
    const view = await renderLayout();

    expect(loadForOwner).toHaveBeenCalledWith('u1');
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
    expect(SplashScreen.hideAsync).toHaveBeenCalled();

    mockNav.segments = ['(tabs)'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();

    mockNav.segments = ['consent'];
    await update({}, view);
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
  });

  test('홈에서 시작하면 옮기지 않는다', async () => {
    await renderLayout();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('끝나지 않은 분석이 있으면 분석 화면으로 되살린다', async () => {
    loadForOwner.mockResolvedValue({ key: 'k1', record: { practice_id: 'p1' } });
    await renderLayout();

    expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { recoveryKey: 'k1', practiceId: 'p1' } });
  });

  test('이미 그 분석 화면이면 다시 보내지 않는다', async () => {
    loadForOwner.mockResolvedValue({ key: 'k1', record: { practice_id: 'p1' } });
    mockNav.pathname = '/coach';
    mockNav.params = { recoveryKey: 'k1', practiceId: 'p1' };
    await renderLayout();

    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('남은 분석을 못 읽으면 없는 것으로 보고 홈으로 간다', async () => {
    mockNav.segments = ['login'];
    loadForOwner.mockRejectedValue(new Error('storage'));
    await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
  });

  test('다른 계정으로 바뀌면 그 계정의 남은 분석을 다시 확인한다', async () => {
    mockNav.segments = ['login'];
    const view = await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');

    loadForOwner.mockResolvedValue({ key: 'k2', record: { practice_id: 'p9' } });
    mockRouter.replace.mockClear();
    await update({ user: { id: 'u2' } }, view);

    expect(loadForOwner).toHaveBeenLastCalledWith('u2');
    expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { recoveryKey: 'k2', practiceId: 'p9' } });
  });

  test('계정을 읽기 전에 사용자 정보가 없으면 기다린다', async () => {
    auth = signedIn({ user: null });
    const view = await renderLayout();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(loadForOwner).not.toHaveBeenCalled();

    await update({ user: { id: 'u1' } }, view);
    expect(loadForOwner).toHaveBeenCalledWith('u1');
  });

  test.each([
    ['결과', (settle: { resolve: (v: unknown) => void }) => settle.resolve({ key: 'k1', record: { practice_id: 'p1' } })],
    ['실패', (settle: { reject: (e: unknown) => void }) => settle.reject(new Error('late'))],
  ])('분석 확인이 끝나기 전에 로그아웃하면 늦은 %s를 버린다', async (_name, finish) => {
    const settle = {} as { resolve: (v: unknown) => void; reject: (e: unknown) => void };
    loadForOwner.mockReturnValue(
      new Promise((resolve, reject) => {
        settle.resolve = resolve;
        settle.reject = reject;
      }),
    );
    const view = await renderLayout();

    await update({ status: 'signedOut', user: null }, view);
    await act(async () => finish(settle));

    expect(mockRouter.replace).toHaveBeenCalledWith('/login');
    expect(mockRouter.replace).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/coach' }));
  });
});

describe('홈을 기다리는 로고', () => {
  beforeEach(() => {
    resetHomeReadyForTest();
  });

  test('홈으로 들어가면 홈이 첫 데이터를 받을 때까지 로고를 유지한다', async () => {
    await renderLayout();
    expect(SplashScreen.hideAsync).not.toHaveBeenCalled();
    expect(screen.getByText('진입 화면')).toBeOnTheScreen();

    await act(async () => markHomeReady());
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
    expect(screen.queryByText('진입 화면')).not.toBeOnTheScreen();
  });

  test('홈이 3초 안에 준비되지 않으면 로고를 닫는다', async () => {
    jest.useFakeTimers();
    try {
      await renderLayout();
      expect(SplashScreen.hideAsync).not.toHaveBeenCalled();
      await act(async () => {
        jest.advanceTimersByTime(3000);
      });
      expect(SplashScreen.hideAsync).toHaveBeenCalled();
    } finally {
      jest.useRealTimers();
    }
  });

  test('로그인·동의·프로필 확인이 덜 끝났으면 시간이 지나도 스플래시를 닫지 않고, 끝나면 닫는다', async () => {
    // 한때 앱 코드가 뜬 지 2초에 무조건 닫았다(#1296) — 홈 호출을 줄여(#1300) 로딩이 끝날 때 닫는 쪽으로 되돌렸다.
    jest.useFakeTimers();
    try {
      auth = signedIn({ profile: { status: 'checking' } });
      const view = await renderLayout();
      await act(async () => {
        jest.advanceTimersByTime(10_000);
      });
      expect(SplashScreen.hideAsync).not.toHaveBeenCalled();
      expect(screen.getByText('진입 화면')).toBeOnTheScreen();

      await update({ profile: { status: 'complete' } }, view);
      await act(async () => markHomeReady());
      expect(SplashScreen.hideAsync).toHaveBeenCalled();
    } finally {
      jest.useRealTimers();
    }
  });

  test('홈이 아닌 화면으로 가면 기다리지 않는다', async () => {
    mockNav.pathname = '/analyzing';
    await renderLayout();
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });

  test('로그아웃 상태면 기다리지 않는다', async () => {
    auth = signedIn({ status: 'signedOut', user: null });
    await renderLayout();
    expect(SplashScreen.hideAsync).toHaveBeenCalled();
  });
});

describe('푸시를 누르면', () => {
  test('저녁 리마인드는 홈을 연다', async () => {
    await renderLayout();
    pushListener?.({ kind: 'evening_reminder' });
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
  });

  test('안 읽은 대본 알림은 그 대본을 찾아 여는 화면으로 가고 누른 것을 남긴다(SOMA-862)', async () => {
    await renderLayout();
    const id = '12345678-1234-1234-1234-123456789abc';
    pushListener?.({ kind: 'evening_reminder', reminder_kind: 'unread_script', script_id: id, template_id: 'unread.a' });
    // 홈을 아래에 깔고 그 위에 올린다 — 뒤로가기가 앱을 닫지 않는다(11/2 폰 QA).
    expect(mockRouter.replace).toHaveBeenCalledWith('/(tabs)');
    expect(mockRouter.push).toHaveBeenCalledWith(`/reminder-open?kind=unread_script&id=${id}`);
    expect(logEvent).toHaveBeenCalledWith('reminder_open', { reminder_kind: 'unread_script', template_id: 'unread.a', target: 'resolve' });
  });

  test('챌린지 알림은 알림함을 연다', async () => {
    await renderLayout();
    pushListener?.({ kind: 'challenge_notification', group_key: 'g1' });
    expect(mockRouter.push).toHaveBeenCalledWith('/notifications');
  });

  test('모르는 알림은 무시한다', async () => {
    await renderLayout();
    pushListener?.({ kind: 'something_else' });
    pushListener?.(null);
    expect(mockRouter.push).not.toHaveBeenCalled();
    expect(mockRouter.replace).not.toHaveBeenCalled();

    pushListener?.({ kind: 'challenge_notification', notification_id: 'x1' });
    expect(mockRouter.push).toHaveBeenCalledWith('/notifications');
  });
});

// 꺼진 앱은 리스너가 붙기 전에 탭이 지나가므로 시작할 때 조회한 탭을 켜진 앱과 같은 화면으로 연다(SOMA-974).
describe('꺼진 앱을 푸시로 열면', () => {
  const SCRIPT_ID = '12345678-1234-1234-1234-123456789abc';
  const PRACTICE_ID = '12345678-1234-1234-1234-123456789abd';
  const SPLIT = { kind: 'script_split_complete', script_id: SCRIPT_ID };
  const HOMEWORK = { kind: 'evening_reminder', reminder_kind: 'homework', practice_id: PRACTICE_ID, template_id: 'hw.a' };

  test('대본 나누기 완료 푸시는 그 대본의 목소리 정하기로 간다', async () => {
    (takeColdStartPushTap as jest.Mock).mockResolvedValue(SPLIT);
    await renderLayout();
    expect(takeColdStartPushTap).toHaveBeenCalledTimes(1);
    expect(mockRouter.replace.mock.calls).toEqual([['/(tabs)']]);
    expect(mockRouter.push.mock.calls).toEqual([[`/reminder-open?kind=script_ready&id=${SCRIPT_ID}`]]);
  });

  test('연습 알림 푸시는 그 숙제를 찾아 여는 화면으로 가고 누른 것을 남긴다', async () => {
    (takeColdStartPushTap as jest.Mock).mockResolvedValue(HOMEWORK);
    await renderLayout();
    expect(mockRouter.push).toHaveBeenCalledWith(`/reminder-open?kind=homework&id=${PRACTICE_ID}`);
    expect(logEvent).toHaveBeenCalledWith('reminder_open', { reminder_kind: 'homework', template_id: 'hw.a', target: 'resolve' });
  });

  test('로그인 전이면 들고 있다가 로그인과 게이트를 지난 뒤 그 화면을 연다', async () => {
    (takeColdStartPushTap as jest.Mock).mockResolvedValue(SPLIT);
    auth = signedIn({ status: 'signedOut', user: null });
    const view = await renderLayout();
    expect(mockRouter.replace).toHaveBeenCalledWith('/login');
    expect(mockRouter.push).not.toHaveBeenCalledWith(expect.stringContaining('/reminder-open'));

    mockNav.segments = ['login'];
    mockRouter.replace.mockClear();
    await update({ status: 'signedIn', user: { id: 'u1' }, profile: { status: 'checking' } }, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();

    await update({ profile: { status: 'complete' } }, view);
    expect(mockRouter.replace.mock.calls).toEqual([['/(tabs)'], ['/(tabs)']]);
    expect(mockRouter.push.mock.calls).toEqual([[`/reminder-open?kind=script_ready&id=${SCRIPT_ID}`]]);

    mockNav.segments = ['reminder-open'];
    mockRouter.replace.mockClear();
    await update({}, view);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('끝나지 않은 분석을 되살려도 누른 푸시의 화면이 마지막에 열린다', async () => {
    (takeColdStartPushTap as jest.Mock).mockResolvedValue(HOMEWORK);
    loadForOwner.mockResolvedValue({ key: 'k1', record: { practice_id: 'p1' } });
    await renderLayout();
    expect(mockRouter.replace).toHaveBeenLastCalledWith('/(tabs)');
    expect(mockRouter.push).toHaveBeenLastCalledWith(`/reminder-open?kind=homework&id=${PRACTICE_ID}`);
  });

  test('이전 계정의 분석이 뒤늦게 도착해도 새 계정에서 누른 푸시를 바로 연다', async () => {
    let finishOld!: (pending: unknown) => void;
    loadForOwner.mockReturnValueOnce(new Promise((resolve) => { finishOld = resolve; }));
    const view = await renderLayout();
    await update({ user: { id: 'u2' } }, view);
    expect(loadForOwner.mock.calls).toEqual([['u1'], ['u2']]);

    await act(async () => finishOld({ key: 'old', record: { practice_id: 'p1' } }));
    await act(async () => pushListener?.(SPLIT));
    expect(mockRouter.replace.mock.calls).toEqual([['/(tabs)']]);
    expect(mockRouter.push.mock.calls).toEqual([[`/reminder-open?kind=script_ready&id=${SCRIPT_ID}`]]);
  });

  test('켜진 앱의 탭도 게이트가 끝나기 전이면 기다렸다가 연다', async () => {
    auth = signedIn({ profile: { status: 'checking' } });
    const view = await renderLayout();
    pushListener?.(SPLIT);
    expect(mockRouter.replace).not.toHaveBeenCalled();

    await update({ profile: { status: 'complete' } }, view);
    expect(mockRouter.push).toHaveBeenCalledWith(`/reminder-open?kind=script_ready&id=${SCRIPT_ID}`);
  });

  test('푸시 없이 열면 아무 화면도 옮기지 않는다', async () => {
    await renderLayout();
    expect(takeColdStartPushTap).toHaveBeenCalledTimes(1);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });
});

// SDK 경계만 대체하고 실제 사전 안내·저장소·Modal 연결을 함께 검증한다.
describe('추적 허용 전 안내', () => {
  beforeEach(async () => {
    await AsyncStorage.clear();
    jest.replaceProperty(Platform, 'OS', 'ios');
    (getTrackingPermissionsAsync as jest.Mock).mockResolvedValue({ status: 'undetermined' });
    (requestTrackingPermissionsAsync as jest.Mock).mockResolvedValue({ status: 'denied' });
    (initMetaSdk as jest.Mock).mockImplementation(async (beforeRequest: () => Promise<void>) => {
      await beforeRequest();
      await requestTrackingPermissionsAsync();
    });
  });

  afterEach(() => {
    (initMetaSdk as jest.Mock).mockReset();
  });

  test('iOS 미결정이면 설명 화면 없이 바로 시스템 추적 팝업만 요청한다(pen S1.2)', async () => {
    await renderLayout();
    expect(screen.queryByText('Acttub를 어떻게 찾아오셨나요?')).not.toBeOnTheScreen();
    expect(getTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
    expect(requestTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
  });

  test('Android에서는 안내와 상태 조회 없이 기존 요청을 이어 간다', async () => {
    jest.replaceProperty(Platform, 'OS', 'android');
    await renderLayout();
    expect(screen.queryByText('Acttub를 어떻게 찾아오셨나요?')).not.toBeOnTheScreen();
    expect(getTrackingPermissionsAsync).not.toHaveBeenCalled();
    expect(requestTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
    expect(AsyncStorage.setItem).not.toHaveBeenCalled();
  });

  test('iOS에서 이미 안내를 본 기기면 다시 띄우지 않고 요청한다', async () => {
    await AsyncStorage.setItem(TRACKING_INTRO_KEY, '1');
    await renderLayout();
    expect(getTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('Acttub를 어떻게 찾아오셨나요?')).not.toBeOnTheScreen();
    expect(requestTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
  });

  test.each(['granted', 'denied'])('iOS 권한이 %s이면 안내를 건너뛴다', async (status) => {
    (getTrackingPermissionsAsync as jest.Mock).mockResolvedValue({ status });
    await renderLayout();
    expect(screen.queryByText('Acttub를 어떻게 찾아오셨나요?')).not.toBeOnTheScreen();
    expect(requestTrackingPermissionsAsync).toHaveBeenCalledTimes(1);
    expect(AsyncStorage.setItem).not.toHaveBeenCalled();
  });
});
