import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react-native';
import { ScrollView, TextInput } from 'react-native';

import CommunityPostScreen from '@/app/community-post';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import type { CommunityComment, CommunityPost } from '@/lib/community';

let mockParams: { id: string; commentId?: string } = { id: 'p1' };
const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn() };
/** 화면으로 돌아왔을 때를 흉내 낸다. */
const mockFocus: { current: (() => void) | null } = { current: null };
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void) =>
      useEffect(() => {
        mockFocus.current = effect;
        return effect();
      }, [effect]),
  };
});
let mockUser: { id: string } | null = { id: 'me' };
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: mockUser }) }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    communityPost: jest.fn(),
    communityComments: jest.fn(),
    likeCommunityPost: jest.fn(),
    createCommunityComment: jest.fn(),
    deleteCommunityPost: jest.fn(),
    deleteCommunityComment: jest.fn(),
    reportCommunityContent: jest.fn(),
    blockCommunityUser: jest.fn(),
  },
}));

const communityPost = api.communityPost as jest.Mock;
const communityComments = api.communityComments as jest.Mock;

const post = (over: Partial<CommunityPost> = {}): CommunityPost => ({
  id: 'p1',
  category_slug: 'question',
  category_name: '질문',
  title: '독백 2분 넘으면 감점인가요?',
  body: '입시 독백 시간이 애매해서 질문드려요.',
  like_count: 3,
  comment_count: 2,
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
const comment = (over: Partial<CommunityComment> = {}): CommunityComment => ({
  id: 'c1',
  post_id: 'p1',
  anonymous: false,
  status: 'visible',
  mine: false,
  updated_at: new Date(Date.now() - 10 * 60_000).toISOString(),
  body: '저는 2분은 지키는 편이 안전했어요.',
  author_name: '달빛',
  author: { id: 'u-moon', nickname: null, alias: null },
  is_mine: false,
  created_at: new Date(Date.now() - 10 * 60_000).toISOString(),
  ...over,
});

const menuLabels = () =>
  within(screen.getByTestId('anchored-menu'))
    .getAllByRole('button')
    .map((b) => b.props.accessibilityLabel);

beforeEach(() => {
  jest.clearAllMocks();
  communityComments.mockResolvedValue({
    comments: [comment(), comment({ id: 'c2', body: '감사해요!', author_name: '하늘', author: { id: 'u-sky', nickname: null, alias: null } })],
    next_cursor: null,
  });
});

test('글 본문·작성자·좋아요·댓글 수와 댓글, 글쓴이 배지를 그린다', async () => {
  communityPost.mockResolvedValue(post());
  await render(<CommunityPostScreen />);

  expect(await screen.findByText('독백 2분 넘으면 감점인가요?')).toBeOnTheScreen();
  expect(screen.getByText('게시판')).toBeOnTheScreen();
  expect(screen.getByText('질문')).toBeOnTheScreen();
  expect(screen.getByText('좋아요 3')).toBeOnTheScreen();
  expect(screen.getByText('댓글 2')).toBeOnTheScreen();
  expect(screen.getByText('달빛')).toBeOnTheScreen();
  // 글쓴이가 단 댓글에만 배지가 붙는다.
  expect(screen.getAllByText('글쓴이')).toHaveLength(1);
  // 좋아요를 누르지 않았으면 채운 하트가 없다.
  expect(screen.queryByTestId('liked-heart')).not.toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('community_post_open', { id: 'p1', category: 'question' });
});

test('이름이 없으면 배우로 보여준다', async () => {
  communityPost.mockResolvedValue(post({ author_name: null }));
  communityComments.mockResolvedValue({ comments: [], next_cursor: null });
  await render(<CommunityPostScreen />);
  expect(await screen.findByText('배우')).toBeOnTheScreen();
  expect(screen.getByText('첫 댓글을 남겨 보세요.')).toBeOnTheScreen();
});

test('남의 글 ⋯ 메뉴는 메시지 보내기·신고하기·이 사람 차단하기이고, 차단은 확인 뒤 목록으로 돌아간다', async () => {
  communityPost.mockResolvedValue(post());
  (api.blockCommunityUser as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '글 메뉴' }));

  expect(menuLabels()).toEqual(['메시지 보내기', '신고하기', '이 사람 차단하기']);
  await fireEvent.press(screen.getByRole('button', { name: '이 사람 차단하기' }));
  expect(await screen.findByText('이 사람을 차단할까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '차단하기' }));

  await waitFor(() => expect(api.blockCommunityUser).toHaveBeenCalledWith('u-sky'));
  expect(mockRouter.back).toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('community_block', { target: 'post' });
});

test('신고는 사유를 골라 보내고 접수 안내를 띄운다', async () => {
  communityPost.mockResolvedValue(post());
  (api.reportCommunityContent as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '글 메뉴' }));
  await fireEvent.press(screen.getByRole('button', { name: '신고하기' }));

  expect(await screen.findByText('이 글을 신고할까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('radio', { name: '스팸·광고' }));
  await fireEvent.press(screen.getByRole('button', { name: '신고하기' }));

  await waitFor(() =>
    expect(api.reportCommunityContent).toHaveBeenCalledWith({ target_type: 'post', target_id: 'p1', reason: 'spam' }),
  );
  expect(await screen.findByText('신고를 접수했어요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('community_report', { target: 'post', reason: 'spam' });
});

test('내 글 ⋯ 메뉴는 수정하기·삭제(맨 아래)이고, 삭제는 확인 뒤 지우고 돌아간다', async () => {
  communityPost.mockResolvedValue(post({ is_mine: true }));
  (api.deleteCommunityPost as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '글 메뉴' }));

  expect(menuLabels()).toEqual(['수정하기', '삭제']);
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/community-new', params: { id: 'p1' } });

  await fireEvent.press(screen.getByRole('button', { name: '글 메뉴' }));
  await fireEvent.press(screen.getByRole('button', { name: '삭제' }));
  expect(await screen.findByText('이 글을 삭제할까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getAllByRole('button', { name: '삭제' }).at(-1)!);
  await waitFor(() => expect(api.deleteCommunityPost).toHaveBeenCalledWith('p1'));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('신고로 가려진 내 글에는 다른 사람에게 보이지 않는다는 안내가 있다', async () => {
  communityPost.mockResolvedValue(post({ is_mine: true, status: 'hidden' }));
  await render(<CommunityPostScreen />);
  expect(await screen.findByText('신고가 접수되어 다른 사람에게는 보이지 않아요')).toBeOnTheScreen();
});

test('좋아요를 누르면 바로 채운 하트가 되고 서버 수로 맞춘다', async () => {
  communityPost.mockResolvedValue(post());
  (api.likeCommunityPost as jest.Mock).mockResolvedValue({ like_count: 4, liked_by_me: true });
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '좋아요 3' }));

  expect(api.likeCommunityPost).toHaveBeenCalledWith('p1', true);
  expect(await screen.findByTestId('liked-heart')).toBeOnTheScreen();
  expect(await screen.findByText('좋아요 4')).toBeOnTheScreen();
});

test('좋아요를 세 번 빨리 누르면 보내는 중엔 더 보내지 않고, 마지막 상태(누름)만 서버에 맞춘다', async () => {
  communityPost.mockResolvedValue(post());
  let release: (v: { like_count: number; liked_by_me: boolean }) => void = () => undefined;
  const like = api.likeCommunityPost as jest.Mock;
  like.mockReset();
  like.mockImplementationOnce(() => new Promise((r) => (release = r)));
  await render(<CommunityPostScreen />);
  const heart = await screen.findByRole('button', { name: '좋아요 3' });
  await fireEvent.press(heart);
  await fireEvent.press(await screen.findByRole('button', { name: '좋아요 4' }));
  await fireEvent.press(await screen.findByRole('button', { name: '좋아요 3' }));
  // 첫 요청이 끝나기 전에는 하나만 나간다.
  expect(like).toHaveBeenCalledTimes(1);
  await act(async () => release({ like_count: 4, liked_by_me: true }));
  // 마지막으로 원한 상태(누름)가 이미 보낸 것과 같아 더 보내지 않는다.
  expect(like).toHaveBeenCalledTimes(1);
  expect(await screen.findByText('좋아요 4')).toBeOnTheScreen();
});

test('댓글은 적어야 등록이 켜지고, 올리면 목록 끝에 붙는다', async () => {
  communityPost.mockResolvedValue(post());
  (api.createCommunityComment as jest.Mock).mockResolvedValue(comment({ id: 'c3', body: '저도 궁금해요', author_name: '나', is_mine: true }));
  await render(<CommunityPostScreen />);
  // 챌린지 댓글과 같은 Chat/Composer — 보낼 수 없으면 보내기를 그리지 않는다.
  await screen.findByPlaceholderText('댓글을 남겨 주세요');
  expect(screen.queryByRole('button', { name: '등록' })).not.toBeOnTheScreen();

  await fireEvent.changeText(screen.getByPlaceholderText('댓글을 남겨 주세요'), '저도 궁금해요');
  expect(screen.getByRole('button', { name: '등록' }).props['ph-label']).toBe('community_comment_send');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));

  await waitFor(() => expect(api.createCommunityComment).toHaveBeenCalledWith('p1', { body: '저도 궁금해요', request_id: expect.any(String) }));
  expect(await screen.findByText('저도 궁금해요')).toBeOnTheScreen();
  expect(screen.getByText('댓글 3')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('community_comment_create', { post_id: 'p1' });
});

test('로그인하지 않았으면 댓글 칸을 누를 때 로그인으로 보낸다', async () => {
  mockUser = null;
  communityPost.mockResolvedValue(post());
  await render(<CommunityPostScreen />);
  await fireEvent(await screen.findByPlaceholderText('댓글을 남겨 주세요'), 'focus');
  expect(mockRouter.push).toHaveBeenCalledWith('/login');
  mockUser = { id: 'me' };
});

test('지워진 글은 상태 화면과 목록으로 버튼을 보인다', async () => {
  communityPost.mockRejectedValue(Object.assign(new Error('gone'), { status: 404 }));
  await render(<CommunityPostScreen />);
  expect(await screen.findByText('지워졌거나 볼 수 없는 글이에요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '목록으로' }));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('내 댓글 ⋯ 은 삭제 하나이고, 확인하면 지우고 댓글 수를 줄인다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({ comments: [comment({ id: 'mine', body: '제 댓글', is_mine: true })], next_cursor: null });
  (api.deleteCommunityComment as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '댓글 메뉴' }));

  expect(menuLabels()).toEqual(['삭제']);
  await fireEvent.press(screen.getByRole('button', { name: '삭제' }));
  expect(await screen.findByText('이 댓글을 삭제할까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getAllByRole('button', { name: '삭제' }).at(-1)!);

  await waitFor(() => expect(api.deleteCommunityComment).toHaveBeenCalledWith('mine'));
  expect(screen.queryByText('제 댓글')).not.toBeOnTheScreen();
  expect(screen.getByText('댓글 1')).toBeOnTheScreen();
});

test('남의 댓글을 기타 사유와 설명으로 신고하고, 이미 신고했으면 그렇게 알린다', async () => {
  communityPost.mockResolvedValue(post());
  (api.reportCommunityContent as jest.Mock).mockRejectedValue(Object.assign(new Error('dup'), { status: 409 }));
  await render(<CommunityPostScreen />);
  await fireEvent.press((await screen.findAllByRole('button', { name: '댓글 메뉴' }))[0]);
  expect(menuLabels()).toEqual(['메시지 보내기', '신고하기', '이 사람 차단하기']);
  await fireEvent.press(screen.getByRole('button', { name: '신고하기' }));

  expect(await screen.findByText('이 댓글을 신고할까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('radio', { name: '기타' }));
  await fireEvent.changeText(screen.getByLabelText('무엇이 문제인지 알려 주세요 (선택)'), '  반복 도배  ');
  expect(screen.getByText('9 / 500')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '신고하기' }));

  await waitFor(() =>
    expect(api.reportCommunityContent).toHaveBeenCalledWith({ target_type: 'comment', target_id: 'c1', reason: 'other', detail: '반복 도배' }),
  );
  expect(await screen.findByText('이미 신고했어요.')).toBeOnTheScreen();
});

test('못 불러오면 다시 시도로 다시 받는다', async () => {
  communityPost.mockRejectedValueOnce(new Error('offline')).mockResolvedValue(post());
  await render(<CommunityPostScreen />);
  expect(await screen.findByText('글을 불러오지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('독백 2분 넘으면 감점인가요?')).toBeOnTheScreen();
});

test('댓글이 더 있으면 더 보기로 이어 받는다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments
    .mockResolvedValueOnce({ comments: [comment()], next_cursor: 'n1' })
    .mockResolvedValueOnce({ comments: [comment({ id: 'c9', body: '다음 쪽 댓글' })], next_cursor: null });
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '댓글 더 보기' }));
  expect(await screen.findByText('다음 쪽 댓글')).toBeOnTheScreen();
  expect(communityComments).toHaveBeenLastCalledWith('p1', 'n1');
  expect(screen.queryByRole('button', { name: '댓글 더 보기' })).not.toBeOnTheScreen();
});

const at = (minute: number) => new Date(Date.UTC(2026, 11, 20, 0, minute)).toISOString();
const bodies = () => screen.getAllByText(/^댓글 [가-힣]$/).map((node) => node.props.children);

test('댓글이 더 남았을 때 쓴 댓글은 「댓글 더 보기」 아래에 두고, 다 받으면 작성순 자리로 간다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments
    .mockResolvedValueOnce({ comments: [comment({ id: 'a', body: '댓글 가', created_at: at(1) })], next_cursor: 'n1' })
    .mockResolvedValueOnce({
      comments: [
        comment({ id: 'b', body: '댓글 나', created_at: at(2) }),
        comment({ id: 'z', body: '댓글 하', created_at: at(9), is_mine: true }),
      ],
      next_cursor: null,
    });
  (api.createCommunityComment as jest.Mock).mockResolvedValue(comment({ id: 'z', body: '댓글 하', created_at: at(9), is_mine: true }));
  await render(<CommunityPostScreen />);
  await screen.findByText('댓글 가');
  await fireEvent.changeText(screen.getByPlaceholderText('댓글을 남겨 주세요'), '댓글 하');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));
  await screen.findByText('댓글 하');
  const order = screen.getAllByText(/^댓글 (가|하|더 보기)$/).map((node) => node.props.children);
  expect(order).toEqual(['댓글 가', '댓글 더 보기', '댓글 하']);

  await fireEvent.press(screen.getByRole('button', { name: '댓글 더 보기' }));
  await screen.findByText('댓글 나');
  expect(bodies()).toEqual(['댓글 가', '댓글 나', '댓글 하']);
});

