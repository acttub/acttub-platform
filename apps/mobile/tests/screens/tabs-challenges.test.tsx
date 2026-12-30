import AsyncStorage from '@react-native-async-storage/async-storage';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react-native';

import ChallengesScreen from '@/app/(tabs)/challenges';
import { logEvent } from '@/lib/analytics';
import { setFirstTimeState } from '@/lib/practice/first-time';
import { api } from '@/lib/api';
import { markFirstChallengeFinished } from '@/lib/challenge/intro-state';
import { ApiError } from '@/lib/api-request';
import type { ChallengeCard } from '@/lib/challenge/types';

const mockRouter = { push: jest.fn(), replace: jest.fn(), navigate: jest.fn() };
let mockParams: Record<string, string> = {};
/** 화면에 걸린 포커스 효과 전부 — 탭으로 돌아오는 것을 흉내 낼 때 모두 다시 부른다(화면에 포커스 효과가 둘이다). */
const mockFocusEffects = new Set<() => void>();
const refocus = () => mockFocusEffects.forEach((effect) => effect());

jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void) => {
      useEffect(() => {
        mockFocusEffects.add(effect);
        effect();
        return () => {
          mockFocusEffects.delete(effect);
        };
      }, [effect]);
    },
  };
});
jest.mock('expo-router/react-navigation', () => ({
  useIsFocused: () => true,
  NavigationContext: require('react').createContext(undefined),
}));
jest.mock('@react-native-async-storage/async-storage', () => ({
  __esModule: true,
  default: require('@react-native-async-storage/async-storage/jest/async-storage-mock'),
}));
jest.mock('@/lib/notifications', () => ({ onPushReceived: () => () => undefined }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    listChallenges: jest.fn(),
    listChallengeEntries: jest.fn(),
    unreadNotificationCount: jest.fn(),
    listMyChallengeEntries: jest.fn(),
    listPracticeGroups: jest.fn(),
    communityCategories: jest.fn(() => Promise.resolve({ categories: [{ slug: 'question', name: '질문' }] })),
    communityPosts: jest.fn(() => Promise.resolve({ posts: [], next_cursor: null })),
  },
}));
jest.mock('expo-video', () => {
  const { Text } = require('react-native');
  return {
    useVideoPlayer: () => ({ play: () => undefined }),
    // 다른 배우 영상 줄(SOMA-986)의 썸네일 — 장면을 못 떠도 칸은 그대로다.
    createVideoPlayer: () => ({ muted: false, status: 'readyToPlay', generateThumbnailsAsync: async () => [], release: () => undefined, addListener: () => ({ remove: () => undefined }) }),
    VideoView: (props: { style?: unknown; onFirstFrameRender?: () => void }) => (
      <Text testID="example-video" style={props.style as never} onPress={props.onFirstFrameRender}>
        예시 영상
      </Text>
    ),
  };
});

const listChallenges = api.listChallenges as jest.Mock;
const DAY = 24 * 60 * 60 * 1000;
// 한국 날짜로 사흘 뒤 정오 마감 — D-day 는 한국 날짜로 세므로 테스트를 돌리는 시각과 상관없이 D-3 이다.
const KST_MS = 9 * 60 * 60 * 1000;
const inThreeDays = () => {
  const todayStart = Math.floor((Date.now() + KST_MS) / DAY) * DAY - KST_MS;
  return new Date(todayStart + 3 * DAY + 12 * 60 * 60 * 1000).toISOString();
};
const yesterday = () => new Date(Date.now() - DAY).toISOString();

function card(over: Partial<ChallengeCard> = {}): ChallengeCard {
  return {
    id: 'c1',
    line: '나는 아직 여기 있어',
    work: '빗속의 집',
    character: '서연',
    scene_note: '비 오는 밤 현관 앞',
    origin: 'member',
    host_name: '윤서',
    is_host: false,
    starts_at: '2026-10-01T00:00:00Z',
    ends_at: inThreeDays(),
    featured_on: null,
    moderation: 'visible',
    entry_count: 3,
    like_sum: 5,
    participants: [
      { name: '윤서', user_id: 'u1', photo_url: null },
      { name: '태오', user_id: 'u2', photo_url: null },
    ],
    ranking_state: null,
    more_count: 2,
    ...over,
  };
}

