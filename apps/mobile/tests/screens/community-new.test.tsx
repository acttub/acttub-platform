import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Linking } from 'react-native';

import CommunityNewScreen from '@/app/community-new';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';

const mockRouter = { back: jest.fn(), push: jest.fn(), replace: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
const mockNavigation = { setOptions: jest.fn() };
jest.mock('expo-router/react-navigation', () => ({ useNavigation: () => mockNavigation, usePreventRemove: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    communityCategories: jest.fn(),
    communityPost: jest.fn(),
    createCommunityPost: jest.fn(),
    createPartnerRecruitment: jest.fn(),
    updateCommunityPost: jest.fn(),
  },
}));

jest.mock('@/lib/community-image-picker', () => ({
  pickCommunityImages: jest.fn(),
  uploadPickedImage: jest.fn(),
  discardPickedImages: jest.fn(),
}));

// eslint-disable-next-line @typescript-eslint/no-require-imports
const picker = require('@/lib/community-image-picker') as {
  pickCommunityImages: jest.Mock;
  uploadPickedImage: jest.Mock;
  discardPickedImages: jest.Mock;
};
const createPost = api.createCommunityPost as jest.Mock;
const createRecruit = api.createPartnerRecruitment as jest.Mock;
const CATEGORIES = [
  { slug: 'free', name: '자유' },
  { slug: 'question', name: '질문' },
  { slug: 'promo', name: '홍보' },
];

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = {};
  (api.communityCategories as jest.Mock).mockResolvedValue({ categories: CATEGORIES });
});

/** 지금 화면이 나가기를 막고 있는가와, 막혔을 때 불리는 콜백(뒤로 버튼·안드로이드 뒤로 키가 같은 길로 온다). */
const preventRemove = () => (jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock).mock.lastCall as [boolean, (event: { repeat: () => void }) => void];
const leave = async () => {
  const repeat = jest.fn();
  await act(async () => preventRemove()[1]({ repeat }));
  return repeat;
};
const submit = () => screen.getByRole('button', { name: '올리기' });
const fill = async (body = '입시 독백 시간이 애매해서 질문드려요.') => {
  await fireEvent.press(await screen.findByRole('radio', { name: '질문' }));
  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '독백 2분 넘으면 감점인가요?');
  await fireEvent.changeText(screen.getByLabelText('내용'), body);
};

test('분류·제목·내용을 다 채워야 올리기가 켜지고, 올리면 그 글로 간다', async () => {
  createPost.mockResolvedValue({ id: 'p9' });
  await render(<CommunityNewScreen />);

  expect(screen.getByText('글쓰기')).toBeOnTheScreen();
  // 「어떤 글인가요?」 줄은 없고, 분류는 자유·질문·홍보 셋이며 자유가 골라진 채로 연다(11/2 폰 QA).
  expect(screen.queryByText('어떤 글인가요?')).not.toBeOnTheScreen();
  expect(await screen.findByRole('radio', { name: '홍보' })).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '자유', selected: true })).toBeOnTheScreen();
  expect(screen.getByText('전화번호·카톡 ID 같은 연락처는 올릴 수 없어요')).toBeOnTheScreen();
  expect(screen.getByText('0 / 2,000')).toBeOnTheScreen();
  expect(submit()).toBeDisabled();

  await fill();
  expect(screen.getByText('21 / 2,000')).toBeOnTheScreen();
  expect(submit()).toBeEnabled();
  await fireEvent.press(submit());

  await waitFor(() =>
    expect(createPost).toHaveBeenCalledWith({
      request_id: expect.any(String),
      category_slug: 'question',
      title: '독백 2분 넘으면 감점인가요?',
      body: '입시 독백 시간이 애매해서 질문드려요.',
      image_ids: [],
    }),
  );
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p9' } });
  expect(logEvent).toHaveBeenCalledWith('community_post_create', { category: 'question', images: 0, from: 'board', kind: 'none' });
});