test('다른 화면에 갔다 와도 펼쳐 둔 댓글이 그대로이고, 다시 받기가 실패해도 글을 치우지 않는다', async () => {
  communityPost.mockResolvedValue(post());
  const first = { comments: [comment({ id: 'a', body: '댓글 가', created_at: at(1) })], next_cursor: 'n1' };
  const second = { comments: [comment({ id: 'b', body: '댓글 나', created_at: at(2) })], next_cursor: null };
  communityComments.mockImplementation(async (_id: string, cursor?: string) => (cursor ? second : first));
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '댓글 더 보기' }));
  await screen.findByText('댓글 나');

  await act(async () => mockFocus.current?.());
  expect(communityPost).toHaveBeenCalledTimes(2);
  expect(bodies()).toEqual(['댓글 가', '댓글 나']);

  communityPost.mockRejectedValue(new Error('offline'));
  await act(async () => mockFocus.current?.());
  expect(communityPost).toHaveBeenCalledTimes(3);
  expect(bodies()).toEqual(['댓글 가', '댓글 나']);
  expect(screen.queryByText('글을 불러오지 못했어요')).not.toBeOnTheScreen();

  communityPost.mockRejectedValue(Object.assign(new Error('gone'), { status: 404 }));
  await act(async () => mockFocus.current?.());
  expect(screen.queryByText('댓글 가')).not.toBeOnTheScreen();
});

