import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import ActiChatScreen from '@/app/acti-chat';
import type { ActiChatMessage } from '@/lib/acti-chat/chat';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { getScriptDetail, listScripts, loadIntoCurrent } from '@/lib/reading/store';
import { newRequestId } from '@/lib/request-id';

const mockParams: { scriptId?: string; scriptTitle?: string; from?: string } = {};
const mockRouter = { push: jest.fn(), back: jest.fn(), replace: jest.fn() };

jest.mock('expo-router', () => ({
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
  Stack: { Screen: () => null },
}));
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('@/lib/api', () => ({ api: { listActiChat: jest.fn(), sendActiChat: jest.fn() } }));
jest.mock('@/lib/reading/store', () => ({
  getScriptDetail: jest.fn(),
  listScripts: jest.fn(),
  loadIntoCurrent: jest.fn(),
  toSavedScript: (detail: { lines: unknown[]; lineIds: string[] }) => detail,
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/request-id', () => ({ newRequestId: jest.fn() }));

const listActiChat = api.listActiChat as jest.Mock;
const sendActiChat = api.sendActiChat as jest.Mock;

function message(overrides: Partial<ActiChatMessage> = {}): ActiChatMessage {
  return {
    id: 'm1',
    role: 'acti',
    text: '긴장은 나쁜 게 아니에요.',
    bubbles: ['긴장은 나쁜 게 아니에요.'],
    choices: [],
    quotes: [],
    script_id: null,
    script_title: null,
    reply_to_line_id: null,
    request_id: 'r1',
    created_at: new Date().toISOString(),
    ...overrides,
  };
}

function sent(text: string, answer: Partial<ActiChatMessage> = {}) {
  const at = new Date().toISOString();
  return {
    question: message({ id: 'q-new', role: 'actor', text, bubbles: [text], request_id: 'rq', created_at: at }),
    answer: message({ id: 'a-new', request_id: 'rq', created_at: at, ...answer }),
    daily_left: 9,
    free_limited: true,
  };
}

beforeEach(() => {
  jest.clearAllMocks();
  delete mockParams.scriptId;
  delete mockParams.scriptTitle;
  delete mockParams.from;
  let n = 0;
  (newRequestId as jest.Mock).mockImplementation(() => `req-${++n}`);
  listActiChat.mockResolvedValue({ messages: [], has_more: false, daily_left: 10, free_limited: true });
});

test('첫 화면은 인사와 예시 질문 셋이고, 예시를 누르면 그 글을 바로 보내 답을 그린다', async () => {
  sendActiChat.mockResolvedValue(sent('오디션만 가면 너무 떨려요', { bubbles: ['숨부터 천천히 내쉬어 봐요.'], choices: ['더 알려줘'] }));
  await render(<ActiChatScreen />);

  expect(await screen.findByText('연기 고민, 뭐든 물어보세요')).toBeOnTheScreen();
  expect(screen.getByText('발성이 약하다는 말을 들었어요')).toBeOnTheScreen();
  expect(screen.getByText('입시 독백 뭐 고르지?')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('acti_chat_open', { from: 'direct', attached: false });

  await fireEvent.press(screen.getByText('오디션만 가면 너무 떨려요'));
  expect(sendActiChat).toHaveBeenCalledWith({ request_id: 'req-1', text: '오디션만 가면 너무 떨려요' });
  expect(await screen.findByText('숨부터 천천히 내쉬어 봐요.')).toBeOnTheScreen();
  expect(screen.getByText('오늘')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('acti_chat_send', { attached: false, retry: false, choice: false });

  sendActiChat.mockResolvedValue(sent('더 알려줘', { id: 'a-2', bubbles: ['어깨 힘을 빼요.'] }));
  await fireEvent.press(screen.getByText('더 알려줘'));
  expect(logEvent).toHaveBeenCalledWith('acti_chat_choice', { index: 0 });
  expect(sendActiChat).toHaveBeenLastCalledWith({ request_id: 'req-2', text: '더 알려줘' });
});

test('답을 기다리는 동안 「…」 자리를 두고, 못 받으면 같은 요청 id 로 다시 보낸다', async () => {
  let fail: (error: unknown) => void = () => undefined;
  sendActiChat.mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)));
  await render(<ActiChatScreen />);
  await screen.findByText('연기 고민, 뭐든 물어보세요');

  await fireEvent.changeText(screen.getByLabelText('액티에게 보낼 말'), '  대사가 자꾸 빨라져요 ');
  await fireEvent.press(screen.getByRole('button', { name: '보내기' }));
  expect(screen.getByTestId('acti-chat-typing')).toBeOnTheScreen();
  expect(screen.getByLabelText('액티가 답을 쓰고 있어요')).toBeOnTheScreen();

  fail(new ApiError(502, '', 'acti_chat_failed'));
  expect(await screen.findByText('못 보냈어요')).toBeOnTheScreen();
  expect(screen.queryByTestId('acti-chat-typing')).toBeNull();

  sendActiChat.mockResolvedValueOnce(sent('대사가 자꾸 빨라져요', { bubbles: ['한 문장씩 끊어 읽어요.'] }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 보내기' }));
  expect(sendActiChat).toHaveBeenNthCalledWith(1, { request_id: 'req-1', text: '대사가 자꾸 빨라져요' });
  expect(sendActiChat).toHaveBeenNthCalledWith(2, { request_id: 'req-1', text: '대사가 자꾸 빨라져요' });
  expect(await screen.findByText('한 문장씩 끊어 읽어요.')).toBeOnTheScreen();
  expect(screen.queryByText('못 보냈어요')).toBeNull();
});

test('＋ 패널은 키보드 자리에 내 대본·새 대본·영상 코칭을 두고, 고른 대본을 붙여 질문마다 보낸 뒤 ✕로 뗀다', async () => {
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [{ id: 's1', title: '낯선 손님' }], total_count: 1, in_progress_count: 0 });
  sendActiChat.mockResolvedValue(sent('첫 대사 어떻게 해요?'));
  await render(<ActiChatScreen />);
  await screen.findByText('연기 고민, 뭐든 물어보세요');

  await fireEvent.press(screen.getByRole('button', { name: '대본·영상 코칭 열기' }));
  expect(screen.getByTestId('acti-chat-panel')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '새 대본 가져오기' }));
  expect(mockRouter.push).toHaveBeenCalledWith('/reading/new');

  await fireEvent.press(screen.getByRole('button', { name: '대본·영상 코칭 열기' }));
  await fireEvent.press(screen.getByRole('button', { name: '영상 코칭' }));
  expect(mockRouter.push).toHaveBeenCalledWith('/upload');

  await fireEvent.press(screen.getByRole('button', { name: '대본·영상 코칭 열기' }));
  await fireEvent.press(screen.getByRole('button', { name: '내 대본' }));
  await fireEvent.press(await screen.findByRole('button', { name: '낯선 손님' }));
  expect(logEvent).toHaveBeenCalledWith('acti_chat_attach_script', { from: 'panel' });
  expect(screen.getByLabelText('붙인 대본 낯선 손님')).toBeOnTheScreen();
  expect(screen.queryByTestId('acti-chat-panel')).toBeNull();

  await fireEvent.changeText(screen.getByLabelText('액티에게 보낼 말'), '첫 대사 어떻게 해요?');
  await fireEvent.press(screen.getByRole('button', { name: '보내기' }));
  expect(sendActiChat).toHaveBeenCalledWith({ request_id: 'req-1', text: '첫 대사 어떻게 해요?', script_id: 's1' });
  await screen.findByText('긴장은 나쁜 게 아니에요.');
  expect(screen.getByLabelText('붙인 대본 낯선 손님')).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '대본 떼기' }));
  expect(screen.queryByLabelText('붙인 대본 낯선 손님')).toBeNull();
});

