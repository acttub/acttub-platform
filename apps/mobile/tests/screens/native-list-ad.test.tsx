import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react-native';

import { AuditionBoard } from '@/components/audition-board';
import ChallengesScreen from '@/app/(tabs)/challenges';
import { CommunityBoard } from '@/components/community/community-board';
import { TEST_NATIVE_UNIT } from '@/lib/ads';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { readAuditionMarks } from '@/lib/audition-marks';
import type { AuditionPosting } from '@/lib/auditions';
import { markFirstChallengeFinished } from '@/lib/challenge/intro-state';
import type { ChallengeCard } from '@/lib/challenge/types';
import type { CommunityPost } from '@/lib/community';
import { setFirstTimeState } from '@/lib/practice/first-time';

// 목록 사이 네이티브 광고(11/29) — 게시판·배우들이 연 챌린지·오디션 목록에 8개마다 하나, Pro·첫 사용자·실패면 자리 없음.

type MockNativeAd = {
  headline: string;
  body: string;
  callToAction: string;
  advertiser: string | null;
  icon: { url: string } | null;
  mediaContent: unknown;
  destroy: jest.Mock;
  listeners: Map<string, () => void>;
  addAdEventListener: (type: string, listener: () => void) => { remove: () => void };
};
let mockNativeBehavior: 'load' | 'fail' = 'load';
let mockNativeAds: MockNativeAd[] = [];
const mockCreate = jest.fn();

let mockSeen = true;
jest.mock('@/hooks/use-seen-once', () => ({ useSeenOnce: () => mockSeen }));
jest.mock('react-native-google-mobile-ads', () => {
  const { View } = require('react-native');
  return {
    __esModule: true,
    default: () => ({ setRequestConfiguration: async () => undefined, initialize: async () => undefined }),
    NativeAd: {
      createForAdRequest: async (unit: string, options: unknown) => {
        mockCreate(unit, options);
        if (mockNativeBehavior === 'fail') throw new Error('no fill');
        const ad: MockNativeAd = {
          headline: '광고 제목',
          body: '광고 본문 한 줄',
          callToAction: '설치',
          advertiser: '광고주',
          icon: { url: 'https://ads/icon.png' },
          mediaContent: null,
          destroy: jest.fn(),
          listeners: new Map(),
          addAdEventListener: (type, listener) => {
            ad.listeners.set(type, listener);
            return { remove: () => ad.listeners.delete(type) };
          },
        };
        mockNativeAds.push(ad);
        return ad;
      },
    },
    NativeAdView: ({ children, nativeAd: _ad, ...rest }: { children: unknown; nativeAd: unknown }) => <View {...rest}>{children}</View>,
    NativeAsset: ({ children }: { children: unknown }) => children,
    NativeMediaView: () => <View testID="native-media" />,
    NativeAssetType: { HEADLINE: 'headline', BODY: 'body', CALL_TO_ACTION: 'callToAction', ADVERTISER: 'advertiser', ICON: 'icon' },
    NativeAdEventType: { CLICKED: 'clicked' },
  };
});

const mockRouter = { push: jest.fn(), replace: jest.fn(), navigate: jest.fn(), back: jest.fn() };
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => ({}),
    useFocusEffect: (effect: () => void) => useEffect(effect, [effect]),
  };
});
jest.mock('@react-native-async-storage/async-storage', () => ({
  __esModule: true,
  default: require('@react-native-async-storage/async-storage/jest/async-storage-mock'),
}));
jest.mock('@/lib/notifications', () => ({ onPushReceived: () => () => undefined }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    billingMe: jest.fn(),
    communityCategories: jest.fn(),
    communityPosts: jest.fn(),
    auditions: jest.fn(),
    listChallenges: jest.fn(),
    listChallengeEntries: jest.fn(),
    unreadNotificationCount: jest.fn(),
    listMyChallengeEntries: jest.fn(),
    listPracticeGroups: jest.fn(),
  },
}));
jest.mock('@/lib/audition-marks', () => ({ readAuditionMarks: jest.fn(), writeAuditionMarks: jest.fn() }));
jest.mock('expo-video', () => ({
  useVideoPlayer: () => ({ play: () => undefined }),
  createVideoPlayer: () => ({ muted: false, status: 'readyToPlay', generateThumbnailsAsync: async () => [], release: () => undefined, addListener: () => ({ remove: () => undefined }) }),
  VideoView: () => null,
}));

const billingMe = api.billingMe as jest.Mock;
const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name).map(([, p]) => p);

/** 화면의 글자를 그려진 순서대로. */
function textsInOrder(): string[] {
  const walk = (node: unknown): string[] => {
    if (node == null) return [];
    if (typeof node === 'string') return [node];
    if (Array.isArray(node)) return node.flatMap(walk);
    return walk((node as { children?: unknown }).children ?? []);
  };
  return walk(screen.toJSON());
}