test('연습 완료에서 온 상대역 글은 미리 채워져 열리고, 메시지 안내를 보이며, 올리면 from·kind 를 남기고 그 글로 간다(SOMA-1054)', async () => {
  createPost.mockResolvedValue({ id: 'p7' });
  createRecruit.mockResolvedValue({ id: 'p7' });
  mockParams = {
    category: 'free',
    title: '[상대역 구함] 갈매기 · 니나',
    body: '같이 리딩할 상대역을 구해요.\n작품: 갈매기\n제 배역: 니나',
    from: 'reading_done',
    kind: 'partner',
  };
  await render(<CommunityNewScreen />);

  expect(await screen.findByRole('radio', { name: '자유', selected: true })).toBeOnTheScreen();
  expect(screen.getByLabelText('제목')).toHaveDisplayValue('[상대역 구함] 갈매기 · 니나');
  expect(screen.getByText('글을 보고 메시지로 연락이 와요')).toBeOnTheScreen();
  // 손대지 않은 채로 나가면 버릴지 묻지 않는다.
  await fireEvent.press(screen.getByLabelText('뒤로'));
  expect(screen.queryByText('쓰던 글을 지울까요?')).not.toBeOnTheScreen();
  expect(mockRouter.back).toHaveBeenCalled();

  // 상대역 구하기에서 온 글은 모집 글로 열린다(SOMA-1309) — 필요한 역할·시간대·연습 방식을 확인하고 올린다.
  await fireEvent.changeText(screen.getByLabelText('내용'), `${mockParams.body}\n주말 저녁 영상통화`);
  await fireEvent.changeText(await screen.findByLabelText('필요한 역할'), '니나 상대역(트레플레프)');
  await fireEvent.changeText(screen.getByLabelText('가능한 시간대'), '주말 저녁');
  await fireEvent.press(screen.getByRole('radio', { name: '온라인' }));
  await fireEvent.press(submit());
  await waitFor(() =>
    expect(createRecruit).toHaveBeenCalledWith({
      request_id: expect.any(String),
      title: '[상대역 구함] 갈매기 · 니나',
      body: '같이 리딩할 상대역을 구해요.\n작품: 갈매기\n제 배역: 니나\n주말 저녁 영상통화',
      roles: '니나 상대역(트레플레프)',
      time_slots: '주말 저녁',
      practice_mode: 'online',
    }),
  );
  expect(createPost).not.toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('community_post_create', {
    category: 'free',
    images: 0,
    from: 'reading_done',
    kind: 'partner',
    recruit: true,
  });
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p7' } });
});

test('물어보기로 온 글은 질문 칸으로 열리고 메시지 안내는 없다(SOMA-1054)', async () => {
  mockParams = { category: 'question', title: '“여기서 쉬어요” 질문', body: '대사: “여기서 쉬어요”\n', from: 'challenge_done', kind: 'question' };
  await render(<CommunityNewScreen />);

  expect(await screen.findByRole('radio', { name: '질문', selected: true })).toBeOnTheScreen();
  expect(screen.getByLabelText('제목 (선택)')).toHaveDisplayValue('“여기서 쉬어요” 질문');
  expect(screen.queryByText('글을 보고 메시지로 연락이 와요')).not.toBeOnTheScreen();
});

test('연락처가 든 글(422 community_contact_info)은 내용 칸 아래에 한 줄로 알린다', async () => {
  // 서버 실제 응답 422 {"detail":"community_contact_info"} 을 api-request 가 바꾼 모양.
  createPost.mockRejectedValue(new ApiError(422, '입력값을 확인해 주세요.', 'community_contact_info', 'community_contact_info'));
  await render(<CommunityNewScreen />);
  await fill('같이 맞춰 보실 분 연락 주세요. 카톡 acting_00');
  await fireEvent.press(submit());

  expect(await screen.findByText('연락처는 올릴 수 없어요. 지우고 다시 올려 주세요.')).toBeOnTheScreen();
  expect(screen.queryByText('글을 올리지 못했어요. 잠시 후 다시 올려 주세요.')).not.toBeOnTheScreen();
  // 고치기 시작하면 안내가 사라진다.
  await fireEvent.changeText(screen.getByLabelText('내용'), '같이 맞춰 보실 분 댓글 주세요.');
  expect(screen.queryByText('연락처는 올릴 수 없어요. 지우고 다시 올려 주세요.')).not.toBeOnTheScreen();
});

test('그 밖의 실패는 버튼 위에 한 줄로 알린다', async () => {
  createPost.mockRejectedValue(Object.assign(new Error('boom'), { status: 500 }));
  await render(<CommunityNewScreen />);
  await fill();
  await fireEvent.press(submit());
  expect(await screen.findByText('글을 올리지 못했어요. 잠시 후 다시 올려 주세요.')).toBeOnTheScreen();
});