test('사진은 본문 아래에 차례대로 놓이고, 누르면 전체 화면으로 본다', async () => {
  communityPost.mockResolvedValue(
    post({
      images: [
        { id: 'i1', url: 'https://cdn.test/1.jpg' },
        { id: 'i2', url: 'https://cdn.test/2.jpg' },
      ],
    }),
  );
  await render(<CommunityPostScreen />);
  expect(await screen.findAllByTestId('post-image')).toHaveLength(2);
  expect(screen.queryByTestId('viewer-image')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('imagebutton', { name: '사진 2, 크게 보기' }));
  // 누른 사진부터 연다.
  const shown = await screen.findAllByTestId('viewer-image');
  expect(shown[0].props.source).toEqual([{ uri: 'https://cdn.test/2.jpg', cacheKey: 'https://cdn.test/2.jpg' }]);
  expect(logEvent).toHaveBeenCalledWith('community_image_view', { index: 1 });
  await fireEvent.press(screen.getByRole('button', { name: '닫기' }));
  await waitFor(() => expect(screen.queryByTestId('viewer-image')).not.toBeOnTheScreen());
});

test('글·댓글 작성자 이름을 누르면 그 사람과의 메시지 대화로 간다(시트·팝업 없이), 내 이름은 눌리지 않는다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [comment(), comment({ id: 'mine', body: '제 댓글', author_name: '나', author: { id: 'me', nickname: null, alias: null }, is_mine: true })],
    next_cursor: null,
  });
  await render(<CommunityPostScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '하늘에게 메시지 보내기' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith({
    pathname: '/messages/[id]',
    params: { id: 'new', userId: 'u-sky', postId: 'p1', from: 'post' },
  });
  await fireEvent.press(screen.getByRole('button', { name: '달빛에게 메시지 보내기' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith({
    pathname: '/messages/[id]',
    params: { id: 'new', userId: 'u-moon', postId: 'p1', from: 'comment' },
  });
  expect(screen.queryByRole('button', { name: '나에게 메시지 보내기' })).not.toBeOnTheScreen();
  expect(screen.queryByTestId('anchored-menu')).not.toBeOnTheScreen();
});

test('게스트(403 member_only)는 회원 전용 안내와 목록으로 버튼을 본다', async () => {
  communityPost.mockRejectedValue(Object.assign(new Error('member'), { status: 403, code: 'member_only' }));
  await render(<CommunityPostScreen />);
  expect(await screen.findByText('게시판은 회원만 이용할 수 있어요.')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '목록으로' }));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('남의 글 메뉴의 「메시지 보내기」는 그 작성자와의 1:1 메시지를 연다(12/2 에타 쪽지처럼)', async () => {
  communityPost.mockResolvedValue(post());
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '글 메뉴' }));
  await fireEvent.press(screen.getByRole('button', { name: '메시지 보내기' }));
  expect(mockRouter.push).toHaveBeenCalledWith(expect.objectContaining({ pathname: '/messages/[id]', params: expect.objectContaining({ id: 'new', from: 'post' }) }));
});

