import AsyncStorage from '@react-native-async-storage/async-storage';
import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import CommunityNewScreen from '@/app/community-new';
import CommunityPostScreen from '@/app/community-post';
import { CommunityBoard } from '@/components/community/community-board';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import type { CommunityPost, PartnerRecruitment } from '@/lib/community';

const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void) => useEffect(effect, [effect]),
  };
});
jest.mock('expo-router/react-navigation', () => ({
  useNavigation: () => ({ setOptions: jest.fn() }),
  usePreventRemove: jest.fn(),
  NavigationContext: require('react').createContext(undefined),
}));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: 'me' } }) }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    communityCategories: jest.fn(),
    communityPosts: jest.fn(),
    communityPost: jest.fn(),
    communityComments: jest.fn(),
    createCommunityPost: jest.fn(),
    createPartnerRecruitment: jest.fn(),
    closePartnerRecruitment: jest.fn(),
  },
}));
jest.mock('@/lib/community-image-picker', () => ({
  pickCommunityImages: jest.fn(),
  uploadPickedImage: jest.fn(),
  discardPickedImages: jest.fn(),
}));

const CATEGORIES = [
  { slug: 'free', name: '자유' },
  { slug: 'question', name: '질문' },
  { slug: 'promo', name: '홍보' },
];
const open: PartnerRecruitment = { roles: '여자 주인공 상대역', time_slots: '평일 저녁 8시 이후', practice_mode: 'online', status: 'open', closed_at: null };
const post = (over: Partial<CommunityPost> = {}): CommunityPost => ({
  id: 'p1',
  category_slug: 'free',
  category_name: '자유',
  title: '이 장면 같이 하실 분',
  body: '대사 맞춰 볼 분을 찾아요.',
  like_count: 0,
  comment_count: 0,
  liked_by_me: false,
  view_count: 0,
  anonymous: false,
  images: [],
  mine: false,
  updated_at: new Date(Date.now() - 12 * 60_000).toISOString(),
  author_name: '하늘',
  author: { id: 'u-sky', nickname: null, alias: null },
  is_mine: false,
  status: 'visible',
  created_at: new Date(Date.now() - 12 * 60_000).toISOString(),
  ...over,
});

beforeEach(async () => {
  jest.clearAllMocks();
  mockParams = {};
  await AsyncStorage.clear();
  (api.communityCategories as jest.Mock).mockResolvedValue({ categories: CATEGORIES });
  (api.communityComments as jest.Mock).mockResolvedValue({ comments: [], next_cursor: null });
});