const post = (i: number): CommunityPost => ({
  id: `p${i}`,
  category_slug: 'free',
  category_name: '자유',
  title: `글 ${i}`,
  body: '본문',
  like_count: 0,
  comment_count: 0,
  liked_by_me: false,
  view_count: 0,
  anonymous: false,
  status: 'visible',
  images: [],
  author: { id: null, nickname: null, alias: null },
  author_name: '하늘',
  is_mine: false,
  mine: false,
  created_at: new Date().toISOString(),
  updated_at: new Date().toISOString(),
});
const posts = (n: number) => Array.from({ length: n }, (_, i) => post(i + 1));
const renderBoard = () => render(<CommunityBoard bottomSpace={0} onWrite={jest.fn()} />);

beforeAll(async () => {
  const native = jest.requireActual('@/lib/ads-native') as typeof import('@/lib/ads-native');
  await native.initAdMob();
});

beforeEach(() => {
  jest.clearAllMocks();
  mockNativeAds = [];
  mockNativeBehavior = 'load';
  mockSeen = true;
  setFirstTimeState('practiced');
  billingMe.mockResolvedValue({ pro: false });
  (api.communityCategories as jest.Mock).mockResolvedValue({ categories: [] });
});

describe('게시판 글 목록', () => {
  test('무료면 8번째 글 뒤에 광고 하나 — 「광고」 표시·광고주·제목·본문·행동 버튼, 테스트 단위·비맞춤으로 요청한다', async () => {
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    const view = await renderBoard();
    expect(await screen.findByText('광고 제목')).toBeOnTheScreen();

    const ad = screen.getByTestId('native-list-ad');
    for (const text of ['광고', '광고주', '광고 본문 한 줄', '설치']) expect(within(ad).getByText(text)).toBeOnTheScreen();
    const order = textsInOrder();
    expect(order.indexOf('글 8')).toBeLessThan(order.indexOf('광고 제목'));
    expect(order.indexOf('광고 제목')).toBeLessThan(order.indexOf('글 9'));
    expect(screen.getAllByTestId('native-list-ad')).toHaveLength(1);
    expect(mockCreate).toHaveBeenCalledTimes(1);
    expect(mockCreate).toHaveBeenCalledWith(TEST_NATIVE_UNIT.ios, { requestNonPersonalizedAdsOnly: true });
    expect(logged('ad_native_loaded')).toEqual([{ slot: 'community_list_native' }]);

    mockNativeAds[0].listeners.get('clicked')?.();
    expect(logged('ad_native_click')).toEqual([{ slot: 'community_list_native' }]);

    await view.unmount();
    expect(mockNativeAds[0].destroy).toHaveBeenCalledTimes(1);
  });

  test('보이지 않게 미리 만든 탭에서는 구독 상태도 광고도 묻지 않다가, 보이면 부른다', async () => {
    mockSeen = false;
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    const view = await renderBoard();
    await screen.findByText('글 9');
    await act(async () => undefined);
    expect(billingMe).not.toHaveBeenCalled();
    expect(mockCreate).not.toHaveBeenCalled();

    mockSeen = true;
    await view.rerender(<CommunityBoard bottomSpace={0} onWrite={() => undefined} />);
    expect(await screen.findByTestId('native-list-ad')).toBeOnTheScreen();
  });

  test('글이 8개보다 적으면 광고를 부르지 않는다', async () => {
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(7), next_cursor: null });
    await renderBoard();
    await screen.findByText('글 7');
    await act(async () => undefined);
    expect(screen.queryByTestId('native-list-ad')).toBeNull();
    expect(mockCreate).not.toHaveBeenCalled();
  });

  test('Pro 면 광고를 부르지 않고 자리도 없다', async () => {
    billingMe.mockResolvedValue({ pro: true });
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    await renderBoard();
    await screen.findByText('글 9');
    await waitFor(() => expect(billingMe).toHaveBeenCalled());
    await act(async () => undefined);
    expect(screen.queryByTestId('native-list-ad')).toBeNull();
    expect(mockCreate).not.toHaveBeenCalled();
  });

  test('구독 상태를 못 받으면 광고를 두지 않고, 결제 기능이 닫혀 있으면(404) 무료로 본다', async () => {
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    billingMe.mockRejectedValue(new Error('network'));
    const first = await renderBoard();
    await screen.findByText('글 9');
    await act(async () => undefined);
    expect(mockCreate).not.toHaveBeenCalled();
    await first.unmount();

    billingMe.mockRejectedValue(new ApiError(404, 'closed', 'billing_unavailable'));
    await renderBoard();
    expect(await screen.findByText('광고 제목')).toBeOnTheScreen();
  });

  test('첫 사용자면 구독 상태도 묻지 않고 광고를 두지 않는다', async () => {
    setFirstTimeState('first');
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    await renderBoard();
    await screen.findByText('글 9');
    await act(async () => undefined);
    expect(billingMe).not.toHaveBeenCalled();
    expect(mockCreate).not.toHaveBeenCalled();
  });

  test('못 불러오면 빈 칸 없이 글만 이어지고 실패를 남긴다', async () => {
    mockNativeBehavior = 'fail';
    (api.communityPosts as jest.Mock).mockResolvedValue({ posts: posts(9), next_cursor: null });
    await renderBoard();
    await screen.findByText('글 9');
    await waitFor(() => expect(logged('ad_native_failed')).toEqual([{ slot: 'community_list_native' }]));
    expect(screen.queryByTestId('native-list-ad')).toBeNull();
  });
});