test('대사에 묶인 글은 원래 대사를 보여 주고 대사 상세·대사 이야기로 이어 준다(SOMA-1308)', async () => {
  communityPost.mockResolvedValue(post({ challenge: { id: 'ch-1', line: '가지 마.', work: '창작', character: null } }));
  await render(<CommunityPostScreen />);

  expect(await screen.findByText('이 대사에 대한 글 · “가지 마.”')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('원래 대사 보기'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/challenge-detail', params: { id: 'ch-1' } });
  await fireEvent.press(screen.getByText('이 대사 이야기 모두 보기'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/community-line', params: { id: 'ch-1' } });
});

test('대사에 묶이지 않은 글에는 대사 줄이 없다(SOMA-1308)', async () => {
  communityPost.mockResolvedValue(post());
  await render(<CommunityPostScreen />);

  expect(await screen.findByText('독백 2분 넘으면 감점인가요?')).toBeOnTheScreen();
  expect(screen.queryByText('원래 대사 보기')).not.toBeOnTheScreen();
});

test('댓글 아래에 답글이 작성순으로 한 단계 들여 보이고, 상위 댓글이 지워진 자리는 내용 없이 안내만 한다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [
      comment({ id: 'a', body: '상위 댓글' }),
      comment({ id: 'b', body: '다른 댓글' }),
      comment({ id: 'a1', body: '첫 답글', parent_comment_id: 'a' }),
      comment({ id: 'gone', body: '삭제된 댓글입니다', placeholder: true, author: { id: null, nickname: null, alias: null }, author_name: null }),
      comment({ id: 'g1', body: '남은 답글', parent_comment_id: 'gone' }),
    ],
    next_cursor: null,
  });
  await render(<CommunityPostScreen />);
  await screen.findByText('상위 댓글');

  const texts = screen.getAllByText(/상위 댓글|다른 댓글|첫 답글|삭제된 댓글입니다|남은 답글/).map((n) => n.props.children);
  expect(texts).toEqual(['상위 댓글', '첫 답글', '다른 댓글', '삭제된 댓글입니다', '남은 답글']);
  expect(screen.getAllByTestId('comment-reply')).toHaveLength(2);
  expect(screen.getByTestId('comment-placeholder')).toBeOnTheScreen();
  // 빈자리에는 답글 버튼이 없다(답글 4개 + 일반 2개 = 5줄 중 빈자리 제외).
  expect(screen.getAllByRole('button', { name: /답글 달기/ })).toHaveLength(4);
});