test('제목 없이 본문만으로 올린다', async () => {
  createPost.mockResolvedValue({ id: 'new1' });
  await render(<CommunityNewScreen />);
  await fireEvent.changeText(screen.getByLabelText('내용'), '오늘 독백 연습 팁 있나요');
  await fireEvent.press(submit());
  await waitFor(() =>
    expect(createPost).toHaveBeenCalledWith(expect.objectContaining({ title: '', body: '오늘 독백 연습 팁 있나요' })),
  );
});

test('id 가 있으면 내 글을 불러와 고치고, 분류는 바꾸지 않는다', async () => {
  mockParams = { id: 'p1' };
  (api.communityPost as jest.Mock).mockResolvedValue({
    id: 'p1',
    category_slug: 'free',
    category_name: '자유',
    title: '연습실 구하는 팁',
    body: '조용한 곳을 찾고 있어요',
  });
  (api.updateCommunityPost as jest.Mock).mockResolvedValue({ id: 'p1' });
  await render(<CommunityNewScreen />);

  expect(screen.getByText('글 수정')).toBeOnTheScreen();
  expect(await screen.findByDisplayValue('연습실 구하는 팁')).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '자유' })).toBeSelected();
  expect(screen.getByRole('radio', { name: '질문' })).toBeDisabled();

  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '연습실 구하는 팁 있나요');
  await fireEvent.press(screen.getByRole('button', { name: '저장하기' }));
  await waitFor(() =>
    expect(api.updateCommunityPost).toHaveBeenCalledWith('p1', { title: '연습실 구하는 팁 있나요', body: '조용한 곳을 찾고 있어요', image_ids: [] }),
  );
  expect(mockRouter.back).toHaveBeenCalled();
});

/** 올리기를 손으로 끝내는 대역 — uri 마다 resolve/reject 를 쥐고 있다. */
function controlledUploads() {
  const pending = new Map<string, { resolve: (id: string) => void; reject: (e: Error) => void }>();
  picker.uploadPickedImage.mockImplementation(
    (uri: string) =>
      new Promise<string>((resolve, reject) => {
        pending.set(uri, { resolve, reject });
      }),
  );
  return pending;
}

test('사진을 여러 장 고르면 바로 올리기 시작하고, 다 올라가야 올리기가 켜지며 id 를 순서대로 싣는다', async () => {
  const pending = controlledUploads();
  picker.pickCommunityImages.mockResolvedValue({ kind: 'picked', uris: ['file:///a.jpg', 'file:///b.jpg'] });
  createPost.mockResolvedValue({ id: 'p9' });
  await render(<CommunityNewScreen />);
  await fill();
  expect(screen.getByRole('button', { name: '사진 더하기, 0/5' })).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '사진 더하기, 0/5' }));
  expect(picker.pickCommunityImages).toHaveBeenCalledWith(5);
  expect(await screen.findAllByText('올리는 중')).toHaveLength(2);
  expect(screen.getByText('사진 2/5')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '사진 올리는 중…' })).toBeDisabled();
  expect(logEvent).toHaveBeenCalledWith('community_image_add', { count: 2 });

  await act(async () => {
    pending.get('file:///b.jpg')!.resolve('img-b');
    pending.get('file:///a.jpg')!.resolve('img-a');
  });
  expect(screen.queryByText('올리는 중')).not.toBeOnTheScreen();
  await fireEvent.press(submit());
  await waitFor(() => expect(createPost).toHaveBeenCalledWith(expect.objectContaining({ image_ids: ['img-a', 'img-b'] })));
});

test('5장을 넘겨 고르면 앞에서 5장만 받고 나머지 복사본은 지운다', async () => {
  controlledUploads();
  const uris = [1, 2, 3, 4, 5, 6, 7].map((n) => `file:///${n}.jpg`);
  picker.pickCommunityImages.mockResolvedValue({ kind: 'picked', uris });
  await render(<CommunityNewScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '사진 더하기, 0/5' }));

  expect(await screen.findByText('사진 5/5')).toBeOnTheScreen();
  expect(picker.uploadPickedImage).toHaveBeenCalledTimes(5);
  expect(picker.discardPickedImages).toHaveBeenCalledWith(['file:///6.jpg', 'file:///7.jpg']);
  expect(screen.getByRole('button', { name: '사진 더하기, 5/5' })).toBeDisabled();
});