const today = (over: Partial<ChallengeCard> = {}) =>
  card({
    id: 'today',
    line: '오늘은 내가 주인공이야',
    work: '무대 뒤',
    character: '민재',
    featured_on: '2026-10-20',
    entry_count: 4,
    like_sum: 9,
    ...over,
  });

const page = (challenges: ChallengeCard[], over: { featured?: ChallengeCard | null; next_cursor?: string | null } = {}) => ({
  featured: over.featured ?? null,
  challenges,
  next_cursor: over.next_cursor ?? null,
});

const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name).map(([, p]) => p);
/** 아이콘 글리프가 이름 앞에 붙는 버튼은 보이는 글자로 끝나는지로 찾는다. */
const endsWith = (label: string) => new RegExp(`${label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`);

beforeEach(async () => {
  jest.clearAllMocks();
  mockParams = {};
  await markFirstChallengeFinished();
  (api.listChallengeEntries as jest.Mock).mockResolvedValue({ entries: [], next_cursor: null });
  (api.unreadNotificationCount as jest.Mock).mockResolvedValue({ count: 0 });
  listChallenges.mockResolvedValue(page([card()], { featured: today() }));
});

describe('인기 탭 첫 화면', () => {
  test('오늘의 챌린지를 맨 위에 크게 두고, 줄 카드마다 대사·주최·참여작 수·남은 날·참여자·좋아요 합을 보여 준다', async () => {
    listChallenges.mockResolvedValue(
      page(
        [
          card(),
          card({
            id: 'c2',
            line: '끝난 대사',
            work: '옛 작품',
            character: null,
            scene_note: null,
            origin: 'team',
            host_name: null,
            ends_at: yesterday(),
            participants: [],
            more_count: 0,
            entry_count: 7,
            like_sum: 12,
          }),
        ],
        { featured: today() },
      ),
    );
    await render(<ChallengesScreen />);

    expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
    expect(listChallenges).toHaveBeenCalledWith({ tab: 'popular' });
    // 칩(인기·최신·종료·내 챌린지)은 없다(SOMA-1122).
    expect(screen.queryByRole('radio', { name: '인기' })).not.toBeOnTheScreen();

    // 이번 주 대사 카드(pen C1.2 grFk4): 파란 그라데이션 위에 알약 → 대사 → 작품·인물 → 참여자·참여작·좋아요 → 「나도 이 대사 연기하기」.
    // 예시 영상과 「같은 대사, 다른 연기」 머리는 첫 사용자 고르기 화면에만 있다.
    expect(screen.getByText('오늘의 챌린지 · D-3')).toBeOnTheScreen();
    expect(screen.getByText('“오늘은 내가 주인공이야”')).toBeOnTheScreen();
    expect(screen.getByText('무대 뒤 · 민재')).toBeOnTheScreen();
    expect(screen.getByText('참여작 4 · 좋아요 9')).toBeOnTheScreen();
    expect(screen.queryByText('같은 대사, 다른 연기')).not.toBeOnTheScreen();
    expect(screen.queryByTestId('example-video')).not.toBeOnTheScreen();
    expect(screen.queryByText('아래 버튼을 누르면 바로 찍을 수 있어요.')).not.toBeOnTheScreen();

    // 줄 카드(ZxMmEh)에는 작품·인물·메모를 두지 않는다 — 상세에서 본다.
    expect(screen.queryByText('빗속의 집 · 서연')).not.toBeOnTheScreen();
    // 배우가 연 챌린지는 연 사람·참여 수·남은 날(SOMA-1122).
    expect(screen.getByText('윤서 님이 연 대사 · 참여작 3 · D-3')).toBeOnTheScreen();
    expect(screen.getByText('윤서 · 태오 +2')).toBeOnTheScreen();
    expect(screen.getByText('좋아요 5')).toBeOnTheScreen();
    // 참여자 얼굴은 프로필과 같은 기본 얼굴이다 — 이번 주 대사 카드와 줄 카드에 둘씩(첫 글자는 쓰지 않는다).
    expect(screen.getAllByTestId('default-avatar')).toHaveLength(4);
    expect(screen.queryByText('윤')).not.toBeOnTheScreen();

    // 끝난 챌린지는 세 구역 화면에 두지 않는다 — 「지난 챌린지」에서 본다.
    expect(screen.queryByText('“끝난 대사”')).not.toBeOnTheScreen();

    // 「나도 이 대사 연기하기」는 오늘의 챌린지에만 있다 — 목록 카드 안에는 버튼을 두지 않는다(UX 가이드 5절, 10/28).
    expect(screen.getAllByText('나도 이 대사 연기하기')).toHaveLength(1);
    expect(screen.getByRole('button', { name: '대사 등록' })).toBeOnTheScreen();
    expect(screen.queryByText('진행 중인 챌린지가 아직 없어요')).not.toBeOnTheScreen();
  });

  test('배우가 연 대사의 주최자가 탈퇴했으면(이름 없음) 「주최자 탈퇴」로 보인다', async () => {
    listChallenges.mockResolvedValue(page([card({ host_name: '  ' }), card({ id: 'c9', line: '두 번째', host_name: null })]));
    await render(<ChallengesScreen />);
    expect(await screen.findAllByText('주최자 탈퇴 · 참여작 3 · D-3')).toHaveLength(2);
  });

  test('카드를 누르면 상세로 가고, 목록 카드 안에는 연기하기 버튼이 없다(UX 가이드 5절, 10/28)', async () => {
    listChallenges.mockResolvedValue(page([card()]));
    await render(<ChallengesScreen />);
    await fireEvent.press(await screen.findByText('“나는 아직 여기 있어”'));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/challenge-detail', params: { id: 'c1' } });
    expect(logged('challenge_open_detail')).toEqual([{ id: 'c1' }]);
  });

});