test('답글 달기를 누르면 누구에게 답하는지 보이고, 등록하면 parent_comment_id 와 함께 보낸다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({ comments: [comment({ id: 'a', body: '상위 댓글' })], next_cursor: null });
  (api.createCommunityComment as jest.Mock).mockResolvedValue(
    comment({ id: 'r1', body: '답이에요', parent_comment_id: 'a', author_name: '나', is_mine: true }),
  );
  await render(<CommunityPostScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '달빛의 댓글에 답글 달기' }));
  expect(screen.getByText('달빛님에게 답글')).toBeOnTheScreen();

  await fireEvent.changeText(screen.getByPlaceholderText('댓글을 남겨 주세요'), '답이에요');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));
  await waitFor(() => expect(api.createCommunityComment).toHaveBeenCalledWith('p1', { body: '답이에요', parent_comment_id: 'a', request_id: expect.any(String) }));
  expect(await screen.findByTestId('comment-reply')).toBeOnTheScreen();
  expect(screen.queryByText('달빛님에게 답글')).not.toBeOnTheScreen();
});

test('답글이 남은 상위 댓글을 지우면 빈자리로 남고 답글은 그대로다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [comment({ id: 'mine', body: '제 댓글', is_mine: true }), comment({ id: 'r', body: '답글이에요', parent_comment_id: 'mine' })],
    next_cursor: null,
  });
  (api.deleteCommunityComment as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await fireEvent.press((await screen.findAllByRole('button', { name: '댓글 메뉴' }))[0]);
  await fireEvent.press(screen.getByRole('button', { name: '삭제' }));
  await fireEvent.press(screen.getAllByRole('button', { name: '삭제' }).at(-1)!);

  await waitFor(() => expect(api.deleteCommunityComment).toHaveBeenCalledWith('mine'));
  expect(screen.queryByText('제 댓글')).not.toBeOnTheScreen();
  expect(screen.getByTestId('comment-placeholder')).toBeOnTheScreen();
  expect(screen.getByText('답글이에요')).toBeOnTheScreen();
});

