import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import { useVideoPlayer } from 'expo-video';

import LinePickScreen from '@/app/line-pick';
import { api } from '@/lib/api';
import { challengeCard, RUNNING_ENDS_AT } from '../helpers/challenge-card';

const mockRouter = { replace: jest.fn(), push: jest.fn() };
let mockParams: Record<string, string | undefined> = {};
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useFocusEffect: (effect: () => void) => require('react').useEffect(effect, [effect]),
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
jest.mock('expo-router/react-navigation', () => ({ useIsFocused: () => true }));
jest.mock('expo-video', () => {
  const { Text } = require('react-native');
  return {
    useVideoPlayer: jest.fn(() => ({ play: jest.fn(), pause: jest.fn(), release: jest.fn() })),
    VideoView: (props: { style?: unknown; onFirstFrameRender?: () => void }) => (
      <Text testID="example-video" style={props.style as never} onPress={props.onFirstFrameRender}>
        예시 영상
      </Text>
    ),
  };
});
jest.mock('@/lib/api', () => ({ api: { listChallenges: jest.fn(), listChallengeEntries: jest.fn() } }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

const list = api.listChallenges as jest.Mock;
const entries = api.listChallengeEntries as jest.Mock;

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = {};
  entries.mockResolvedValue({ entries: [], next_cursor: null, ranking_state: null });
});

describe('LinePickScreen (C9.16)', () => {
  test('목록에서 진행 중인 대사를 고르면 대사와 영상 id 를 올리기로 넘긴다', async () => {
    mockParams = { videoId: 'v1' };
    list.mockResolvedValue({
      featured: null,
      challenges: [challengeCard({ id: 'c7', line: '사느냐 죽느냐', work: '햄릿', ends_at: RUNNING_ENDS_AT })],
      next_cursor: null,
    });
    await render(<LinePickScreen />);
    await fireEvent.press(await screen.findByLabelText('사느냐 죽느냐'));
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/challenge-upload',
      params: { challengeId: 'c7', line: '사느냐 죽느냐', work: '햄릿', videoId: 'v1' },
    });
  });

  test('이번 주 대사 「나도 이 대사 연기하기」와 직접 등록하기가 동작한다', async () => {
    list.mockResolvedValue({
      featured: challengeCard({ id: 'f1', line: '잘 지내, 진짜로.', ends_at: RUNNING_ENDS_AT }),
      challenges: [],
      next_cursor: null,
    });
    await render(<LinePickScreen />);
    await fireEvent.press(await screen.findByText('나도 이 대사 연기하기'));
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/challenge-upload',
      params: { challengeId: 'f1', line: '잘 지내, 진짜로.', work: '햄릿' },
    });
    await fireEvent.press(screen.getByText('찾는 대사가 없나요? 직접 등록하기'));
    expect(mockRouter.push).toHaveBeenCalledWith('/line-new');
    await waitFor(() => expect(entries).toHaveBeenCalled());
  });

  test('끝난 대사는 고를 수 없다', async () => {
    list.mockResolvedValue({ featured: null, challenges: [challengeCard({ id: 'e1', line: '지난 대사' })], next_cursor: null });
    await render(<LinePickScreen />);
    await fireEvent.press(await screen.findByText(/지난 대사/));
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('예시 영상은 첫 장면이 그려지기 전에는 숨겨 검은 상자가 보이지 않는다', async () => {
    list.mockResolvedValue({
      featured: challengeCard({ id: 'f1', line: '잘 지내, 진짜로.', ends_at: RUNNING_ENDS_AT }),
      challenges: [],
      next_cursor: null,
    });
    entries.mockResolvedValue({ entries: [{ id: 'e1', playback_url: 'https://cdn.example/e1.mp4' }], next_cursor: null, ranking_state: null });
    await render(<LinePickScreen />);
    const video = await screen.findByTestId('example-video');
    expect(video).toHaveStyle({ opacity: 0 });
    await act(async () => video.props.onPress());
    expect(screen.getByTestId('example-video')).toHaveStyle({ opacity: 1 });
  });

  test('목록을 못 불러오면 InlineError 의 다시 시도로 같은 탭을 다시 묻고, 비었으면 그렇게 말한다', async () => {
    list.mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ featured: null, challenges: [], next_cursor: null });
    await render(<LinePickScreen />);
    await fireEvent.press(await screen.findByRole('button', { name: '다시 시도' }));
    expect(await screen.findByText('올릴 수 있는 대사가 없어요')).toBeOnTheScreen();
    // 지난주 대사(ended)는 예시 영상을 고르려고 한 번 따로 묻는다.
    expect(list.mock.calls.filter(([args]) => args.tab !== 'ended')).toEqual([[{ tab: 'popular' }], [{ tab: 'popular' }]]);
  });
});

test('다른 탭으로 간 뒤 늦은 응답은 무시하고 새 목록이 실패하면 이전에 고정한 대사를 유지한다', async () => {
  const featured = challengeCard({ id: 'f', line: '이번 주 대사', ends_at: RUNNING_ENDS_AT });
  let finish!: (value: unknown) => void;
  list.mockImplementation(({ tab }) => {
    if (tab === 'latest') return new Promise((resolve) => { finish = resolve; });
    if (tab === 'mine') return Promise.resolve({ featured: null, challenges: [], next_cursor: null });
    return Promise.resolve({ featured: tab === 'popular' ? featured : null, challenges: [], next_cursor: null });
  });
  await render(<LinePickScreen />);
  await screen.findByText('나도 이 대사 연기하기');
  await fireEvent.press(screen.getByText('최신'));
  await fireEvent.press(screen.getByText('내 챌린지'));
  await act(async () => finish({ featured: null, challenges: [challengeCard({ line: '늦은 응답' })] }));
  expect(screen.queryByText(/늦은 응답/)).not.toBeOnTheScreen();
  list.mockRejectedValueOnce(new Error('offline'));
  await fireEvent.press(screen.getByText('인기'));
  expect(await screen.findByRole('button', { name: '다시 시도' })).toBeOnTheScreen();
  expect(screen.getByText('“이번 주 대사”')).toBeOnTheScreen();
});

test('최신·종료에서 인기 탭으로 돌아오면 카드가 그려진 뒤 예시 재생 주소를 바꾼다', async () => {
  const popular = challengeCard({ id: 'popular', ends_at: RUNNING_ENDS_AT });
  const latest = challengeCard({ id: 'latest' });
  list.mockImplementation(async ({ tab }) => ({
    featured: tab === 'popular' ? popular : tab === 'latest' ? latest : null,
    challenges: [],
    next_cursor: null,
  }));
  entries.mockImplementation(async (id) => ({ entries: [{ playback_url: `https://v/${id}.mp4` }] }));
  await render(<LinePickScreen />);
  await screen.findByTestId('example-video');
  await fireEvent.press(screen.getByText('최신'));
  await waitFor(() => expect(entries).toHaveBeenCalledWith('latest', { sort: 'likes' }));
  await fireEvent.press(screen.getByText('종료'));
  const player = jest.mocked(useVideoPlayer);
  player.mockClear();
  await fireEvent.press(screen.getByText('인기'));
  await waitFor(() => expect(player).toHaveBeenCalledWith('https://v/popular.mp4', expect.any(Function)));
  expect([...new Set(player.mock.calls.map(([uri]) => uri))]).toEqual(['https://v/latest.mp4', 'https://v/popular.mp4']);
});