describe('오늘의 챌린지', () => {
  test('대사 카드를 누르면 상세로 간다', async () => {
    await render(<ChallengesScreen />);
    await fireEvent.press(await screen.findByText('“오늘은 내가 주인공이야”'));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/challenge-detail', params: { id: 'today' } });
    expect(logged('challenge_open_detail')).toEqual([{ id: 'today' }]);
  });

  test('참여작이 아직 없어도 오늘의 챌린지를 두고 빈 안내는 띄우지 않는다', async () => {
    listChallenges.mockResolvedValue(page([], { featured: today({ entry_count: 0, character: null }) }));
    await render(<ChallengesScreen />);
    expect(await screen.findByText('참여작 0 · 좋아요 9')).toBeOnTheScreen();
    expect(screen.queryByText('진행 중인 챌린지가 아직 없어요')).not.toBeOnTheScreen();
  });

  test('이미 참여한 오늘의 챌린지는 버튼이 「한 번 더 찍기」다 (SOMA-995)', async () => {
    listChallenges.mockResolvedValue(page([], { featured: today() }));
    (api.listMyChallengeEntries as jest.Mock).mockResolvedValue({
      counts: { all: 1, public: 0, private: 1, under_review: 0 },
      entries: [{ id: 'mine', challenge_id: 'today', challenge: { id: 'today' } }],
      next_cursor: null,
    });
    await render(<ChallengesScreen />);
    expect(await screen.findByText('한 번 더 찍기')).toBeOnTheScreen();
    expect(screen.queryByText('나도 이 대사 연기하기')).not.toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '한 번 더 찍기' })).toBeOnTheScreen();
    (api.listMyChallengeEntries as jest.Mock).mockReset();
  });

  test('오늘의 챌린지에서 연기하기를 누르면 촬영으로 간다', async () => {
    listChallenges.mockResolvedValue(page([], { featured: today() }));
    await render(<ChallengesScreen />);
    await fireEvent.press(await screen.findByText('나도 이 대사 연기하기'));
    expect(mockRouter.push).toHaveBeenLastCalledWith({
      pathname: '/record-video',
      params: { mode: 'challenge', challengeId: 'today', line: '오늘은 내가 주인공이야', work: '무대 뒤' },
    });
  });
});