test('알림으로 들어오면 그 댓글을 강조하고, 다음 쪽에 있으면 찾을 때까지 받아 온다', async () => {
  mockParams = { id: 'p1', commentId: 'target' };
  communityPost.mockResolvedValue(post());
  communityComments
    .mockResolvedValueOnce({ comments: [comment({ id: 'a', body: '첫 쪽 댓글' })], next_cursor: 'next' })
    .mockResolvedValueOnce({ comments: [comment({ id: 'target', body: '알림 댓글', parent_comment_id: 'a' })], next_cursor: null });
  try {
    await render(<CommunityPostScreen />);
    expect(await screen.findByText('알림 댓글')).toBeOnTheScreen();
    expect(communityComments).toHaveBeenCalledWith('p1', 'next');
  } finally {
    mockParams = { id: 'p1' };
  }
});

const input = () => screen.getByPlaceholderText('댓글을 남겨 주세요');
const replyTo = (name: string) => fireEvent.press(screen.getByRole('button', { name: `${name}의 댓글에 답글 달기` }));
/** 원댓글(달빛) 하나와 거기 달린 답글 둘(서아·민재). */
const threadWithReplies = async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [
      comment({ id: 'a', body: '상위 댓글' }),
      comment({ id: 'a1', body: '서아 답글', author_name: '서아', author: { id: 'u-a1', nickname: null, alias: null }, parent_comment_id: 'a' }),
      comment({ id: 'a2', body: '민재 답글', author_name: '민재', author: { id: 'u-a2', nickname: null, alias: null }, parent_comment_id: 'a' }),
    ],
    next_cursor: null,
  });
  await render(<CommunityPostScreen />);
  await screen.findByText('상위 댓글');
};