describe('글쓰기', () => {
  const fillRecruit = async () => {
    await fireEvent.changeText(await screen.findByLabelText(/^제목/), '이 장면 같이 하실 분');
    await fireEvent.changeText(screen.getByLabelText('내용'), '대사 맞춰 볼 분을 찾아요.');
    await fireEvent.changeText(screen.getByLabelText('필요한 역할'), '여자 주인공 상대역');
    await fireEvent.changeText(screen.getByLabelText('가능한 시간대'), '평일 저녁 8시 이후');
  };

  test('모집을 켜면 익명 선택이 사라지고, 켜 둔 익명은 모집 글에 실리지 않는다', async () => {
    mockParams = { category: 'free' };
    (api.createPartnerRecruitment as jest.Mock).mockResolvedValue({ id: 'p9' });
    await render(<CommunityNewScreen />);
    await fireEvent.press(await screen.findByRole('checkbox', { name: '익명으로 올리기' }));
    await fireEvent.press(await screen.findByRole('checkbox', { name: '상대역 모집으로 쓰기' }));

    expect(screen.queryByRole('checkbox', { name: '익명으로 올리기' })).not.toBeOnTheScreen();
    await fillRecruit();
    await fireEvent.press(screen.getByRole('radio', { name: '온라인' }));
    await fireEvent.press(screen.getByRole('button', { name: '올리기' }));
    await waitFor(() => expect(api.createPartnerRecruitment).toHaveBeenCalled());
    expect((api.createPartnerRecruitment as jest.Mock).mock.calls[0][0]).not.toHaveProperty('anonymous');
  });

  test('모집을 켠 채 다른 분류로 옮기면 모집이 꺼져, 자유로 돌아와도 익명 선택이 남는다', async () => {
    mockParams = { category: 'free' };
    await render(<CommunityNewScreen />);
    await fireEvent.press(await screen.findByRole('checkbox', { name: '상대역 모집으로 쓰기' }));
    await fireEvent.press(screen.getByRole('radio', { name: '질문' }));
    await fireEvent.press(screen.getByRole('checkbox', { name: '익명으로 올리기' }));
    await fireEvent.press(screen.getByRole('radio', { name: '자유' }));

    expect(screen.getByRole('checkbox', { name: '상대역 모집으로 쓰기' })).not.toBeChecked();
    expect(screen.queryByLabelText('필요한 역할')).not.toBeOnTheScreen();
    expect(screen.getByRole('checkbox', { name: '익명으로 올리기' })).toBeChecked();
  });

  test('제목은 일반 글에서는 선택이지만, 모집을 켜면 제목이 있어야 올리기가 켜진다', async () => {
    mockParams = { category: 'free' };
    await render(<CommunityNewScreen />);
    await fireEvent.changeText(await screen.findByLabelText('내용'), '대사 맞춰 볼 분을 찾아요.');
    expect(screen.getByLabelText('제목 (선택)')).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '올리기' })).toBeEnabled();

    await fireEvent.press(screen.getByRole('checkbox', { name: '상대역 모집으로 쓰기' }));
    await fireEvent.changeText(screen.getByLabelText('필요한 역할'), '여자 주인공 상대역');
    await fireEvent.changeText(screen.getByLabelText('가능한 시간대'), '평일 저녁 8시 이후');
    await fireEvent.press(screen.getByRole('radio', { name: '온라인' }));
    expect(screen.getByRole('button', { name: '올리기' })).toBeDisabled();

    await fireEvent.changeText(screen.getByLabelText('제목'), '이 장면 같이 하실 분');
    expect(screen.getByRole('button', { name: '올리기' })).toBeEnabled();
  });

  test('상대역 구하기에서 이어 오면 모집 칸이 열리고, 칸을 다 채워야 올리기가 켜진다', async () => {
    mockParams = { from: 'reading_done', kind: 'partner', title: '[상대역 구함] 햄릿', body: '같이 리딩할 상대역을 구해요.' };
    (api.createPartnerRecruitment as jest.Mock).mockResolvedValue({ id: 'p9' });
    await render(<CommunityNewScreen />);

    expect(await screen.findByLabelText('필요한 역할')).toBeOnTheScreen();
    expect(screen.getByText(/공개 이름과 프로필 사진이 보여요/)).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '올리기' })).toBeDisabled();
    await fireEvent.changeText(screen.getByLabelText('필요한 역할'), '여자 주인공 상대역');
    await fireEvent.changeText(screen.getByLabelText('가능한 시간대'), '평일 저녁 8시 이후');
    expect(screen.getByRole('button', { name: '올리기' })).toBeDisabled();
    await fireEvent.press(screen.getByRole('radio', { name: '온라인' }));
    expect(screen.getByRole('button', { name: '올리기' })).toBeEnabled();

    await fireEvent.press(screen.getByRole('button', { name: '올리기' }));
    await waitFor(() =>
      expect(api.createPartnerRecruitment).toHaveBeenCalledWith({
        request_id: expect.any(String),
        title: '[상대역 구함] 햄릿',
        body: '같이 리딩할 상대역을 구해요.',
        roles: '여자 주인공 상대역',
        time_slots: '평일 저녁 8시 이후',
        practice_mode: 'online',
      }),
    );
    expect(api.createCommunityPost).not.toHaveBeenCalled();
    expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p9' } });
  });

  test('게시판 글쓰기에서도 「상대역 모집으로 쓰기」를 켤 수 있고, 끄면 일반 글로 올라간다', async () => {
    (api.createCommunityPost as jest.Mock).mockResolvedValue({ id: 'p7' });
    await render(<CommunityNewScreen />);
    await fillRecruit().catch(() => undefined);
    expect(screen.queryByLabelText('필요한 역할')).not.toBeOnTheScreen();
    await fireEvent.changeText(screen.getByLabelText(/^제목/), '일반 글');
    await fireEvent.changeText(screen.getByLabelText('내용'), '그냥 쓰는 글');
    await fireEvent.press(screen.getByRole('checkbox', { name: '상대역 모집으로 쓰기' }));
    expect(screen.getByLabelText('필요한 역할')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('checkbox', { name: '상대역 모집으로 쓰기' }));
    expect(screen.queryByLabelText('필요한 역할')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '올리기' }));
    await waitFor(() => expect(api.createCommunityPost).toHaveBeenCalled());
    expect(api.createPartnerRecruitment).not.toHaveBeenCalled();
  });

  test('역할 칸에 연락처가 있어 422 가 오면 그 칸에 알리고 글은 올라가지 않는다', async () => {
    (api.createPartnerRecruitment as jest.Mock).mockRejectedValue(
      new ApiError(422, '입력값을 확인해 주세요.', 'community_contact_info', 'community_contact_info'),
    );
    await render(<CommunityNewScreen />);
    await fireEvent.press(await screen.findByRole('checkbox', { name: '상대역 모집으로 쓰기' }));
    await fillRecruit();
    await fireEvent.press(screen.getByRole('radio', { name: '대면' }));
    await fireEvent.press(screen.getByRole('button', { name: '올리기' }));
    expect(await screen.findAllByText('연락처는 올릴 수 없어요. 지우고 다시 올려 주세요.')).not.toHaveLength(0);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });
});