test('머리줄의 알림·추가와 검색·등록 버튼은 각 화면으로 간다', async () => {
  await render(<ChallengesScreen />);
  await screen.findByText('“나는 아직 여기 있어”');

  await fireEvent.press(screen.getByRole('button', { name: '알림' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/notifications');

  await fireEvent.press(screen.getByRole('button', { name: '대사 검색' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/line-search');

  mockRouter.push.mockClear();
  await fireEvent.press(screen.getByRole('button', { name: '대사 등록' }));
  expect(mockRouter.push).toHaveBeenCalledWith('/line-new');
});

describe('세 구역(SOMA-1122)', () => {
  test('이번 주 공식 대사 → 공식 챌린지 → 배우들이 연 챌린지 순이고, 공식/배우는 origin 으로 나눈다', async () => {
    listChallenges.mockResolvedValue(
      page([card({ id: 'm1', line: '배우 대사' }), card({ id: 't1', line: '공식 대사', origin: 'team', host_name: null })], { featured: today({ origin: 'team' }) }),
    );
    await render(<ChallengesScreen />);
    await screen.findByText('“배우 대사”');

    const order = ['challenges-section-week', 'challenges-section-official', 'challenges-section-actors'];
    const ids = screen.container.queryAll((node) => typeof node.props.testID === 'string' && order.includes(node.props.testID) && typeof node.type === 'string');
    expect(ids.map((node) => node.props.testID)).toEqual(order);
    expect(within(screen.getByTestId('challenges-section-week')).getByText('“오늘은 내가 주인공이야”')).toBeOnTheScreen();
    expect(within(screen.getByTestId('challenges-section-official')).getByText('“공식 대사”')).toBeOnTheScreen();
    expect(within(screen.getByTestId('challenges-section-official')).getByText('Acttub 공식 대사 · 참여작 3 · D-3')).toBeOnTheScreen();
    expect(within(screen.getByTestId('challenges-section-actors')).getByText('“배우 대사”')).toBeOnTheScreen();
    expect(within(screen.getByTestId('challenges-section-actors')).queryByText('“공식 대사”')).not.toBeOnTheScreen();
  });

  test('배우가 연 챌린지가 없으면 그 구역에 빈 안내를 둔다', async () => {
    listChallenges.mockResolvedValue(page([], { featured: today() }));
    await render(<ChallengesScreen />);
    expect(await screen.findByText('아직 배우들이 연 챌린지가 없어요')).toBeOnTheScreen();
  });

  test('「지난 챌린지」를 누르면 같은 화면에서 끝난 챌린지를 받아 보이고, 꺾쇠로 세 구역에 돌아온다', async () => {
    await render(<ChallengesScreen />);
    await screen.findByText('“오늘은 내가 주인공이야”');

    listChallenges.mockResolvedValue(page([card({ id: 'e1', line: '끝난 대사', ends_at: yesterday() })], { featured: today() }));
    await fireEvent.press(screen.getByRole('link', { name: '지난 챌린지' }));
    expect(listChallenges).toHaveBeenLastCalledWith({ tab: 'ended' });
    expect(logged('challenge_past_open')).toHaveLength(1);
    expect(await screen.findByText('“끝난 대사”')).toBeOnTheScreen();
    expect(screen.getByRole('header', { name: '지난 챌린지' })).toBeOnTheScreen();
    // 지난 챌린지 화면에는 이번 주 대사·대사 등록이 없다.
    expect(screen.queryByText('“오늘은 내가 주인공이야”')).not.toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '대사 등록' })).not.toBeOnTheScreen();

    listChallenges.mockResolvedValue(page([card()], { featured: today() }));
    await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
    expect(listChallenges).toHaveBeenLastCalledWith({ tab: 'popular' });
    expect(await screen.findByText('“오늘은 내가 주인공이야”')).toBeOnTheScreen();
    expect(screen.getByRole('header', { name: '챌린지' })).toBeOnTheScreen();
  });

  test('끝난 챌린지가 없으면 그렇게 알린다', async () => {
    await render(<ChallengesScreen />);
    await screen.findByText('“오늘은 내가 주인공이야”');
    listChallenges.mockResolvedValue(page([]));
    await fireEvent.press(screen.getByRole('link', { name: '지난 챌린지' }));
    expect(await screen.findByText('종료된 챌린지가 없어요')).toBeOnTheScreen();
  });

  test('탭으로 돌아올 때마다 목록을 새로 읽는다', async () => {
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');
    listChallenges.mockResolvedValue(page([card({ line: '돌아와 보니 바뀐 대사' })]));
    await act(async () => refocus());
    expect(await screen.findByText('“돌아와 보니 바뀐 대사”')).toBeOnTheScreen();
    expect(listChallenges.mock.calls.filter(([arg]: [{ tab: string }]) => arg.tab === 'popular')).toHaveLength(2);
  });
});

// 당기기 제스처는 ScrollView 의 refreshControl 이 받는다. 테스트 렌더러에는 제스처가 없어 그 요소를 꺼내 직접 다룬다.
const listRefresh = () =>
  screen.container.queryAll((node) => node.props.refreshControl !== undefined)[0].props.refreshControl;

test('맨 위에서 당기면 지금 탭을 처음부터 다시 읽고 표시가 사라진다', async () => {
  await render(<ChallengesScreen />);
  await screen.findByText('“나는 아직 여기 있어”');
  expect(listRefresh().props.refreshing).toBe(false);

  let resolve: (v: unknown) => void = () => undefined;
  listChallenges.mockReturnValueOnce(new Promise((r) => (resolve = r)));
  await act(async () => listRefresh().props.onRefresh());
  expect(listRefresh().props.refreshing).toBe(true);
  expect(listChallenges).toHaveBeenLastCalledWith({ tab: 'popular' });

  await act(async () => resolve(page([card({ line: '당겨서 받은 대사' })], { featured: today() })));
  expect(listRefresh().props.refreshing).toBe(false);
  expect(screen.getByText('“당겨서 받은 대사”')).toBeOnTheScreen();
});

describe('목록을 못 불러오면', () => {
  test.each([
    ['게스트·회원 전용', new ApiError(403, '회원만', 'member_only', 'member_only'), '챌린지는 회원만 이용할 수 있어요.'],
    ['연결 끊김', new ApiError(503, '점검', 'unavailable', 'unavailable'), '연결이 끊겼어요. 잠시 뒤 다시 시도해 주세요.'],
    ['그 밖의 오류', new ApiError(400, '잘못', 'validation_failed', 'validation_failed'), '챌린지를 불러오지 못했어요.'],
  ])('%s: 이유를 보여 주고 빈 안내·오늘의 챌린지는 띄우지 않는다', async (_name, error, message) => {
    listChallenges.mockRejectedValue(error);
    await render(<ChallengesScreen />);
    expect(await screen.findByText(message)).toBeOnTheScreen();
    expect(screen.queryByText('진행 중인 챌린지가 아직 없어요')).not.toBeOnTheScreen();
    expect(screen.queryByText('“오늘은 내가 주인공이야”')).not.toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '대사 더 보기' })).not.toBeOnTheScreen();
  });

  test('순위가 바뀌어 커서가 만료되면 멈추지 않고 처음부터 다시 읽는다', async () => {
    listChallenges.mockResolvedValueOnce(page([card()], { next_cursor: 'cur-1' }));
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    listChallenges
      .mockRejectedValueOnce(new ApiError(410, '만료', 'cursor_expired', 'cursor_expired'))
      .mockResolvedValueOnce(page([card({ id: 'c3', line: '다시 읽은 대사' })]));
    await fireEvent.press(screen.getByRole('button', { name: '대사 더 보기' }));

    expect(await screen.findByText('“다시 읽은 대사”')).toBeOnTheScreen();
    expect(screen.queryByText('순위가 바뀌었어요. 다시 불러올게요.')).not.toBeOnTheScreen();
  });

  test('회원 전용은 다시 시도로 풀리지 않아 한 줄로만, 연결 끊김은 다시 시도로 다시 읽는다', async () => {
    listChallenges.mockRejectedValueOnce(new ApiError(403, '회원만', 'member_only', 'member_only'));
    const first = await render(<ChallengesScreen />);
    expect(await screen.findByText('챌린지는 회원만 이용할 수 있어요.')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeOnTheScreen();
    await first.unmount();

    listChallenges.mockRejectedValueOnce(new ApiError(503, '점검', 'unavailable', 'unavailable'));
    await render(<ChallengesScreen />);
    expect(await screen.findByText('연결이 끊겼어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
    expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
  });
});

describe('대사 더 보기', () => {
  test('다음 20개를 이어 붙이고, 더 없으면 버튼이 사라진다', async () => {
    listChallenges.mockResolvedValueOnce(page([card()], { next_cursor: 'cur-1' }));
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    listChallenges.mockResolvedValueOnce(page([card({ id: 'c2', line: '두 번째 장의 대사' })]));
    await fireEvent.press(screen.getByRole('button', { name: '대사 더 보기' }));

    expect(await screen.findByText('“두 번째 장의 대사”')).toBeOnTheScreen();
    expect(screen.getByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
    expect(listChallenges).toHaveBeenLastCalledWith({ tab: 'popular', cursor: 'cur-1' });
    expect(screen.queryByRole('button', { name: '대사 더 보기' })).not.toBeOnTheScreen();
  });

  test('받는 동안 버튼을 막아 두 번 눌러도 한 번만 부른다', async () => {
    listChallenges.mockResolvedValueOnce(page([card()], { next_cursor: 'cur-1' }));
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    let resolve: (v: unknown) => void = () => undefined;
    listChallenges.mockReturnValueOnce(new Promise((r) => (resolve = r)));
    const more = screen.getByRole('button', { name: '대사 더 보기' });
    await fireEvent.press(more);
    expect(screen.queryByText('대사 더 보기')).not.toBeOnTheScreen();
    await fireEvent.press(more);
    expect(listChallenges.mock.calls.filter(([arg]: [{ cursor?: string }]) => arg.cursor)).toHaveLength(1);

    await act(async () => resolve(page([card({ id: 'c2', line: '늦게 온 대사' })], { next_cursor: 'cur-2' })));
    expect(screen.getByText('“늦게 온 대사”')).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '대사 더 보기' })).toBeOnTheScreen();
  });

  test('이어 받기가 실패하면 이유를 보여 주고 받은 목록은 둔다', async () => {
    listChallenges.mockResolvedValueOnce(page([card()], { next_cursor: 'cur-1' }));
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    listChallenges.mockRejectedValueOnce(new ApiError(503, '점검', 'unavailable', 'unavailable'));
    await fireEvent.press(screen.getByRole('button', { name: '대사 더 보기' }));

    expect(await screen.findByText('연결이 끊겼어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
    expect(screen.getByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
  });

  test('받는 중에 탭을 바꾸면 늦게 온 옛 탭의 결과를 버린다', async () => {
    listChallenges.mockResolvedValueOnce(page([card()], { next_cursor: 'cur-1' }));
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    let resolve: (v: unknown) => void = () => undefined;
    listChallenges.mockReturnValueOnce(new Promise((r) => (resolve = r)));
    await fireEvent.press(screen.getByRole('button', { name: '대사 더 보기' }));

    listChallenges.mockResolvedValueOnce(page([card({ id: 'e1', line: '종료 탭 대사', ends_at: yesterday() })]));
    await fireEvent.press(screen.getByRole('link', { name: '지난 챌린지' }));
    expect(await screen.findByText('“종료 탭 대사”')).toBeOnTheScreen();

    await act(async () => resolve(page([card({ id: 'p2', line: '인기 탭 두 번째 장' })], { next_cursor: 'cur-2' })));
    expect(screen.queryByText('“인기 탭 두 번째 장”')).not.toBeOnTheScreen();
    expect(screen.getByText('“종료 탭 대사”')).toBeOnTheScreen();
  });
});

describe('첫 챌린지 전(C1.16·C1.18)', () => {
  test('이번 주 대사 하나와 고르기 두 줄만 보이고, 첫 줄이 미리 골라져 있다(UX 가이드 5절, 10/28)', async () => {
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    listChallenges.mockResolvedValue(page([card()], { featured: today() }));
    await render(<ChallengesScreen />);
    expect(await screen.findByText('같은 대사를 다른 배우는 어떻게 하는지 확인해 봐요.')).toBeOnTheScreen();
    expect(screen.queryByText('“나는 아직 여기 있어”')).not.toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '다음' })).toBeEnabled();
    await fireEvent.press(screen.getByRole('radio', { name: '나도 이 대사 연기하기' }));
    expect(screen.getByRole('radio', { name: '나도 이 대사 연기하기' })).toBeSelected();
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith(expect.objectContaining({ pathname: '/record-video' }));
  });

  test('「챌린지 둘러보기」를 고르고 「다음」을 누르면 기본 챌린지 홈으로 바뀌고 다시 와도 그대로다(SOMA-827)', async () => {
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    await AsyncStorage.removeItem('acttub.challenge.browsed');
    listChallenges.mockResolvedValue(page([card()], { featured: today() }));
    await render(<ChallengesScreen />);
    await screen.findByText('같은 대사를 다른 배우는 어떻게 하는지 확인해 봐요.');
    expect(screen.queryByRole('radio', { name: '다른 작품 보기' })).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('radio', { name: '챌린지 둘러보기' }));
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));

    expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
    expect(screen.queryByRole('radio', { name: '챌린지 둘러보기' })).not.toBeOnTheScreen();
    expect(mockRouter.push).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/challenge-others' }));
    expect(await AsyncStorage.getItem('acttub.challenge.browsed')).toBe('1');

    await AsyncStorage.removeItem('acttub.challenge.browsed');
  });

  test('기기 기록이 없어도 연습이 쌓인 계정(앱을 다시 깐 기존 사용자)은 첫 고르기 없이 기본 챌린지 홈이다(10/26)', async () => {
    const { api } = jest.requireMock('@/lib/api');
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    await AsyncStorage.removeItem('acttub.challenge.browsed');
    listChallenges.mockResolvedValue(page([card()], { featured: today() }));
    const noted = (day: number) => ({ created_at: `2026-10-0${day}T00:00:00Z`, note: { next_take: '다음 테이크' } });
    api.listPracticeGroups.mockResolvedValue({ groups: [{ practices: [noted(1), noted(2), noted(3)] }] });
    api.listMyChallengeEntries.mockResolvedValue({ entries: [], next_cursor: null });
    try {
      await render(<ChallengesScreen />);
      expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
      await waitFor(async () => expect(await AsyncStorage.getItem('acttub.challenge.browsed')).toBe('1'));
      expect(screen.queryByRole('radio', { name: '챌린지 둘러보기' })).not.toBeOnTheScreen();
    } finally {
      api.listPracticeGroups.mockReset();
      api.listMyChallengeEntries.mockReset();
      await AsyncStorage.removeItem('acttub.challenge.browsed');
    }
  });

  test('참여작을 올린 적이 있는 계정은 기기 기록이 없어도 첫 참여를 끝낸 것으로 적는다(10/26)', async () => {
    const { api } = jest.requireMock('@/lib/api');
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    await AsyncStorage.removeItem('acttub.challenge.browsed');
    listChallenges.mockResolvedValue(page([card()], { featured: today() }));
    api.listMyChallengeEntries.mockResolvedValue({ entries: [{ id: 'e1', created_at: '2026-10-01T00:00:00Z' }], next_cursor: null });
    try {
      await render(<ChallengesScreen />);
      expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
      await waitFor(async () => expect(await AsyncStorage.getItem('acttub.challenge.firstEntryDone')).toBe('1'));
      expect(screen.queryByRole('radio', { name: '챌린지 둘러보기' })).not.toBeOnTheScreen();
    } finally {
      api.listMyChallengeEntries.mockReset();
      await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    }
  });

  test('한 번 둘러본 기기는 다음에 와도 첫 챌린지 고르기 대신 기본 챌린지 홈이다', async () => {
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    await AsyncStorage.setItem('acttub.challenge.browsed', '1');
    await render(<ChallengesScreen />);
    expect(await screen.findByText('“나는 아직 여기 있어”')).toBeOnTheScreen();
    expect(screen.queryByRole('radio', { name: '챌린지 둘러보기' })).not.toBeOnTheScreen();
    await AsyncStorage.removeItem('acttub.challenge.browsed');
  });
});