test('답글에 답하면 입력칸에 @이름이 들어가고, 그것만으로는 보내기가 켜지지 않는다', async () => {
  await threadWithReplies();
  (api.createCommunityComment as jest.Mock).mockResolvedValue(comment({ id: 'r', body: '@서아 저도요', parent_comment_id: 'a' }));
  await replyTo('서아');
  expect(input().props.value).toBe('@서아 ');
  expect(screen.queryByRole('button', { name: '등록' })).not.toBeOnTheScreen();

  await fireEvent.changeText(input(), '@서아 저도요');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));
  await waitFor(() => expect(api.createCommunityComment).toHaveBeenCalledWith('p1', { body: '@서아 저도요', parent_comment_id: 'a1', request_id: expect.any(String) }));
  await waitFor(() => expect(input().props.value).toBe(''));
});

test('원댓글에 답하면 @이름을 넣지 않는다', async () => {
  await threadWithReplies();
  await replyTo('달빛');
  expect(screen.getByText('달빛님에게 답글')).toBeOnTheScreen();
  expect(input().props.value).toBe('');
});

test('쓰던 글은 두고 답할 상대를 바꾸면 @이름만 바뀌고, 취소하면 @이름만 빠진다', async () => {
  await threadWithReplies();
  await fireEvent.changeText(input(), '저도 궁금해요');
  await replyTo('서아');
  expect(input().props.value).toBe('@서아 저도 궁금해요');
  await replyTo('민재');
  expect(input().props.value).toBe('@민재 저도 궁금해요');
  await fireEvent.press(screen.getByRole('button', { name: '답글 취소' }));
  expect(input().props.value).toBe('저도 궁금해요');
  expect(screen.queryByText('민재님에게 답글')).not.toBeOnTheScreen();
});

test('답하려던 내 답글을 지우면 답글 표시와 @이름만 사라진다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [
      comment({ id: 'a', body: '상위 댓글' }),
      comment({ id: 'mine', body: '내 답글', author_name: '나', is_mine: true, parent_comment_id: 'a' }),
    ],
    next_cursor: null,
  });
  (api.deleteCommunityComment as jest.Mock).mockResolvedValue(undefined);
  await render(<CommunityPostScreen />);
  await screen.findByText('내 답글');
  await replyTo('나');
  await fireEvent.changeText(input(), '@나 덧붙이면');
  await fireEvent.press(screen.getAllByRole('button', { name: '댓글 메뉴' })[1]);
  await fireEvent.press(screen.getByRole('button', { name: '삭제' }));
  await fireEvent.press(screen.getAllByRole('button', { name: '삭제' }).at(-1)!);
  await waitFor(() => expect(input().props.value).toBe('덧붙이면'));
  expect(screen.queryByText('나님에게 답글')).not.toBeOnTheScreen();
});

test('답글 달기를 누르면 입력칸이 선택되고, 키보드로 목록이 줄어도 누른 댓글이 보이게 스크롤한다', async () => {
  const focus = jest.spyOn(TextInput.prototype as unknown as { focus: () => void }, 'focus');
  const scrollTo = jest.spyOn(ScrollView.prototype as unknown as { scrollTo: (to: object) => void }, 'scrollTo');
  await threadWithReplies();
  const layout = (y: number, height: number) => ({ nativeEvent: { layout: { x: 0, y, width: 390, height } } });
  await fireEvent(screen.getAllByTestId('comment-reply')[1], 'layout', layout(520, 80));
  const list = screen.getByTestId('community-post-scroll');
  await fireEvent(list, 'layout', layout(0, 700));
  expect(scrollTo).not.toHaveBeenCalled();

  await replyTo('민재');
  expect(focus).toHaveBeenCalled();
  await fireEvent(list, 'layout', layout(0, 350));
  expect(scrollTo).toHaveBeenLastCalledWith({ y: 250, animated: true });

  // 사용자가 직접 스크롤한 뒤에는 되돌리지 않는다.
  scrollTo.mockClear();
  await fireEvent(list, 'scrollBeginDrag');
  await fireEvent(list, 'layout', layout(0, 320));
  expect(scrollTo).not.toHaveBeenCalled();
});