test('대본 상세에서 열면 그 대본이 붙어 있고, 대본이 지워졌으면 떼고 알린 뒤 대본 없이 다시 보낸다', async () => {
  mockParams.scriptId = 's1';
  mockParams.scriptTitle = '낯선 손님';
  mockParams.from = 'script';
  sendActiChat.mockRejectedValueOnce(new ApiError(404, '', 'script_not_found'));
  await render(<ActiChatScreen />);
  await screen.findByText('연기 고민, 뭐든 물어보세요');
  expect(logEvent).toHaveBeenCalledWith('acti_chat_open', { from: 'script', attached: true });
  expect(screen.getByLabelText('붙인 대본 낯선 손님')).toBeOnTheScreen();

  await fireEvent.changeText(screen.getByLabelText('액티에게 보낼 말'), '이 장면 어때요?');
  await fireEvent.press(screen.getByRole('button', { name: '보내기' }));
  expect(sendActiChat).toHaveBeenCalledWith({ request_id: 'req-1', text: '이 장면 어때요?', script_id: 's1' });
  expect(await screen.findByText('붙인 대본이 없어져서 뗐어요. 다시 보내 주세요')).toBeOnTheScreen();
  expect(screen.queryByLabelText('붙인 대본 낯선 손님')).toBeNull();

  sendActiChat.mockResolvedValueOnce(sent('이 장면 어때요?'));
  await fireEvent.press(screen.getByRole('button', { name: '다시 보내기' }));
  expect(sendActiChat).toHaveBeenLastCalledWith({ request_id: 'req-2', text: '이 장면 어때요?' });
});