describe('게시판 목록', () => {
  test('「모집 중만」을 켜면 모집 중인 글만 다시 받고, 모집 글에는 상태 알약이 붙는다', async () => {
    const communityPosts = api.communityPosts as jest.Mock;
    communityPosts.mockImplementation(async (params: { recruiting?: boolean }) =>
      params.recruiting
        ? { posts: [post({ id: 'r1', title: '모집 중인 글', partner_recruitment: open })], next_cursor: null }
        : {
            posts: [
              post({ id: 'r1', title: '모집 중인 글', partner_recruitment: open }),
              post({ id: 'r2', title: '마감한 글', partner_recruitment: { ...open, status: 'closed', closed_at: '2026-12-22T00:00:00Z' } }),
              post({ id: 'g1', title: '[상대역 구함] 제목에만 단어가 있는 일반 글', partner_recruitment: null }),
            ],
            next_cursor: null,
          },
    );
    await render(<CommunityBoard bottomSpace={0} onWrite={jest.fn()} />);

    expect(await screen.findByText('마감한 글')).toBeOnTheScreen();
    expect(screen.getAllByText('모집 중')).toHaveLength(1);
    expect(screen.getAllByText('마감')).toHaveLength(1);

    await fireEvent.press(screen.getByRole('checkbox', { name: '모집 중만' }));
    await waitFor(() => expect(communityPosts).toHaveBeenLastCalledWith({ category: undefined, recruiting: true }));
    await waitFor(() => expect(screen.queryByText('마감한 글')).not.toBeOnTheScreen());
    expect(screen.getByText('모집 중인 글')).toBeOnTheScreen();
    expect(screen.queryByText(/제목에만 단어가/)).not.toBeOnTheScreen();
  });
});

describe('글 상세', () => {
  test('남의 모집 글은 모집 정보와 「메시지로 문의하기」를 보이고, 누르면 글쓴이와 1:1 메시지를 연다', async () => {
    mockParams = { id: 'p1' };
    (api.communityPost as jest.Mock).mockResolvedValue(post({ partner_recruitment: open }));
    await render(<CommunityPostScreen />);

    expect(await screen.findByText('여자 주인공 상대역')).toBeOnTheScreen();
    expect(screen.getByText('평일 저녁 8시 이후')).toBeOnTheScreen();
    expect(screen.getByText('온라인')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '모집 마감하기' })).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '메시지로 문의하기' }));
    expect(mockRouter.push).toHaveBeenCalledWith({
      pathname: '/messages/[id]',
      params: { id: 'new', userId: 'u-sky', postId: 'p1', from: 'post' },
    });
  });

  test('내 모집 글은 확인 뒤 마감하고, 마감하면 상태가 바뀌고 버튼이 사라진다', async () => {
    mockParams = { id: 'p1' };
    (api.communityPost as jest.Mock).mockResolvedValue(post({ is_mine: true, author: { id: 'me', nickname: null, alias: null }, partner_recruitment: open }));
    (api.closePartnerRecruitment as jest.Mock).mockResolvedValue({ ...open, status: 'closed', closed_at: '2026-12-22T00:00:00Z' });
    await render(<CommunityPostScreen />);

    expect(screen.queryByRole('button', { name: '메시지로 문의하기' })).not.toBeOnTheScreen();
    await fireEvent.press(await screen.findByRole('button', { name: '모집 마감하기' }));
    expect(await screen.findByText('모집을 마감할까요?')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '마감하기' }));
    await waitFor(() => expect(api.closePartnerRecruitment).toHaveBeenCalledWith('p1'));
    expect(await screen.findByText('모집이 마감됐어요')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '모집 마감하기' })).not.toBeOnTheScreen();
  });

  test('마감한 글은 문의 버튼이 없다', async () => {
    mockParams = { id: 'p1' };
    (api.communityPost as jest.Mock).mockResolvedValue(
      post({ partner_recruitment: { ...open, status: 'closed', closed_at: '2026-12-22T00:00:00Z' } }),
    );
    await render(<CommunityPostScreen />);
    expect(await screen.findByText('모집이 마감됐어요')).toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '메시지로 문의하기' })).not.toBeOnTheScreen();
  });
});
