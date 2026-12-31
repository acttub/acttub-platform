import { readdirSync } from 'node:fs';
import { join } from 'node:path';

import { act, fireEvent, render, screen, within } from '@testing-library/react-native';

import TabLayout from '@/app/(tabs)/_layout';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { languagePreference, saveLanguagePreference } from '@/lib/i18n';
import { resetLastReads } from '@/lib/last-reads';
import { setFirstTimeState, setFirstUserInProgress } from '@/lib/practice/first-time';

const mockRouter = { push: jest.fn() };

// 탭 내비게이터 대신, 받은 화면 설정대로 탭을 그리고 누르면 그 탭이 활성이 되는 최소 탭바.
// 누르면 screenListeners 의 tabPress 를 부른다(react-navigation 과 같은 순서). 첫 탭(앱을 열면 보이는 탭)이 처음 활성이다.
// React·react-native 는 그릴 때 읽는다 — 안드로이드 시험이 따로 읽은 모듈 묶음에서도 같은 React 를 쓰게 한다.
jest.mock('expo-router', () => {
  function Tabs({
    screenOptions,
    screenListeners,
    children,
  }: {
    screenOptions: Record<string, any>;
    screenListeners?: (props: { route: { name: string } }) => Record<string, () => void>;
    children: unknown;
  }) {
    const { Children, useState } = require('react');
    const { Text, View } = require('react-native');
    const screens = (Children.toArray(children) as { props: { name: string; options: Record<string, any> } }[])
      .map((child) => child.props);
    const [focused, setFocused] = useState(screens[0].name);
    const barStyle = screenOptions.tabBarStyle;
    return (
      <View>
        <Text>{`탭바 ${barStyle?.display === 'none' ? '숨김' : '보임'}`}</Text>
        <Text>{`처음 탭 ${screens[0].name}`}</Text>
        {screens.map(({ name, options }) => {
          // 진짜 Tabs 는 숨긴 탭을 열면 첫 탭으로 되돌린다. 탭 폴더의 화면은 모두 보여야 한다.
          if (options.href === null) return <Text key={name}>{`숨긴 탭 ${name}`}</Text>;
          const on = focused === name;
          const Icon = options.tabBarIcon;
          const Button = options.tabBarButton;
          const listeners = screenListeners?.({ route: { name } }) ?? {};
          return (
            <Button
              key={name}
              accessibilityRole="tab"
              accessibilityLabel={options.tabBarAccessibilityLabel}
              accessibilityState={{ selected: on }}
              onPress={() => {
                listeners.tabPress?.();
                setFocused(name);
              }}>
              <Icon focused={on} color={on ? screenOptions.tabBarActiveTintColor : screenOptions.tabBarInactiveTintColor} />
            </Button>
          );
        })}
      </View>
    );
  }
  Tabs.Screen = () => null;
  return { Tabs, useRouter: () => mockRouter, usePathname: () => '/' };
});
// 진동 버튼 대신 받은 속성을 그대로 넘기는 버튼 — 탭마다 붙인 이름(ph-label)을 볼 수 있게.
jest.mock('@/components/haptic-tab', () => ({
  HapticTab: (props: Record<string, unknown>) => {
    const { Pressable } = require('react-native');
    return <Pressable {...props} />;
  },
}));
jest.mock('@expo/vector-icons/Ionicons', () => ({ name }: { name: string }) => {
  const { Text } = require('react-native');
  return <Text>{`아이콘 ${name}`}</Text>;
});
jest.mock('@expo/vector-icons/Feather', () => ({ name }: { name: string }) => {
  const { Text } = require('react-native');
  return <Text>{`아이콘 ${name}`}</Text>;
});
jest.mock('expo-secure-store', () => ({ getItem: () => null, setItemAsync: jest.fn(), deleteItemAsync: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { unreadNotificationCount: jest.fn() } }));
// 몇 초 뒤 다른 탭을 미리 데우는 실제 타이머다. 맥이 바빠 테스트가 길어지면 도중에 돈다. 데우는 순서는 tests/tab-warmup.test.mjs 가 본다.
jest.mock('@/hooks/use-warm-tabs', () => ({ useWarmTabs: () => new Set() }));
jest.mock('@/lib/notifications', () => ({ onPushReceived: () => () => undefined }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

const unreadCount = api.unreadNotificationCount as jest.Mock;
const TAB_NAMES = ['홈', '연습', '챌린지', '커뮤니티', '프로필'];

beforeEach(() => {
  jest.clearAllMocks();
  resetLastReads();
  unreadCount.mockResolvedValue({ count: 0 });
});

test('하단 바는 홈·연습·챌린지·커뮤니티·프로필 순서이다', async () => {
  await render(<TabLayout />);

  expect(screen.getAllByRole('tab').map((tab) => tab.props.accessibilityLabel)).toEqual(TAB_NAMES);
  expect(screen.queryByRole('tab', { name: '리딩' })).not.toBeOnTheScreen();
  expect(screen.queryByRole('tab', { name: '코칭' })).not.toBeOnTheScreen();
});

test('탭 폴더에는 탭바에 보이는 화면만 둔다 — 숨긴 탭은 열어도 라우터가 홈으로 되돌린다', async () => {
  await render(<TabLayout />);

  const files = readdirSync(join(__dirname, '../../app/(tabs)')).filter((file) => file !== '_layout.tsx');
  expect(screen.queryByText(/^숨긴 탭/)).not.toBeOnTheScreen();
  expect(screen.getAllByRole('tab')).toHaveLength(files.length);
});

test('영어에서도 챌린지를 포함한 같은 다섯 탭을 같은 순서로 연다', async () => {
  const before = languagePreference();
  try {
    await saveLanguagePreference('en');
    await render(<TabLayout />);
    expect(screen.getAllByRole('tab').map((tab) => tab.props.accessibilityLabel)).toEqual([
      'Home', 'Practice', 'Challenge', 'Community', 'Profile',
    ]);
    const challenge = screen.getByRole('tab', { name: 'Challenge' });
    expect(challenge.props['ph-label']).toBe('tab_challenge');
    await fireEvent.press(challenge);
    expect(logEvent).toHaveBeenCalledWith('tab_select', { tab: 'challenges' });
  } finally {
    await saveLanguagePreference(before);
  }
});

test('앱을 열면 홈(index)이 첫 탭으로 열린다 — 마지막 탭 되살리기는 없다', async () => {
  await render(<TabLayout />);

  expect(screen.getByText('처음 탭 index')).toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '홈', selected: true })).toBeOnTheScreen();
  expect(logEvent).not.toHaveBeenCalledWith('app_open_tab', expect.anything());
});