describe('오디션 목록', () => {
  const kstDay = (n: number) => new Date(Date.now() + 9 * 3_600_000 + n * 86_400_000).toISOString().slice(0, 10);
  const posting = (i: number): AuditionPosting => ({
    id: `a${i}`,
    title: `공고 ${i}`,
    category: 'film',
    source: 'filmo',
    source_name: '필모',
    pay_text: null,
    // 마감 구역(이번 주·여유 있음)을 넘어 전체 순서로 센다
    apply_end: kstDay(i * 2),
    posted_on: null,
    source_url: `https://src/a${i}`,
  });

  test('마감 구역을 넘어 카드 전체 순서로 8번째 카드 뒤에 하나, 카드와 같은 모양', async () => {
    (readAuditionMarks as jest.Mock).mockResolvedValue(new Set());
    (api.auditions as jest.Mock).mockResolvedValue({
      items: Array.from({ length: 9 }, (_, i) => posting(i + 1)),
      collected_at: new Date().toISOString(),
    });
    await render(<AuditionBoard bottomSpace={0} />);
    await screen.findByText('공고 1');
    // SectionList 는 처음에 열 줄만 그린다 — 화면을 크게 재고 내려 아래 카드까지 그리게 한다.
    const list = screen.container.queryAll(
      (node) => node.type === 'RCTScrollView' && within(node).queryByText('공고 1') !== null,
    )[0];
    await fireEvent(list, 'layout', { nativeEvent: { layout: { x: 0, y: 0, width: 400, height: 3000 } } });
    await fireEvent(list, 'contentSizeChange', 400, 3000);
    await fireEvent.scroll(list, {
      nativeEvent: { contentOffset: { x: 0, y: 200 }, contentSize: { width: 400, height: 3000 }, layoutMeasurement: { width: 400, height: 3000 } },
    });
    expect(await screen.findByText('광고 제목')).toBeOnTheScreen();
    const order = textsInOrder();
    expect(order.indexOf('공고 8')).toBeLessThan(order.indexOf('광고 제목'));
    expect(order.indexOf('광고 제목')).toBeLessThan(order.indexOf('공고 9'));
    expect(logged('ad_native_loaded')).toEqual([{ slot: 'auditions_list_native' }]);
  });
});

describe('배우들이 연 챌린지', () => {
  const inDays = (n: number) => new Date(Date.now() + n * 86_400_000).toISOString();
  const card = (over: Partial<ChallengeCard>): ChallengeCard => ({
    id: 'c1',
    line: '대사',
    work: '작품',
    character: null,
    scene_note: null,
    origin: 'member',
    host_name: '윤서',
    is_host: false,
    starts_at: '2026-10-01T00:00:00Z',
    ends_at: inDays(3),
    featured_on: null,
    moderation: 'visible',
    entry_count: 1,
    like_sum: 0,
    participants: [],
    more_count: 0,
    ranking_state: null,
    ...over,
  });

  test('배우 구역 카드 8개 뒤에 하나', async () => {
    await markFirstChallengeFinished();
    (api.listChallengeEntries as jest.Mock).mockResolvedValue({ entries: [], next_cursor: null });
    (api.unreadNotificationCount as jest.Mock).mockResolvedValue({ count: 0 });
    (api.listChallenges as jest.Mock).mockResolvedValue({
      featured: null,
      challenges: Array.from({ length: 9 }, (_, i) => card({ id: `m${i + 1}`, line: `배우 대사 ${i + 1}` })),
      next_cursor: null,
    });
    await render(<ChallengesScreen />);
    expect(await screen.findByText('광고 제목')).toBeOnTheScreen();
    const actors = screen.getByTestId('challenges-section-actors');
    expect(within(actors).getByTestId('native-list-ad')).toBeOnTheScreen();
    const order = textsInOrder();
    // 카드의 대사는 따옴표와 따로 그려진다(“ · 대사 · ”).
    expect(order.indexOf('배우 대사 8')).toBeGreaterThan(-1);
    expect(order.indexOf('배우 대사 8')).toBeLessThan(order.indexOf('광고 제목'));
    expect(order.indexOf('광고 제목')).toBeLessThan(order.indexOf('배우 대사 9'));
    expect(logged('ad_native_loaded')).toEqual([{ slot: 'challenges_list_native' }]);
  });
});