test('파란 인용을 누르면 그 줄 앞뒤 두 줄 카드가 펼쳐지고, 「대본에서 보기」가 전체 대본의 그 줄로 간다', async () => {
  listActiChat.mockResolvedValue({
    messages: [
      message({ id: 'q1', role: 'actor', text: '이 대사 어떻게?', bubbles: ['이 대사 어떻게?'], script_id: 's1', script_title: '낯선 손님' }),
      message({
        id: 'a1',
        bubbles: ['「제 집입니다.」 는 단호하게요.'],
        quotes: [{ bubble: 0, text: '제 집입니다.', line_id: 'l2', line_index: 2 }],
        script_id: 's1',
      }),
    ],
    has_more: false,
    daily_left: 9,
    free_limited: true,
  });
  (getScriptDetail as jest.Mock).mockResolvedValue({
    lines: [
      { type: 'scene', text: '1장 현관' },
      { type: 'direction', text: '문을 연다' },
      { type: 'dialogue', role: '지민', text: '제 집입니다.' },
      { type: 'dialogue', role: '손님', text: '잠깐만요.' },
    ],
    lineIds: ['l0', 'l1', 'l2', 'l3'],
  });
  (loadIntoCurrent as jest.Mock).mockResolvedValue({ id: 's1' });
  await render(<ActiChatScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '대본에서 「제 집입니다.」 펼치기' }));
  expect(logEvent).toHaveBeenCalledWith('acti_chat_quote_open', { attached: true });
  expect(getScriptDetail).toHaveBeenCalledWith('s1');
  expect(await screen.findByTestId('acti-chat-quote-card')).toBeOnTheScreen();
  expect(screen.getByText('잠깐만요.', { exact: false })).toBeOnTheScreen();
  expect(screen.getByText('1장 현관', { exact: false })).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '대본에서 보기 ›' }));
  await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/reading/full', params: { line: 'l2' } }));
  expect(loadIntoCurrent).toHaveBeenCalledWith('s1');
});

test('무료 하루 질문을 다 쓰면 Pro 안내를 띄우고, 쓰던 글은 입력칸에 돌려놓는다', async () => {
  sendActiChat.mockRejectedValueOnce(new ApiError(429, '', 'free_acti_chat_daily_limit'));
  await render(<ActiChatScreen />);
  await screen.findByText('연기 고민, 뭐든 물어보세요');

  await fireEvent.changeText(screen.getByLabelText('액티에게 보낼 말'), '하나 더요');
  await fireEvent.press(screen.getByRole('button', { name: '보내기' }));
  expect(await screen.findByText('오늘 무료 질문을 다 썼어요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('free_limit_shown', { kind: 'acti_chat', from: 'acti_chat' });
  expect(screen.getByLabelText('액티에게 보낼 말').props.value).toBe('하나 더요');

  await fireEvent.press(screen.getByRole('button', { name: 'Pro 알아보기' }));
  await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/pro', params: { from: 'acti_chat' } }));
});

test('기록을 못 받으면 다시 시도할 수 있고, 이전 대화가 있으면 가장 오래된 id 로 더 받는다', async () => {
  listActiChat.mockRejectedValueOnce(new Error('offline'));
  await render(<ActiChatScreen />);
  expect(await screen.findByText('대화를 못 불러왔어요')).toBeOnTheScreen();

  listActiChat.mockResolvedValueOnce({ messages: [message({ id: 'new', text: '최근 답', bubbles: ['최근 답'] })], has_more: true, daily_left: 10, free_limited: true });
  listActiChat.mockResolvedValueOnce({
    messages: [message({ id: 'old', text: '예전 답', bubbles: ['예전 답'], created_at: new Date(Date.now() - 60_000).toISOString() })],
    has_more: false,
    daily_left: 10,
    free_limited: true,
  });
  await fireEvent.press(screen.getByRole('button', { name: /다시/ }));
  expect(await screen.findByText('최근 답')).toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('button', { name: '이전 대화 보기' }));
  expect(listActiChat).toHaveBeenLastCalledWith('new', 30);
  expect(await screen.findByText('예전 답')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '이전 대화 보기' })).toBeNull();
});