test('실패한 사진은 빨간 테두리로 남아 올리기를 막고, 눌러 다시 올리거나 x 로 뺄 수 있다', async () => {
  const pending = controlledUploads();
  picker.pickCommunityImages.mockResolvedValue({ kind: 'picked', uris: ['file:///a.jpg'] });
  await render(<CommunityNewScreen />);
  await fill();
  await fireEvent.press(screen.getByRole('button', { name: '사진 더하기, 0/5' }));
  await act(async () => {
    pending.get('file:///a.jpg')!.reject(new Error('put failed'));
  });

  expect(screen.getByTestId('draft-image-failed')).toBeOnTheScreen();
  expect(screen.getByText('올리지 못한 사진이 있어요. 사진을 눌러 다시 올리거나 빼 주세요.')).toBeOnTheScreen();
  expect(submit()).toBeDisabled();

  await fireEvent.press(screen.getByRole('button', { name: '사진 1, 올리지 못했어요. 다시 올리기' }));
  expect(picker.uploadPickedImage).toHaveBeenCalledTimes(2);
  await act(async () => {
    pending.get('file:///a.jpg')!.resolve('img-a');
  });
  expect(screen.getByTestId('draft-image-done')).toBeOnTheScreen();
  expect(submit()).toBeEnabled();

  await fireEvent.press(screen.getByRole('button', { name: '사진 1 빼기' }));
  expect(screen.queryByTestId('draft-image-done')).not.toBeOnTheScreen();
  expect(screen.getByText('사진 0/5')).toBeOnTheScreen();
});

test('사진 접근이 막혀 있으면 설정 열기를 안내한다', async () => {
  picker.pickCommunityImages.mockResolvedValue({ kind: 'blocked' });
  const openSettings = jest.spyOn(Linking, 'openSettings').mockResolvedValue(undefined);
  await render(<CommunityNewScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '사진 더하기, 0/5' }));

  expect(await screen.findByText('사진 접근이 꺼져 있어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '설정 열기' }));
  expect(openSettings).toHaveBeenCalled();
});

test('사진 수 초과(400 too_many_images)는 버튼 위에 알린다', async () => {
  createPost.mockRejectedValue(Object.assign(new Error('too many'), { status: 400, code: 'too_many_images' }));
  await render(<CommunityNewScreen />);
  await fill();
  await fireEvent.press(submit());
  expect(await screen.findByText('사진은 5장까지 붙일 수 있어요.')).toBeOnTheScreen();
});

test('고치는 글은 기존 사진을 보여 주고, 빼면 남은 사진 id 만 보낸다', async () => {
  mockParams = { id: 'p1' };
  (api.communityPost as jest.Mock).mockResolvedValue({
    id: 'p1',
    category_slug: 'free',
    category_name: '자유',
    title: '연습실 구하는 팁',
    body: '조용한 곳을 찾고 있어요',
    images: [
      { id: 'i1', url: 'https://cdn.test/1.jpg' },
      { id: 'i2', url: 'https://cdn.test/2.jpg' },
    ],
  });
  (api.updateCommunityPost as jest.Mock).mockResolvedValue({ id: 'p1' });
  await render(<CommunityNewScreen />);

  expect(await screen.findByText('사진 2/5')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '사진 1 빼기' }));
  await fireEvent.press(screen.getByRole('button', { name: '저장하기' }));
  await waitFor(() =>
    expect(api.updateCommunityPost).toHaveBeenCalledWith('p1', { title: '연습실 구하는 팁', body: '조용한 곳을 찾고 있어요', image_ids: ['i2'] }),
  );
});