test('아이콘만 있는 탭마다 읽어 줄 이름과 누름 기록 이름을 단다 — 챌린지는 예전 이름(tab_challenge) 그대로', async () => {
  await render(<TabLayout />);

  expect(screen.getAllByRole('tab').map((tab) => tab.props['ph-label'])).toEqual([
    'tab_home',
    'tab_practice',
    'tab_challenge',
    'tab_community',
    'tab_profile',
  ]);
});

test('탭을 누르면 tab_select { tab } 을 새 탭 이름(home|practice|challenges|community|profile)으로 남긴다', async () => {
  await render(<TabLayout />);

  const pressed: string[] = [];
  for (const name of ['연습', '챌린지', '커뮤니티', '프로필', '홈']) {
    await fireEvent.press(screen.getByRole('tab', { name }));
    pressed.push((logEvent as jest.Mock).mock.lastCall[1].tab);
  }
  expect(pressed).toEqual(['practice', 'challenges', 'community', 'profile', 'home']);
  expect(logEvent).toHaveBeenCalledTimes(5);
  for (const call of (logEvent as jest.Mock).mock.calls) expect(call[0]).toBe('tab_select');
});

test('iOS 는 활성·비활성 모두 윤곽 아이콘이고 탭 이름 글자는 어느 탭에도 쓰지 않는다(SOMA-838)', async () => {
  await render(<TabLayout />);

  // 연습 탭은 책 아이콘 대신 슬레이트 그림이다(SOMA-1188 1-4).
  expect(screen.queryByText('아이콘 book-outline')).not.toBeOnTheScreen();
  expect(screen.getByText('아이콘 users')).toBeOnTheScreen();
  expect(screen.getByText('아이콘 trophy-outline')).toBeOnTheScreen();
  for (const name of TAB_NAMES) expect(screen.queryByText(name)).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('tab', { name: '연습' }));
  for (const name of TAB_NAMES) expect(screen.queryByText(name)).not.toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '연습', selected: true })).toBeOnTheScreen();
  expect(screen.getByRole('tab', { name: '홈', selected: false })).toBeOnTheScreen();
});

