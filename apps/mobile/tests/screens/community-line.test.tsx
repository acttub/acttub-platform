import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { StyleSheet, type ViewStyle } from 'react-native';
import { SafeAreaInsetsContext } from 'react-native-safe-area-context';

import CommunityLineScreen from '@/app/community-line';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { space } from '@/constants/tokens';

const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn() };
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => ({ id: 'ch-1' }),
    useFocusEffect: (effect: () => void) => useEffect(effect, [effect]),
  };
});
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { getChallenge: jest.fn(), communityPosts: jest.fn() } }));

const getChallenge = api.getChallenge as jest.Mock;
const communityPosts = api.communityPosts as jest.Mock;
const CHALLENGE = { id: 'ch-1', line: '가지 마.', work: '창작', character: '민', scene_note: null };
const POST = {
  id: 'p1',
  category_slug: 'question',
  category_name: '질문',
  title: '여기서 숨은 어디서 쉬나요?',
  body: '두 번째 줄 앞이 애매해요.',
  like_count: 0,
  comment_count: 2,
  liked_by_me: false,
  author_name: '하늘',
  author: { id: 'u1' },
  is_mine: false,
  created_at: new Date(Date.now() - 60_000).toISOString(),
};

beforeEach(() => {
  jest.clearAllMocks();
  getChallenge.mockResolvedValue(CHALLENGE);
});

test('그 챌린지 id 로 글을 받아 대사 카드 아래에 보여 주고, 글을 누르면 글로 간다', async () => {
  communityPosts.mockResolvedValue({ posts: [POST], next_cursor: null });
  await render(<CommunityLineScreen />);

  expect(await screen.findByText('“가지 마.”')).toBeOnTheScreen();
  expect(await screen.findByText('여기서 숨은 어디서 쉬나요?')).toBeOnTheScreen();
  expect(communityPosts).toHaveBeenCalledWith({ challengeId: 'ch-1' });

  await fireEvent.press(screen.getByText('여기서 숨은 어디서 쉬나요?'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p1' } });

  await fireEvent.press(screen.getByRole('button', { name: '이 대사 글쓰기' }));
  expect(mockRouter.push).toHaveBeenCalledWith({
    pathname: '/community-new',
    params: { category: 'question', challengeId: 'ch-1', line: '가지 마.' },
  });
});

test('글이 없으면 첫 질문 쓰기를 보여 주고, 누르면 이 챌린지에 묶인 질문 글쓰기를 연다', async () => {
  communityPosts.mockResolvedValue({ posts: [], next_cursor: null });
  await render(<CommunityLineScreen />);

  expect(await screen.findByText('아직 이 대사에 올라온 이야기가 없어요')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '이 대사 글쓰기' })).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '첫 질문 쓰기' }));
  expect(mockRouter.push).toHaveBeenCalledWith({
    pathname: '/community-new',
    params: { category: 'question', challengeId: 'ch-1', line: '가지 마.' },
  });
});

test('게스트(403 member_only)는 글 대신 안내 한 줄을 보고 쓰기 버튼이 없다', async () => {
  communityPosts.mockRejectedValue(new ApiError(403, 'member_only'));
  await render(<CommunityLineScreen />);

  await waitFor(() => expect(screen.getByText('게시판은 회원만 이용할 수 있어요.')).toBeOnTheScreen());
  expect(screen.queryByRole('button', { name: '첫 질문 쓰기' })).not.toBeOnTheScreen();
});

/** 글자에서 화면 끝까지, 감싼 칸들이 준 왼쪽 여백의 합. */
type Boxed = { parent: Boxed | null; props: { style?: unknown; contentContainerStyle?: unknown } };
const leftInset = (text: string) => {
  let sum = 0;
  for (let node = screen.getByText(text).parent as unknown as Boxed | null; node; node = node.parent) {
    for (const given of [node.props.style, node.props.contentContainerStyle]) {
      const style = StyleSheet.flatten(given as ViewStyle) ?? {};
      sum += Number(style.paddingLeft ?? style.paddingHorizontal ?? style.padding ?? 0);
    }
  }
  return sum;
};

test('글 줄과 머리 안내가 똑같이 화면 여백만큼 들어가 있다', async () => {
  communityPosts.mockResolvedValue({ posts: [POST], next_cursor: null });
  await render(<CommunityLineScreen />);

  await screen.findByText('여기서 숨은 어디서 쉬나요?');
  expect(leftInset('여기서 숨은 어디서 쉬나요?')).toBe(space.gutter);
  expect(leftInset('이 대사를 연습한 배우들과 질문과 해석을 나눠요. 영상을 올리지 않아도 쓸 수 있어요.')).toBe(space.gutter);
});

test('「이 대사 글쓰기」는 안드로이드 막대·홈 막대 위로 12 띄운다', async () => {
  communityPosts.mockResolvedValue({ posts: [POST], next_cursor: null });
  await render(
    <SafeAreaInsetsContext.Provider value={{ top: 24, bottom: 48, left: 0, right: 0 }}>
      <CommunityLineScreen />
    </SafeAreaInsetsContext.Provider>,
  );

  const write = await screen.findByRole('button', { name: '이 대사 글쓰기' });
  expect(write.parent).toHaveStyle({ position: 'absolute', bottom: 48 + space[3] });
});

test('챌린지가 내려갔으면(404 challenge_not_found) 볼 수 없다는 안내만 보이고 다시 시도·쓰기가 없다', async () => {
  getChallenge.mockRejectedValue(new ApiError(404, 'challenge_not_found', 'challenge_not_found', 'challenge_not_found'));
  communityPosts.mockResolvedValue({ posts: [], next_cursor: null });
  await render(<CommunityLineScreen />);

  expect(await screen.findByText('이 대사는 더 이상 볼 수 없어요')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '첫 질문 쓰기' })).not.toBeOnTheScreen();
});

test('보고 있던 대사가 내려가면 다시 받을 때 대사 카드도 치운다', async () => {
  communityPosts.mockResolvedValue({ posts: [POST], next_cursor: null });
  await render(<CommunityLineScreen />);
  expect(await screen.findByText('“가지 마.”')).toBeOnTheScreen();

  getChallenge.mockRejectedValue(new ApiError(404, 'challenge_not_found', 'challenge_not_found', 'challenge_not_found'));
  await act(async () => {
    await screen.getByTestId('community-line-list').props.refreshControl.props.onRefresh();
  });
  expect(await screen.findByText('이 대사는 더 이상 볼 수 없어요')).toBeOnTheScreen();
  expect(screen.queryByText('“가지 마.”')).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '이 대사 글쓰기' })).not.toBeOnTheScreen();
});

test('그 밖의 실패는 다시 시도를 단다', async () => {
  communityPosts.mockRejectedValue(new ApiError(500, 'boom'));
  await render(<CommunityLineScreen />);

  expect(await screen.findByText('이야기를 불러오지 못했어요')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다시 시도' })).toBeOnTheScreen();
});