describe('이번 주 대사 카드의 예시 영상', () => {
  const endedCalls = () => listChallenges.mock.calls.filter(([args]) => args.tab === 'ended');

  test('첫 고르기 화면이 아니면 참여작은 다른 배우 영상 줄이 한 번만 받고, 예시 영상을 찾느라 또 받지 않는다', async () => {
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');
    await act(async () => {});
    expect((api.listChallengeEntries as jest.Mock).mock.calls).toEqual([['today', { sort: 'likes' }]]);
    expect(endedCalls()).toHaveLength(1);
  });

  test('첫 고르기 화면은 지난주 선정작을 틀고, 끝난 챌린지 목록은 한 번만 받는다', async () => {
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    listChallenges.mockImplementation(async ({ tab }: { tab: string }) =>
      tab === 'ended' ? page([card({ id: 'last', origin: 'team', ends_at: yesterday() })]) : page([card()], { featured: today() }),
    );
    (api.listChallengeEntries as jest.Mock).mockResolvedValue({ entries: [{ id: 'e1', rank: 1, playback_url: 'https://cdn.example/e1.mp4' }], next_cursor: null });
    await render(<ChallengesScreen />);
    expect(await screen.findByTestId('example-video')).toBeOnTheScreen();
    expect((api.listChallengeEntries as jest.Mock).mock.calls).toEqual([['last', { sort: 'likes' }]]);
    expect(endedCalls()).toHaveLength(1);
  });

  test('첫 장면이 그려지기 전에는 영상을 숨겨 검은 상자가 보이지 않고, 그려지면 보인다', async () => {
    await AsyncStorage.removeItem('acttub.challenge.firstEntryDone');
    (api.listChallengeEntries as jest.Mock).mockResolvedValue({
      entries: [{ id: 'e1', playback_url: 'https://cdn.example/e1.mp4' }],
      next_cursor: null,
    });
    await render(<ChallengesScreen />);
    const video = await screen.findByTestId('example-video');
    expect(video).toHaveStyle({ opacity: 0 });
    await act(async () => video.props.onPress());
    expect(screen.getByTestId('example-video')).toHaveStyle({ opacity: 1 });
  });
});