test('댓글을 익명으로 올리면 미리 표시가 보이고 anonymous 를 보낸다', async () => {
  communityPost.mockResolvedValue(post());
  (api.createCommunityComment as jest.Mock).mockResolvedValue(comment({ id: 'c4', body: '익명 댓글', author_name: '익명1', is_mine: true, anonymous: true }));
  await render(<CommunityPostScreen />);
  await screen.findByPlaceholderText('댓글을 남겨 주세요');

  expect(screen.getByText('프로필 이름으로 보여요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('checkbox', { name: '익명으로 올리기' }));
  expect(screen.getByText('다른 사람에게는 「익명」 뒤에 번호가 붙어 보여요. 이 글에서는 같은 번호로 보여요.')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByPlaceholderText('댓글을 남겨 주세요'), '익명 댓글');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));

  await waitFor(() => expect(api.createCommunityComment).toHaveBeenCalledWith('p1', { body: '익명 댓글', anonymous: true, request_id: expect.any(String) }));
  // 올린 뒤에는 실제로 받은 이름(익명1)이 다음 미리 표시가 된다.
  expect(await screen.findByText('다른 사람에게는 「익명1」으로 보여요. 이름과 사진은 보이지 않아요.')).toBeOnTheScreen();
});

test('익명으로 답글을 달면 답할 댓글과 anonymous 를 함께 보내고, 익명 댓글의 이름으로 답할 상대를 보인다', async () => {
  communityPost.mockResolvedValue(post());
  communityComments.mockResolvedValue({
    comments: [
      comment({ id: 'a', body: '상위 댓글' }),
      comment({ id: 'a1', body: '익명 답글', anonymous: true, author_name: '익명2', author: { id: null, alias: '익명2', nickname: null }, parent_comment_id: 'a' }),
    ],
    next_cursor: null,
  });
  (api.createCommunityComment as jest.Mock).mockResolvedValue(
    comment({ id: 'r', body: '@익명2 저도요', anonymous: true, author_name: '익명3', is_mine: true, parent_comment_id: 'a' }),
  );
  await render(<CommunityPostScreen />);
  await screen.findByText('익명 답글');
  await replyTo('익명2');
  expect(screen.getByText('익명2님에게 답글')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('checkbox', { name: '익명으로 올리기' }));
  await fireEvent.changeText(input(), '@익명2 저도요');
  await fireEvent.press(screen.getByRole('button', { name: '등록' }));

  await waitFor(() =>
    expect(api.createCommunityComment).toHaveBeenCalledWith('p1', { body: '@익명2 저도요', parent_comment_id: 'a1', anonymous: true, request_id: expect.any(String) }),
  );
});

test('답을 못 받은 댓글을 다시 보내면 같은 요청 id 이고, 그사이 목록에 보였으면 한 번만 보인다', async () => {
  const sent = comment({ id: 'c7', body: '댓글 가', is_mine: true });
  communityPost.mockResolvedValue(post());
  (api.createCommunityComment as jest.Mock).mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce(sent).mockResolvedValueOnce({ ...sent, id: 'c8' });
  await render(<CommunityPostScreen />);
  const write = async () => {
    await fireEvent.changeText(screen.getByPlaceholderText('댓글을 남겨 주세요'), '댓글 가');
    await fireEvent.press(screen.getByRole('button', { name: '등록' }));
  };
  await screen.findByPlaceholderText('댓글을 남겨 주세요');
  await write();
  expect(await screen.findByText('댓글을 올리지 못했어요.')).toBeOnTheScreen();

  communityComments.mockResolvedValue({ comments: [sent], next_cursor: null });
  communityPost.mockResolvedValue(post({ comment_count: 1 }));
  await act(async () => mockFocus.current?.());
  await write();
  await waitFor(() => expect(api.createCommunityComment).toHaveBeenCalledTimes(2));
  expect(screen.getAllByText('댓글 가')).toHaveLength(1);
  expect(screen.getByText('댓글 1')).toBeOnTheScreen();

  // 올라간 뒤 같은 말을 또 쓰면 새 댓글이다.
  await write();
  await waitFor(() => expect(screen.getAllByText('댓글 가')).toHaveLength(2));
  const [first, again, next] = (api.createCommunityComment as jest.Mock).mock.calls.map(([, body]) => body.request_id);
  expect(again).toBe(first);
  expect(next).not.toBe(first);
});
