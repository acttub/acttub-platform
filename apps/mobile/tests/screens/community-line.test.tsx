import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import CommunityLineScreen from '@/app/community-line';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';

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
