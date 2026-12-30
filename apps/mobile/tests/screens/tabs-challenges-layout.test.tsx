import { afterEach, beforeEach, describe, expect, jest, test } from '@jest/globals';
import { fireEvent, render, screen } from '@testing-library/react-native';
import * as ReactNative from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import ChallengesScreen from '@/app/(tabs)/challenges';
import { FLOATING_ADD_HEIGHT } from '@/components/ui/floating-add';
import { api } from '@/lib/api';
import { markFirstChallengeFinished } from '@/lib/challenge/intro-state';
import { challengeCard, RUNNING_ENDS_AT } from '../helpers/challenge-card';

const mockRouter = { push: jest.fn(), navigate: jest.fn() };
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => ({}),
    useFocusEffect: (effect: () => void) => useEffect(effect, [effect]),
  };
});
jest.mock('@/lib/notifications', () => ({ onPushReceived: () => () => undefined }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    listChallenges: jest.fn(),
    listChallengeEntries: jest.fn(),
    listMyChallengeEntries: jest.fn(),
    unreadNotificationCount: jest.fn(),
  },
}));
jest.mock('expo-video', () => ({ useVideoPlayer: () => ({}), VideoView: () => null }));
jest.mock('react-native/Libraries/Utilities/useWindowDimensions', () => ({ __esModule: true, default: jest.fn() }));

const actors = Array.from({ length: 20 }, (_, index) => challengeCard({
  id: `actor-${index}`,
  line: `배우의 대사 ${index}`,
  origin: 'member',
  ends_at: RUNNING_ENDS_AT,
}));

beforeEach(async () => {
  jest.clearAllMocks();
  await markFirstChallengeFinished();
  jest.mocked(api.listChallenges).mockResolvedValue({ featured: null, challenges: actors, next_cursor: null });
  jest.mocked(api.listMyChallengeEntries).mockResolvedValue({ counts: { all: 0, public: 0, private: 0, under_review: 0 }, entries: [], next_cursor: null });
  jest.mocked(api.unreadNotificationCount).mockResolvedValue({ count: 0 });
});

afterEach(() => {
  jest.restoreAllMocks();
});

async function renderAt(width: number, height: number, bottom: number) {
  jest.mocked(ReactNative.useWindowDimensions).mockReturnValue({ width, height, scale: 2, fontScale: 1 });
  await render(
    <SafeAreaProvider initialMetrics={{ frame: { x: 0, y: 0, width, height }, insets: { top: 20, left: 0, right: 0, bottom } }}>
      <ChallengesScreen />
    </SafeAreaProvider>,
  );
  await screen.findByText('“배우의 대사 0”');
  const list = screen.getByTestId('challenges-list');
  return {
    list,
    listStyle: ReactNative.StyleSheet.flatten(list.props.style),
    contentStyle: ReactNative.StyleSheet.flatten(list.props.contentContainerStyle),
    buttonStyle: ReactNative.StyleSheet.flatten(screen.getByRole('button', { name: '대사 등록' }).parent?.props.style),
  };
}

describe('SOMA-1208 대사 등록 버튼과 챌린지 목록', () => {
  test.each([0, 34])('375×667에서 안전 영역 %i일 때 목록이 버튼 위에서 끝나고 마지막 카드를 누를 수 있다', async (safeBottom) => {
    const { list, listStyle, contentStyle, buttonStyle } = await renderAt(375, 667, safeBottom);
    const buttonTop = 667 - buttonStyle.bottom - FLOATING_ADD_HEIGHT;
    const listBottom = 667 - listStyle.marginBottom;
    // 내용의 끝 여백만으로는 중간 카드의 겹침을 막지 못한다. 스크롤 뷰 자체가 버튼 위에서 끝나야 한다.
    expect(listBottom).toBeLessThan(buttonTop);
    expect(contentStyle.paddingBottom).toBeGreaterThan(0);

    // 테스트 렌더러는 네이티브 배치를 계산하지 않으므로 스크롤 끝 이벤트와 카드의 실제 이동 동작을 검증한다.
    const viewportHeight = listBottom - 20 - 72 - 1;
    const contentHeight = 3000;
    await fireEvent.scroll(list, {
      nativeEvent: {
        contentOffset: { x: 0, y: contentHeight - viewportHeight },
        contentSize: { width: 375, height: contentHeight },
        layoutMeasurement: { width: 375, height: viewportHeight },
      },
    });
    await fireEvent.press(screen.getByText('“배우의 대사 19”'));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/challenge-detail', params: { id: 'actor-19' } });
    await fireEvent.press(screen.getByRole('button', { name: '대사 등록' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/line-new');
  });

  test.each([[375, 812, 34], [390, 844, 34], [430, 932, 34], [667, 375, 0]])('%i×%i에서는 기존 목록 여백과 버튼 위치를 유지한다', async (width, height, safeBottom) => {
    const { listStyle, contentStyle, buttonStyle } = await renderAt(width, height, safeBottom);
    expect(listStyle.marginBottom).toBe(0);
    expect(contentStyle.paddingBottom).toBe(buttonStyle.bottom + FLOATING_ADD_HEIGHT + 24);
  });

  test('SE에서도 대사 등록 버튼이 없는 지난 챌린지는 기존 스크롤 영역을 쓴다', async () => {
    await renderAt(375, 667, 0);
    await fireEvent.press(screen.getByRole('link', { name: '지난 챌린지' }));
    const list = screen.getByTestId('challenges-list');
    expect(ReactNative.StyleSheet.flatten(list.props.style).marginBottom).toBe(0);
    expect(screen.queryByRole('button', { name: '대사 등록' })).toBeNull();
  });
});