describe('첫 사용자', () => {
  afterEach(() => setFirstTimeState('unknown'));

  test('이번 주 대사 카드 버튼 위에 한 줄 안내를 두고, 홈으로 가는 꺾쇠는 두지 않는다 — 탭바가 늘 보인다(SOMA-1120)', async () => {
    setFirstTimeState('first');
    await render(<ChallengesScreen />);
    await screen.findByText('“나는 아직 여기 있어”');

    // 첫 사용자(C1.16 gRFTy)에게만 이번 주 대사 카드 버튼 위에 한 줄 안내를 둔다.
    expect(screen.getByText('아래 버튼을 누르면 바로 찍을 수 있어요.')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '뒤로' })).not.toBeOnTheScreen();

    await act(async () => setFirstTimeState('practiced'));
    expect(screen.queryByText('아래 버튼을 누르면 바로 찍을 수 있어요.')).not.toBeOnTheScreen();
  });
});


// SOMA-1121 — 게시판은 커뮤니티 탭으로 나갔다. 챌린지 탭에는 「챌린지 | 게시판」 전환이 없다.
test('챌린지 탭은 「챌린지」 제목에 검색·알림함만 두고 게시판 전환이 없다', async () => {
  listChallenges.mockResolvedValue(page([card()]));
  await markFirstChallengeFinished();
  await render(<ChallengesScreen />);

  expect(await screen.findByRole('header', { name: '챌린지' })).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '대사 검색' })).toBeOnTheScreen();
  expect(screen.queryByRole('tab', { name: '게시판' })).not.toBeOnTheScreen();
  expect(screen.queryByText('아직 글이 없어요')).not.toBeOnTheScreen();
});

test('예전 게시판 주소(?section=board)로 오면 커뮤니티 탭으로 넘긴다', async () => {
  mockParams.section = 'board';
  listChallenges.mockResolvedValue(page([card()]));
  await render(<ChallengesScreen />);
  expect(mockRouter.navigate).toHaveBeenCalledWith({ pathname: '/community', params: { section: 'board' } });
  delete mockParams.section;
});