test('첫 홈·첫 연습 중(첫 사용자)에는 하단바를 숨기고, 첫 연습을 마치거나 둘러보기를 고르면 다시 보인다(SOMA-1292)', async () => {
  await render(<TabLayout />);
  // 아직 모르면 숨기지 않는다 — 기존 사용자의 하단바가 깜빡이지 않게.
  expect(screen.getByText('탭바 보임')).toBeOnTheScreen();
  await act(async () => setFirstTimeState('first'));
  expect(screen.getByText('탭바 숨김')).toBeOnTheScreen();
  await act(async () => setFirstTimeState('practiced'));
  expect(screen.getByText('탭바 보임')).toBeOnTheScreen();
  await act(async () => setFirstTimeState('unknown'));
});

test('첫 사용자라도 진행 중인 연습(나누는 중 대본·노트 전 코칭)이 있으면 하단바를 보인다 — 연습 탭으로 돌아갈 길(PR #1780 리뷰)', async () => {
  await render(<TabLayout />);
  // 아무것도 진행 중이 아닌 첫 사용자 — 숨긴다.
  await act(async () => setFirstTimeState('first'));
  expect(screen.getByText('탭바 숨김')).toBeOnTheScreen();
  // 대본을 나누는 중에 나왔거나, 코칭을 노트 전에 나왔다 — 보인다.
  await act(async () => setFirstUserInProgress(true));
  expect(screen.getByText('탭바 보임')).toBeOnTheScreen();
  await act(async () => setFirstUserInProgress(false));
  expect(screen.getByText('탭바 숨김')).toBeOnTheScreen();
  await act(async () => setFirstTimeState('unknown'));
});

test('읽지 않은 알림 묶음이 있으면 커뮤니티 탭에 그 수를 단다', async () => {
  unreadCount.mockResolvedValue({ count: 120 });

  await render(<TabLayout />);

  expect(await within(screen.getByRole('tab', { name: '커뮤니티' })).findByText('99+')).toBeOnTheScreen();
});

test('읽지 않은 알림이 없거나 못 읽으면 배지를 달지 않는다', async () => {
  unreadCount.mockRejectedValue(new Error('down'));

  await render(<TabLayout />);
  await act(async () => undefined);

  expect(unreadCount).toHaveBeenCalledTimes(1);
  expect(screen.queryByText(/^\d+\+?$/)).not.toBeOnTheScreen();
});

test('안드로이드는 아이콘 아래에 탭 이름을 두고, 고른 탭 이름만 blue-deep 이다', async () => {
  // 플랫폼은 모듈을 읽을 때 정해지므로, 안드로이드로 바꾼 별도 모듈 묶음에서 레이아웃과 렌더러를 함께 읽는다.
  // 설정 파일의 안전 영역 목은 바깥 묶음의 React 로 컨텍스트를 읽어서, 이 시험 동안 고정 여백을 돌려주게 한다.
  const safeArea = jest.requireMock('react-native-safe-area-context') as { useSafeAreaInsets: jest.Mock };
  const insetsFromContext = safeArea.useSafeAreaInsets.getMockImplementation();
  safeArea.useSafeAreaInsets.mockImplementation(() => ({ top: 0, bottom: 24, left: 0, right: 0 }));
  try {
    await jest.isolateModulesAsync(async () => {
      require('react-native').Platform.OS = 'android';
      const AndroidLayout: typeof TabLayout = require('@/app/(tabs)/_layout').default;
      const rtl: typeof import('@testing-library/react-native/pure') = require('@testing-library/react-native/pure');

      const view = await rtl.render(<AndroidLayout />);

      // 화면 매처는 바깥 묶음의 screen 을 보므로 이 묶음의 질의 결과를 직접 본다.
      const { StyleSheet } = require('react-native');
      const colorOf = (name: string) => StyleSheet.flatten(view.getByText(name).props.style).color;
      for (const name of TAB_NAMES) expect(view.getByText(name)).toBeTruthy();

      await rtl.fireEvent.press(view.getByRole('tab', { name: '연습' }));

      expect([colorOf('연습'), colorOf('홈')]).toEqual(['#3268D8', '#6B7684']);
      expect(view.getAllByRole('tab').map((tab) => tab.props.accessibilityLabel)).toEqual(TAB_NAMES);
      await view.unmount();
    });
  } finally {
    safeArea.useSafeAreaInsets.mockImplementation(insetsFromContext);
  }
});