// 뒤로 버튼, 안드로이드 뒤로 키, iOS 밀어서 나가기를 같은 규칙으로 막는다(use-discard-guard).
test('쓰던 글이 있으면 버릴지 묻고, 취소하면 남고 지우기를 누르면 나간다', async () => {
  await render(<CommunityNewScreen />);
  await screen.findByRole('radio', { name: '질문' });
  expect(preventRemove()[0]).toBe(false);
  expect(mockNavigation.setOptions).toHaveBeenLastCalledWith({ gestureEnabled: true });
  await fill();
  expect(preventRemove()[0]).toBe(true);
  expect(mockNavigation.setOptions).toHaveBeenLastCalledWith({ gestureEnabled: false });

  const stayed = await leave();
  expect(await screen.findByText('쓰던 글을 지울까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '취소' }));
  expect(stayed).not.toHaveBeenCalled();

  const left = await leave();
  await fireEvent.press(await screen.findByRole('button', { name: '지우기' }));
  expect(left).toHaveBeenCalledTimes(1);
});

test('고치던 글도 바꾼 것이 있으면 묻고, 저장한 뒤에는 묻지 않는다', async () => {
  mockParams = { id: 'p1' };
  (api.communityPost as jest.Mock).mockResolvedValue({ id: 'p1', category_slug: 'free', category_name: '자유', title: '제목', body: '처음 글', images: [] });
  (api.updateCommunityPost as jest.Mock).mockResolvedValue({ id: 'p1' });
  await render(<CommunityNewScreen />);
  expect(await screen.findByDisplayValue('처음 글')).toBeOnTheScreen();
  expect(preventRemove()[0]).toBe(false);

  await fireEvent.changeText(screen.getByLabelText('내용'), '고친 글');
  expect(preventRemove()[0]).toBe(true);
  await leave();
  expect(await screen.findByText('쓰던 글을 지울까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '취소' }));

  await fireEvent.press(screen.getByRole('button', { name: '저장하기' }));
  await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
  const repeat = await leave();
  expect(repeat).toHaveBeenCalledTimes(1);
  expect(screen.queryByText('쓰던 글을 지울까요?')).not.toBeOnTheScreen();
});

test('대사 이야기에서 연 글은 그 챌린지 id 로 묶어 올리고, 어느 대사인지 보여 준다(SOMA-1308)', async () => {
  createPost.mockResolvedValue({ id: 'p5' });
  mockParams = { category: 'question', challengeId: 'ch-1', line: '가지 마.' };
  await render(<CommunityNewScreen />);

  expect(screen.getByText('이 대사에 대한 글 · “가지 마.”')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText(/^제목/), '여기서 숨을 어디서 쉬어요?');
  await fireEvent.changeText(screen.getByLabelText('내용'), '두 번째 줄 앞에서 쉬는지 궁금해요.');
  await fireEvent.press(screen.getByRole('button', { name: '올리기' }));

  await waitFor(() =>
    expect(createPost).toHaveBeenCalledWith({
      request_id: expect.any(String),
      category_slug: 'question',
      title: '여기서 숨을 어디서 쉬어요?',
      body: '두 번째 줄 앞에서 쉬는지 궁금해요.',
      image_ids: [],
      challenge_id: 'ch-1',
    }),
  );
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p5' } });
});

test('쓰는 동안 챌린지가 내려가면(404 challenge_not_found) 알리고, 다시 올리면 쓴 글·사진 그대로 일반 글로 올라간다', async () => {
  createPost
    .mockRejectedValueOnce(new ApiError(404, 'challenge_not_found', 'challenge_not_found', 'challenge_not_found'))
    .mockResolvedValueOnce({ id: 'p6' });
  picker.pickCommunityImages.mockResolvedValue({ kind: 'picked', uris: ['file:///a.jpg'] });
  picker.uploadPickedImage.mockResolvedValue('img-a');
  mockParams = { category: 'question', challengeId: 'ch-1', line: '가지 마.' };
  await render(<CommunityNewScreen />);
  await fill('두 번째 줄 앞에서 쉬는지 궁금해요.');
  await fireEvent.press(screen.getByRole('button', { name: '사진 더하기, 0/5' }));
  expect(await screen.findByTestId('draft-image-done')).toBeOnTheScreen();
  await fireEvent.press(submit());

  expect(await screen.findByText('이 대사는 더 이상 볼 수 없어요. 다시 올리면 일반 글로 올라가요.')).toBeOnTheScreen();
  expect(createPost).toHaveBeenLastCalledWith(expect.objectContaining({ challenge_id: 'ch-1' }));
  expect(screen.queryByText('이 대사에 대한 글 · “가지 마.”')).not.toBeOnTheScreen();
  expect(screen.getByLabelText('내용')).toHaveDisplayValue('두 번째 줄 앞에서 쉬는지 궁금해요.');

  await fireEvent.press(submit());
  await waitFor(() =>
    expect(createPost).toHaveBeenLastCalledWith({
      request_id: expect.any(String),
      category_slug: 'question',
      title: '독백 2분 넘으면 감점인가요?',
      body: '두 번째 줄 앞에서 쉬는지 궁금해요.',
      image_ids: ['img-a'],
    }),
  );
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/community-post', params: { id: 'p6' } });
});

test('대사에 묶인 글에서는 모집 칩이 없다가, 챌린지가 내려가 묶음이 풀리면 보인다', async () => {
  createPost.mockRejectedValueOnce(new ApiError(404, 'challenge_not_found', 'challenge_not_found', 'challenge_not_found'));
  // 모집 글에는 대사를 묶을 칸이 없다 — 켤 수 있으면 대사 묶음이 말없이 사라진다. 「상대역 구하기」로 열려도 같다.
  mockParams = { category: 'free', kind: 'partner', from: 'challenge_done', challengeId: 'ch-1', line: '가지 마.' };
  await render(<CommunityNewScreen />);
  await fireEvent.changeText(await screen.findByLabelText(/^제목/), '여기서 숨을 어디서 쉬어요?');
  await fireEvent.changeText(screen.getByLabelText('내용'), '두 번째 줄 앞에서 쉬는지 궁금해요.');

  expect(screen.queryByRole('checkbox', { name: '상대역 모집으로 쓰기' })).not.toBeOnTheScreen();
  expect(screen.queryByLabelText('필요한 역할')).not.toBeOnTheScreen();
  await fireEvent.press(submit());
  expect(createPost).toHaveBeenCalledWith(expect.objectContaining({ challenge_id: 'ch-1' }));

  expect(await screen.findByRole('checkbox', { name: '상대역 모집으로 쓰기' })).toBeOnTheScreen();
});

test('모집 칩은 글자만큼만 차지한다 — 폭 전체로 늘어나면 빈 곳을 눌러도 모집이 켜진다', async () => {
  await render(<CommunityNewScreen />);
  expect(await screen.findByRole('checkbox', { name: '상대역 모집으로 쓰기' })).toHaveStyle({ alignSelf: 'flex-start' });
});

test('익명으로 올리기를 켜면 미리 표시가 바뀌고 anonymous 를 보낸다', async () => {
  createPost.mockResolvedValue({ id: 'p9' });
  await render(<CommunityNewScreen />);
  await fill();

  const toggle = await screen.findByRole('checkbox', { name: '익명으로 올리기' });
  expect(screen.getByText('프로필 이름으로 보여요.')).toBeOnTheScreen();
  await fireEvent.press(toggle);
  expect(screen.getByText('다른 사람에게는 「익명」으로 보여요. 이름과 사진은 보이지 않아요.')).toBeOnTheScreen();
  await fireEvent.press(submit());

  await waitFor(() => expect(createPost).toHaveBeenCalledWith(expect.objectContaining({ anonymous: true })));
});

test('익명을 고르지 않으면 anonymous 를 보내지 않는다', async () => {
  createPost.mockResolvedValue({ id: 'p9' });
  await render(<CommunityNewScreen />);
  await fill();
  await fireEvent.press(submit());
  await waitFor(() => expect(createPost).toHaveBeenCalled());
  expect(createPost.mock.calls[0][0]).not.toHaveProperty('anonymous');
});

test('답을 못 받아 다시 올리면 같은 요청 id 로, 내용을 고치면 새 id 로 보낸다', async () => {
  createPost
    .mockRejectedValueOnce(new Error('timeout'))
    .mockRejectedValueOnce(new Error('timeout'))
    .mockResolvedValueOnce({ id: 'p9' });
  await render(<CommunityNewScreen />);
  await fill('첫 내용');
  await fireEvent.press(submit());
  await waitFor(() => expect(submit()).toBeEnabled());
  await fireEvent.press(submit());
  await waitFor(() => expect(createPost).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(submit()).toBeEnabled());
  await fireEvent.changeText(screen.getByLabelText('내용'), '고친 내용');
  await fireEvent.press(submit());
  await waitFor(() => expect(createPost).toHaveBeenCalledTimes(3));
  const [first, again, edited] = createPost.mock.calls.map(([body]) => body.request_id);
  expect(again).toBe(first);
  expect(edited).not.toBe(first);
});
