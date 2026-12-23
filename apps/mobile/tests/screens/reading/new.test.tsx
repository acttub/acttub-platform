import AsyncStorage from '@react-native-async-storage/async-storage';
import { usePreventRemove } from 'expo-router/react-navigation';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { Platform, Share } from 'react-native';
import * as DocumentPicker from 'expo-document-picker';

import ReadingNew from '@/app/reading/new';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import { SAMPLE_SCRIPT } from '@/lib/reading/sample';
import { readSplitJobs } from '@/lib/reading/split-jobs';
import { resetReadingState } from '@/lib/reading/store';
import { setFirstUseOwner } from '@/lib/practice/first-use-graduation';
import type { ScriptImport } from '@/lib/reading/types';

import { closeModalOf, fakeServer, scriptDetail, TWO_ROLE_LINES } from './fixtures';

jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = require('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, default: storage };
});
const mockRouter = { replace: jest.fn(), push: jest.fn(), dismissTo: jest.fn() };
let mockParams: Record<string, string> = {};
const mockScreenOptions: Array<{ gestureEnabled?: boolean }> = [];
jest.mock('expo-router', () => ({
  Stack: { Screen: ({ options }: { options?: { gestureEnabled?: boolean } }) => { if (options) mockScreenOptions.push(options); return null; } },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => mockParams,
}));
const mockNavDispatch = jest.fn();
jest.mock('expo-router/react-navigation', () => ({ usePreventRemove: jest.fn(), useNavigation: () => ({ dispatch: mockNavDispatch }) }));
jest.mock('expo-document-picker', () => ({ getDocumentAsync: jest.fn() }));
jest.mock('expo-file-system', () => ({
  File: class {
    size = 4096;
  },
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: {
    importScript: jest.fn(),
    getScriptImport: jest.fn(),
    createScriptUpload: jest.fn(),
    startUploadToUrl: jest.fn(),
    completeScriptUpload: jest.fn(),
    listReadingScripts: jest.fn(),
    inviteMe: jest.fn(),
    billingMe: jest.fn(),
  },
}));

const PASTED = '민재: 오늘 왔구나.\n서연: 응, 늦어서 미안해.\n민재: 괜찮아.';

function job(over: Partial<ScriptImport> = {}): ScriptImport {
  return { id: 'i1', status: 'succeeded', progress: { done_lines: 3, total_lines: 3 }, script_id: 's1', failure: null, ...over };
}

let server: ReturnType<typeof fakeServer>;

beforeEach(async () => {
  jest.clearAllMocks();
  mockParams = {};
  resetReadingState();
  await AsyncStorage.clear();
  server = fakeServer(scriptDetail(TWO_ROLE_LINES));
  jest.mocked(api.importScript).mockResolvedValue({ import_id: 'i1', duplicate_script_id: null });
  jest.mocked(api.getScriptImport).mockResolvedValue(job());
  jest.mocked(api.createScriptUpload).mockResolvedValue({ upload_id: 'u1', upload_url: 'https://upload.test/u1', content_type: 'text/plain', expires_at: '2026-10-20T00:15:00Z' });
  jest.mocked(api.startUploadToUrl).mockReturnValue({ result: Promise.resolve({ kind: 'uploaded' }), cancel: jest.fn() });
  jest.mocked(api.completeScriptUpload).mockResolvedValue(undefined);
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({
    canceled: false,
    assets: [{ uri: 'file:///cache/대본.txt', name: '대본.txt', size: 2048 }],
  } as never);
});

/** 화면 머리 뒤로·안드로이드 뒤로·iOS 밀기는 모두 usePreventRemove 콜백으로 들어온다. */
async function pressStackBack() {
  await act(async () => jest.mocked(usePreventRemove).mock.calls.at(-1)![1]!({ data: { action: { type: 'GO_BACK' } } } as never));
}

/** 무료 한도 기록만 골라 본다. */
function freeLimitLogs() {
  return jest.mocked(logEvent).mock.calls.filter(([name]) => name.startsWith('free_limit_'));
}

async function paste(text = PASTED) {
  await fireEvent.press(screen.getByRole('tab', { name: /글 붙여넣기/ }));
  await fireEvent.changeText(screen.getByPlaceholderText('복사한 대본을 여기에 붙여넣어 주세요.\n형식은 그대로 둬도 괜찮아요.'), text);
}

test('처음에는 파일 탭을 보이고 파일이 없으면 다음이 막혀 있으며, 붙여넣기 칸이 비면 누를 때 이유를 보인다', async () => {
  await render(<ReadingNew />);

  expect(screen.getByRole('tab', { name: /파일 업로드/ })).toBeSelected();
  expect(screen.getByText('연습할 대본을\n넣어 주세요')).toBeOnTheScreen();
  expect(screen.getByText('파일을 올리거나 내용을 붙여넣어\n바로 연습할 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
  expect(screen.getByText('TXT · DOCX · PDF · HWP · 50MB까지')).toBeOnTheScreen();
  expect(screen.getByText('파일 선택하기')).toBeOnTheScreen();
  expect(screen.queryByLabelText('제목 (선택)')).not.toBeOnTheScreen();
  // 예시 대본은 「대본 같이 만들기」에서 고른다 — 이 화면에는 링크가 없다(10/25).
  expect(screen.queryByText('예시 대본으로 시작해보기')).not.toBeOnTheScreen();
  // 파일은 고르는 칸이라 「다음」이 회색으로 막힌다. 글을 적는 붙여넣기 칸만 눌러서 이유를 본다(SOMA-1057 11/9 결정).
  expect(screen.getByText('다음')).toBeDisabled();
  await fireEvent.press(screen.getByRole('tab', { name: /글 붙여넣기/ }));
  expect(screen.getByText('다음')).toBeEnabled();
  await fireEvent.press(screen.getByText('다음'));
  expect(screen.getByText('대본 글을 붙여 넣어 주세요')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByPlaceholderText('복사한 대본을 여기에 붙여넣어 주세요.\n형식은 그대로 둬도 괜찮아요.'), '민지: 안녕');
  expect(screen.queryByText('대본 글을 붙여 넣어 주세요')).not.toBeOnTheScreen();
});

test('붙여넣은 글과 제목을 보내 나누고, 목소리 정하기(2단계)로 간다', async () => {
  await render(<ReadingNew />);
  await paste();
  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '  봄날의 대화  ');

  await fireEvent.press(screen.getByText('다음'));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(api.importScript).toHaveBeenCalledWith({
    request_id: expect.stringMatching(/^[0-9a-f-]{36}$/),
    allow_duplicate: false,
    skip_script_check: false,
    title: '봄날의 대화',
    source: 'paste',
    raw_text: PASTED,
  });
  expect(server.get).toHaveBeenCalledWith('s1');
});

test('「다음」을 빠르게 두 번 눌러도 대본을 한 번만 나눈다(SOMA-1057)', async () => {
  await render(<ReadingNew />);
  await paste();
  const next = screen.getByText('다음');
  await act(async () => {
    void fireEvent.press(next);
    void fireEvent.press(next);
  });
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(api.importScript).toHaveBeenCalledTimes(1);
});

test('배역이 하나뿐인 대본도 나눈 뒤 목소리 정하기로 간다', async () => {
  server.get.mockResolvedValue(scriptDetail([['dialogue', '민재', '혼자야.']]));
  await render(<ReadingNew />);
  await paste('민재: 혼자야.');

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(jest.mocked(api.importScript).mock.calls[0][0]).toEqual(expect.objectContaining({ source: 'typed', raw_text: '민재: 혼자야.' }));
});

const MONO_LINES: Parameters<typeof scriptDetail>[0] = [
  ['dialogue', '민지', '그래서 더 말하기 싫었어.'],
  ['dialogue', '민지', '네가 그걸 아니까.'],
  ['dialogue', '민지', '나도 내가 얼마나 준비했는지 알아.'],
  ['dialogue', '민지', '그래서 더 아팠어.'],
];

test('SOMA-597: 이름 없는 독백으로 나뉘면 「혼자 하는 대본이에요」에서 배역 이름을 받아 고친 뒤 대본 상세로 간다', async () => {
  const mono = scriptDetail(MONO_LINES);
  server.get.mockResolvedValue({ ...mono, characters: [{ ...mono.characters[0], name: '화자', unnamed: true }] });
  await render(<ReadingNew />);
  await paste('그래서 더 말하기 싫었어. 네가 그걸 아니까.');

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('혼자 하는 대본이에요')).toBeOnTheScreen();
  expect(screen.getByText('배역 이름이 없어서 한 사람의 독백으로 나눴어요.\n누구의 대사인지 이름을 정해 주세요.')).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
  expect(screen.getByRole('button', { name: '이 이름으로 저장' })).toBeDisabled();

  await fireEvent.changeText(screen.getByPlaceholderText('배역 이름'), '  민지 ');
  await fireEvent.press(screen.getByRole('button', { name: '이 이름으로 저장' }));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/detail'));
  expect(server.patch).toHaveBeenCalledWith('s1', { characters: [{ id: 'c1', name: '민지' }] });
});

test('SOMA-597: 이름이 있는 독백은 이름을 묻지 않고 목소리 정하기로 간다', async () => {
  server.get.mockResolvedValue(scriptDetail(MONO_LINES));
  await render(<ReadingNew />);
  await paste('민지: 그래서 더 말하기 싫었어.');

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(screen.queryByText('혼자 하는 대본이에요')).not.toBeOnTheScreen();
});

test('「대본 같이 만들기」는 화면을 넘기지 않고 아래에 예시 대본 고르기·새 대본 만들기를 펼친다', async () => {
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByRole('tab', { name: /같이 만들기/ }));
  expect(mockRouter.push).not.toHaveBeenCalled();
  expect(screen.queryByText('대본 파일 첨부')).not.toBeOnTheScreen();
  expect(screen.getByText('다음')).toBeDisabled();

  // 예시 대본 고르기 — 그 아래에 예시 카드와 고르기 칩이 바로 보인다.
  await fireEvent.press(screen.getByText('예시 대본 고르기'));
  expect(screen.getByRole('radio', { name: '옥상, 밤' })).toBeOnTheScreen();
  expect(screen.getByText('이 대본으로 하기')).toBeOnTheScreen();
  expect(mockRouter.push).not.toHaveBeenCalled();

  // 새 대본 만들기 — 「다음」으로 대본 만들기의 감정 고르기부터 연다.
  await fireEvent.press(screen.getByText('새로 만들기'));
  await fireEvent.press(screen.getByText('다음'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/script-cocreate', params: { mode: 'reading', start: 'make' } });

  // 다른 탭을 누르면 다시 파일 올리기로 돌아온다.
  await fireEvent.press(screen.getByRole('tab', { name: /파일 업로드/ }));
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('연습 탭 「대사 익히기」에서 대본 없이 오면 예시 대본 고르기를 펼친 채 열고, 올리기 탭도 그대로 고를 수 있다(SOMA-1269)', async () => {
  mockParams = { start: 'sample' };
  await render(<ReadingNew />);

  expect(screen.queryByText('대본 파일 첨부')).not.toBeOnTheScreen();
  expect(await screen.findByRole('radio', { name: '옥상, 밤' })).toBeOnTheScreen();
  expect(screen.getByText('이 대본으로 하기')).toBeOnTheScreen();
  expect(mockRouter.push).not.toHaveBeenCalled();

  await fireEvent.press(screen.getByRole('tab', { name: /파일 업로드/ }));
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('튜토리얼 예시로 들어오면 예시 대본을 채운 채 연다', async () => {
  mockParams = { sample: '1' };
  await render(<ReadingNew />);

  expect(screen.getByDisplayValue(SAMPLE_SCRIPT)).toBeOnTheScreen();
});

test('iOS 밀어서 나가기는 읽는 중·붙여넣던 대본이 있을 때 꺼서 아래 화면이 비치지 않는다(SOMA-966)', async () => {
  await render(<ReadingNew />);
  expect(mockScreenOptions[mockScreenOptions.length - 1]?.gestureEnabled).toBe(true);
  await paste();
  expect(mockScreenOptions[mockScreenOptions.length - 1]?.gestureEnabled).toBe(false);
});

test('iOS 는 나누는 중에도 뒤로 가기를 막지 않아 밀어서 나가기가 끊기지 않는다', async () => {
  jest.mocked(api.getScriptImport)
    .mockResolvedValueOnce(job({ status: 'running', progress: { done_lines: 3, total_lines: 10 }, script_id: null }))
    .mockResolvedValue(job());
  await render(<ReadingNew />);
  await paste();
  // 붙여넣은 뒤에는 나가기 확인(11/2 QA)으로 막혀 있다 — 나누기를 시작한 뒤의 호출만 본다.
  const before = jest.mocked(usePreventRemove).mock.calls.length;

  const pressing = fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('배역과 대사를 찾고 있어요')).toBeOnTheScreen();
  expect(jest.mocked(usePreventRemove).mock.calls.slice(before + 1).filter(([on]) => on)).toEqual([]);
  await act(async () => pressing);
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled(), { timeout: 3000 });
});

test('안드로이드는 나누는 동안 서버가 알려 주는 줄 수와 나가도 계속된다는 안내를 보이고, 뒤로 가면 리딩 탭 첫 화면으로 간다', async () => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  jest.mocked(api.getScriptImport)
    .mockResolvedValueOnce(job({ status: 'running', progress: { done_lines: 3, total_lines: 10 }, script_id: null }))
    .mockResolvedValue(job());
  await render(<ReadingNew />);
  await paste();

  const pressing = fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('배역과 대사를 찾고 있어요')).toBeOnTheScreen();
  expect(await screen.findByText('30% · 3 / 10개')).toBeOnTheScreen();
  expect(screen.getByText('대본 길이에 따라 1분쯤 걸려요.')).toBeOnTheScreen();
  expect(screen.getByText('화면을 나가도 나누기는 계속돼요')).toBeOnTheScreen();
  expect(screen.getByText('연습 탭에서 진행 상황을 볼 수 있고, 다 되면 알림으로 알려 드릴게요.')).toBeOnTheScreen();
  const back = jest.mocked(usePreventRemove).mock.calls.filter(([on]) => on).at(-1)![1]!;
  await act(async () => back({ data: { action: { type: 'GO_BACK' } } } as never));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
  await act(async () => pressing);
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled(), { timeout: 3000 });
  os.restore();
});

test('접수하면 기기에 기록하고 나누는 중 화면에서 끝을 보면 지운다', async () => {
  let finish = (_: ScriptImport) => undefined as void;
  jest.mocked(api.getScriptImport).mockReturnValue(new Promise((resolve) => (finish = resolve)));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '봄날의 대화');

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(async () => expect(await readSplitJobs()).toEqual([{ importId: 'i1', title: '봄날의 대화' }]));

  await act(async () => finish(job()));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
  await waitFor(async () => expect(await readSplitJobs()).toEqual([]));
});

test('나누기가 실패해 이 화면에서 알렸으면 기록을 남기지 않는다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValue(job({ status: 'failed', script_id: null, failure: 'no_characters' }));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('대본을 못 나눴어요')).toBeOnTheScreen();
  await waitFor(async () => expect(await readSplitJobs()).toEqual([]));
});

test('나누는 중에 화면을 떠나면 기록이 남는다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValue(job({ status: 'running', progress: { done_lines: 1, total_lines: 4 }, script_id: null }));
  const { unmount } = await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  await screen.findByText('25% · 1 / 4개');
  await unmount();
  await act(async () => new Promise((resolve) => setTimeout(resolve, 1100)));
  expect(await readSplitJobs()).toEqual([{ importId: 'i1', title: expect.any(String) }]);
});

test('같은 글의 대본이 있으면 그 대본을 열거나 새로 넣을 수 있다', async () => {
  jest.mocked(api.importScript).mockResolvedValueOnce({ import_id: null, duplicate_script_id: 's1' });
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('이미 넣은 대본이에요')).toBeOnTheScreen();
  expect(screen.getByText('「봄날의 대화」 대본과 같아요. 그 대본을 열면 하던 데서 이어져요.')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('그래도 넣기'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(jest.mocked(api.importScript).mock.calls[1][0]).toEqual(expect.objectContaining({ allow_duplicate: true, raw_text: PASTED }));
});

test('같은 글의 대본 열기를 고르면 그 대본 상세로 간다', async () => {
  jest.mocked(api.importScript).mockResolvedValueOnce({ import_id: null, duplicate_script_id: 's1' });
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  await fireEvent.press(await screen.findByText('그 대본 열기'));
  expect(mockRouter.replace).toHaveBeenCalledWith('/reading/detail');
  expect(api.importScript).toHaveBeenCalledTimes(1);
});

test('같은 글의 대본을 불러오지 못하면 연결 문구를 띄운다', async () => {
  jest.mocked(api.importScript).mockResolvedValueOnce({ import_id: null, duplicate_script_id: 'gone' });
  server.get.mockRejectedValue(new ApiError(404, 'gone', 'script_not_found'));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('네트워크 연결을 확인하고 다시 시도해 주세요.')).toBeOnTheScreen();
});

test('대본이 아닌 것 같다면 그래도 나누거나 다시 고를 수 있다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'not_script', script_id: null }));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('대본이 아닌 것 같아요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('다시 고르기'));
  expect(screen.queryByText('대본이 아닌 것 같아요')).not.toBeOnTheScreen();

  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'not_script', script_id: null }));
  await fireEvent.press(screen.getByText('다음'));
  await fireEvent.press(await screen.findByText('그래도 나누기'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
  expect(jest.mocked(api.importScript).mock.calls.at(-1)![0]).toEqual(expect.objectContaining({ skip_script_check: true }));
});

test('배역을 못 찾으면 「대본을 못 나눴어요」 화면에 이유를 보이고, 자기 뒤로 버튼 없이 화면 머리 뒤로로 닫혀 입력 화면이 다시 보인다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'no_characters', script_id: null }));
  await render(<ReadingNew />);
  expect(jest.mocked(usePreventRemove).mock.calls.at(-1)![0]).toBe(false);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('대본을 못 나눴어요')).toBeOnTheScreen();
  expect(screen.getByText('대본에 말하는 사람 이름이 있는지 확인하고 다시 넣어 주세요.')).toBeOnTheScreen();
  expect(screen.queryByLabelText('뒤로')).not.toBeOnTheScreen();
  expect(jest.mocked(usePreventRemove).mock.calls.at(-1)![0]).toBe(true);

  await pressStackBack();
  expect(screen.queryByText('대본을 못 나눴어요')).not.toBeOnTheScreen();
  expect(screen.getByDisplayValue(PASTED)).toBeOnTheScreen();
  expect(screen.queryByText('붙여넣은 대본이 사라져요')).not.toBeOnTheScreen();
  expect(mockNavDispatch).not.toHaveBeenCalled();
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test.each([
  ['하루 한도를 넘으면', () => jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(429, 'limit', 'script_split_daily_limit')), '오늘은 대본을 더 넣을 수 없어요', '대본은 하루 20번까지 나눌 수 있어요.\n내일 다시 넣어 주세요.'],
  ['대본이 너무 길면', () => jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'script_too_long', script_id: null })), '대본이 너무 길어요', '원문 100,000자까지 저장할 수 있어요.'],
])('%s 알리고 확인을 누르면 닫는다', async (_name, arrange, title, message) => {
  arrange();
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText(message)).toBeOnTheScreen();
  expect(screen.getAllByText(title).length).toBeGreaterThan(0);
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.queryByText(message)).not.toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('나누기 동의가 없다는 403은 동의를 묻지 않고 알림 하나로 끝낸다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'consent', 'script_split_consent_required'));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('대본을 넣지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('이 작업을 할 권한이 없어요.')).toBeOnTheScreen();
  expect(screen.queryByText('대본을 못 나눴어요')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.queryByText('대본을 넣지 못했어요')).not.toBeOnTheScreen();
  expect(api.importScript).toHaveBeenCalledTimes(1);
});

test('나눈 대본을 불러오지 못하면 연결 문구를 띄운다', async () => {
  server.get.mockRejectedValue(new Error('offline'));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('네트워크 연결을 확인하고 다시 시도해 주세요.')).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('알림은 뒤로 가기로도 닫힌다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(429, 'limit', 'script_split_daily_limit'));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  await screen.findByText('오늘은 대본을 더 넣을 수 없어요');
  await closeModalOf('오늘은 대본을 더 넣을 수 없어요');
  expect(screen.queryByText('오늘은 대본을 더 넣을 수 없어요')).not.toBeOnTheScreen();
});

test('파일을 고르면 올려 두고 이름과 크기를 보인 뒤, 다음을 누르면 그 파일로 나눈다', async () => {
  let uploaded: (v: { kind: 'uploaded' }) => void = () => undefined;
  jest.mocked(api.startUploadToUrl).mockReturnValue({ result: new Promise((resolve) => (uploaded = resolve)), cancel: jest.fn() });
  await render(<ReadingNew />);

  const picking = fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('읽는 중… · 2KB')).toBeOnTheScreen();
  expect(screen.getByText('대본.txt')).toBeOnTheScreen();
  expect(screen.queryByLabelText('제목 (선택)')).not.toBeOnTheScreen();
  expect(usePreventRemove).toHaveBeenLastCalledWith(true, expect.any(Function));
  // 읽는 동안 다음 버튼은 막혀 있고 왜 막혔는지 「읽는 중…」으로 알린다(SOMA-975).
  expect(screen.getByRole('button', { name: '읽는 중…' })).toBeDisabled();
  expect(screen.queryByText('다음')).not.toBeOnTheScreen();
  // 붙여넣기 탭의 버튼은 파일과 상관없이 [다음]이다.
  await fireEvent.press(screen.getByRole('tab', { name: /글 붙여넣기/ }));
  expect(screen.getByText('다음')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('tab', { name: /파일 업로드/ }));
  expect(screen.getByRole('button', { name: '읽는 중…' })).toBeDisabled();
  await act(async () => uploaded({ kind: 'uploaded' }));
  await act(async () => picking);
  expect(screen.queryByRole('button', { name: '읽는 중…' })).not.toBeOnTheScreen();

  expect(screen.getByText('대본.txt')).toBeOnTheScreen();
  expect(screen.getByText('2KB')).toBeOnTheScreen();
  expect(screen.getByText('다른 파일')).toBeOnTheScreen();
  expect(screen.getByDisplayValue('대본')).toBeOnTheScreen();
  expect(screen.getByText('파일 이름으로 채웠어요. 고쳐도 돼요.')).toBeOnTheScreen();
  expect(api.createScriptUpload).toHaveBeenCalledWith({ file_name: '대본.txt', byte_size: 2048 });
  expect(api.startUploadToUrl).toHaveBeenCalledWith('https://upload.test/u1', 'file:///cache/대본.txt', 'text/plain');

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
  expect(jest.mocked(api.importScript).mock.calls[0][0]).toEqual(expect.objectContaining({ source: 'file', upload_id: 'u1', title: '대본' }));
  expect(jest.mocked(api.completeScriptUpload).mock.calls).toEqual([['u1'], ['u1']]);
});

test('파일 이름으로 채운 제목을 고치면 고친 제목으로 나누고, 제목 팝업은 띄우지 않는다', async () => {
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({
    canceled: false,
    assets: [{ uri: 'file:///cache/b.txt', name: '버스정류장_대본.txt', size: 900 }],
  } as never);
  await render(<ReadingNew />);
  await fireEvent.press(screen.getByText('대본 파일 첨부'));

  expect(await screen.findByDisplayValue('버스정류장 대본')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '정류장 장면');
  await fireEvent.press(screen.getByText('다음'));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } }));
  expect(jest.mocked(api.importScript).mock.calls[0][0]).toEqual(expect.objectContaining({ source: 'file', title: '정류장 장면' }));
});

test('크기를 알려 주지 않는 파일은 파일에서 크기를 읽는다', async () => {
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({
    canceled: false,
    assets: [{ uri: 'file:///cache/대본.hwp', name: '대본.hwp' }],
  } as never);
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('4KB')).toBeOnTheScreen();
  expect(api.createScriptUpload).toHaveBeenCalledWith({ file_name: '대본.hwp', byte_size: 4096 });
});

test('파일 고르기를 그만두면 아무것도 바꾸지 않는다', async () => {
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({ canceled: true, assets: null } as never);
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
  expect(api.createScriptUpload).not.toHaveBeenCalled();
});

test('파일 고르기가 실패하면 이유를 알리고 빈 상태로 둔다', async () => {
  jest.mocked(DocumentPicker.getDocumentAsync).mockRejectedValue(new Error('파일 앱을 열 수 없어요'));
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('파일 앱을 열 수 없어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('50MB 를 넘는 파일은 올리지 않고 너무 크다고 알린다', async () => {
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({
    canceled: false,
    assets: [{ uri: 'file:///cache/big.pdf', name: 'big.pdf', size: 60_000_000 }],
  } as never);
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('파일이 너무 커요. 50MB까지 열 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('파일을 읽지 못했어요')).toBeOnTheScreen();
  expect(api.createScriptUpload).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('서버의 읽기 자리가 없으면 올린 파일은 두고 잠시 뒤 다시 하라고 알린다', async () => {
  jest.mocked(api.completeScriptUpload).mockRejectedValueOnce(new ApiError(429, 'busy', 'script_upload_busy'));
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('요청이 잠시 몰렸어요. 1분 뒤에 다시 시도해 주세요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.getByText('대본.txt')).toBeOnTheScreen();
  expect(screen.getByText('다음')).toBeEnabled();
});

test('올리는 중에 끊기면 연결 문구를 띄우고 파일을 비운다', async () => {
  jest.mocked(api.startUploadToUrl).mockReturnValue({ result: Promise.resolve({ kind: 'cancelled' }), cancel: jest.fn() });
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  expect(await screen.findByText('네트워크 연결을 확인하고 다시 시도해 주세요.')).toBeOnTheScreen();
  await pressStackBack();
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('나누다 원본을 읽을 수 없다고 하면 파일 칸을 비운다', async () => {
  await render(<ReadingNew />);
  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  await screen.findByText('다른 파일');
  jest.mocked(api.completeScriptUpload).mockRejectedValueOnce(new ApiError(404, 'gone', 'script_upload_not_found'));

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('대본을 못 나눴어요')).toBeOnTheScreen();
  await pressStackBack();
  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
});

test('이미 대본이 된 원본이면 다시 올려 새 원본으로 나눈다', async () => {
  await render(<ReadingNew />);
  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  await screen.findByText('다른 파일');
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(409, 'used', 'script_upload_used'));
  jest.mocked(api.createScriptUpload).mockResolvedValueOnce({ upload_id: 'u2', upload_url: 'https://upload.test/u2', content_type: 'text/plain', expires_at: '2026-10-20T00:15:00Z' });

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
  expect(jest.mocked(api.importScript).mock.calls.map(([body]) => (body as { upload_id: string }).upload_id)).toEqual(['u1', 'u2']);
});

test('나누는 중에 화면을 떠나면 끝나도 다른 화면으로 옮기지 않는다', async () => {
  let finish: (v: ScriptImport) => void = () => undefined;
  jest.mocked(api.getScriptImport)
    .mockResolvedValueOnce(job({ status: 'running', script_id: null }))
    .mockImplementation(() => new Promise((resolve) => (finish = resolve)));
  await render(<ReadingNew />);
  await paste();

  const pressing = fireEvent.press(screen.getByText('다음'));
  await screen.findByText('배역과 대사를 찾고 있어요');
  await act(async () => new Promise((resolve) => setTimeout(resolve, 1100)));
  await screen.unmount();
  finish(job());
  await act(async () => pressing);
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('탭마다 넣은 것을 따로 들고, 보고 있는 탭의 것을 보낸다', async () => {
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByRole('tab', { name: /파일/ }));

  expect(screen.getByText('대본 파일 첨부')).toBeOnTheScreen();
  expect(screen.getByText('다음')).toBeDisabled();
  await fireEvent.press(screen.getByRole('tab', { name: /글 붙여넣기/ }));
  expect(screen.getByDisplayValue(PASTED)).toBeOnTheScreen();
  expect(screen.getByText('다음')).toBeEnabled();
});

test('무료 대본 한도(free_script_limit)에서 보관 대본이 하나면 「무료는 대본 3개까지 보관해요」, 바꾸기를 확인하면 지우고 같은 글로 다시 나눈다 (SOMA-818)', async () => {
  jest.mocked(api.importScript)
    .mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'))
    .mockResolvedValueOnce({ import_id: 'i1', duplicate_script_id: null });
  server.list.mockResolvedValue({
    scripts: [{ id: 'old', title: '옥상, 밤' }],
    total_count: 1,
    in_progress_count: 0,
  } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  expect(await screen.findByText('무료는 대본 3개까지 보관해요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('하나 지우기'));
  expect(await screen.findByText('『옥상, 밤』을 지울까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('지우고 넣기'));

  await waitFor(() => expect(server.remove).toHaveBeenCalledWith('old'));
  await waitFor(() => expect(api.importScript).toHaveBeenCalledTimes(2));
  expect(jest.mocked(api.importScript).mock.calls[1][0]).toEqual(expect.objectContaining({ raw_text: PASTED }));
});

test('바꾸려던 대본을 지우지 못하면 「지우지 못했어요」로 알리고 다시 나누지 않는다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  server.list.mockResolvedValue({ scripts: [{ id: 'old', title: '옥상, 밤' }], total_count: 1, in_progress_count: 0 } as never);
  server.remove.mockRejectedValueOnce(new ApiError(500, '서버 오류'));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await fireEvent.press(await screen.findByText('하나 지우기'));
  await fireEvent.press(await screen.findByText('지우고 넣기'));

  expect(await screen.findByText('지우지 못했어요')).toBeOnTheScreen();
  expect(api.importScript).toHaveBeenCalledTimes(1);
});

test('무료 대본 3개가 차 있으면 지울 대본을 고르고, 고른 대본만 지운 뒤 다시 나눈다 (SOMA-818)', async () => {
  jest.mocked(api.importScript)
    .mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'))
    .mockResolvedValueOnce({ import_id: 'i1', duplicate_script_id: null });
  server.list.mockResolvedValue({
    scripts: [{ id: 'a', title: '옥상, 밤' }, { id: 'b', title: '갈매기' }, { id: 'c', title: '세 자매' }],
    total_count: 3,
    in_progress_count: 0,
  } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  await fireEvent.press(await screen.findByText('하나 지우기'));
  expect(await screen.findByText('어떤 대본을 지울까요?')).toBeOnTheScreen();
  expect(screen.getByText('옥상, 밤')).toBeOnTheScreen();
  expect(screen.getByText('세 자매')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('갈매기'));
  expect(await screen.findByText('『갈매기』을 지울까요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('지우고 넣기'));

  await waitFor(() => expect(server.remove).toHaveBeenCalledWith('b'));
  expect(server.remove).toHaveBeenCalledTimes(1);
  await waitFor(() => expect(api.importScript).toHaveBeenCalledTimes(2));
});

test('지울 대본 고르기에서 취소하면 아무것도 지우지 않는다 (SOMA-818)', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  server.list.mockResolvedValue({
    scripts: [{ id: 'a', title: '옥상, 밤' }, { id: 'b', title: '갈매기' }],
    total_count: 2,
    in_progress_count: 0,
  } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await fireEvent.press(await screen.findByText('하나 지우기'));
  await fireEvent.press(await screen.findByText('취소'));
  await waitFor(() => expect(screen.queryByText('어떤 대본을 지울까요?')).not.toBeOnTheScreen());
  expect(server.remove).not.toHaveBeenCalled();
});

test('무료 대본 팝업의 [Pro 보기]는 대본 한도에서 온 Pro 안내로 간다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await fireEvent.press(await screen.findByText('Pro 보기'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/pro', params: { from: 'script' } });
  expect(freeLimitLogs()).toEqual([
    ['free_limit_shown', { kind: 'script', from: 'reading_new' }],
    ['free_limit_action', { kind: 'script', action: 'pro' }],
  ]);
});

test('무료 대본 팝업은 지울 대본을 읽느라 다시 그려져도 뜬 기록·고른 기록을 한 번씩만 남긴다(11/27)', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  server.list.mockResolvedValue({
    scripts: [{ id: 'a', title: '옥상, 밤' }, { id: 'b', title: '갈매기' }],
    total_count: 2,
    in_progress_count: 0,
  } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  const replace = await screen.findByText('하나 지우기');
  await fireEvent.press(replace);
  expect(await screen.findByText('어떤 대본을 지울까요?')).toBeOnTheScreen();
  expect(freeLimitLogs()).toEqual([
    ['free_limit_shown', { kind: 'script', from: 'reading_new' }],
    ['free_limit_action', { kind: 'script', action: 'replace' }],
  ]);
});

// ── 대기 화면 전 확인(SOMA-996) ─────────────────────────────────────────────────────────
const WAITING = '배역과 대사를 찾고 있어요';
const CHECKING = '확인하는 중…';

function held<T>() {
  let resolve: (value: T) => void = () => undefined;
  let reject: (error: unknown) => void = () => undefined;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

/** 테스트의 Modal 은 visible 일 때만 그려진다. */
type Tree = { type: string; children: readonly (Tree | string)[] };
function modalOpen(node: Tree = screen.root as never): boolean {
  return node.type === 'Modal' || node.children.some((child) => typeof child !== 'string' && modalOpen(child));
}

const ACCEPTED = { import_id: 'i1', duplicate_script_id: null };
type Ticket = Awaited<ReturnType<typeof api.importScript>>;

test('다음을 누르면 대기 화면 없이 버튼이 「확인하는 중…」이고 다시 눌리지 않으며, 탭도 바꿀 수 없다', async () => {
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValue(post.promise);
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다음' })).toBeDisabled();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
  expect(modalOpen()).toBe(false);

  await fireEvent.press(screen.getByText(CHECKING));
  expect(api.importScript).toHaveBeenCalledTimes(1);
  await fireEvent.press(screen.getByRole('tab', { name: /파일 업로드/ }));
  expect(screen.getByRole('tab', { name: /글 붙여넣기/ })).toBeSelected();

  await act(async () => post.resolve(ACCEPTED));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
});

test('파일은 원본을 다시 읽는 동안에도 「확인하는 중…」이다', async () => {
  await render(<ReadingNew />);
  await fireEvent.press(screen.getByText('대본 파일 첨부'));
  await screen.findByText('다른 파일');
  const complete = held<void>();
  jest.mocked(api.completeScriptUpload).mockReturnValueOnce(complete.promise);

  await fireEvent.press(screen.getByText('다음'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다음' })).toBeDisabled();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
  expect(api.importScript).not.toHaveBeenCalled();

  await act(async () => complete.resolve());
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
});

test('접수 뒤 첫 물음이 끝나지 않았으면 대기 화면으로 간다 — 같은 글을 이미 나누는 중이라 같은 작업을 돌려받아도 같다', async () => {
  const get = held<ScriptImport>();
  jest.mocked(api.getScriptImport).mockReturnValueOnce(get.promise);
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(api.getScriptImport).toHaveBeenCalledWith('i1'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();

  await act(async () => get.resolve(job({ status: 'running', progress: { done_lines: 0, total_lines: 0 }, script_id: null })));
  expect(screen.getByText(WAITING)).toBeOnTheScreen();
});

test('접수 뒤 첫 물음이 일시 오류면 버튼에 멈추지 않고 대기 화면에서 계속 묻는다', async () => {
  jest.mocked(api.getScriptImport).mockRejectedValueOnce(new ApiError(503, 'down'));
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText(WAITING)).toBeOnTheScreen();
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled(), { timeout: 3000 });
});

test('예시 대본은 대기 화면 없이 대본을 불러온 뒤 다음 화면으로 간다', async () => {
  mockParams = { sample: '1' };
  const load = held<ReturnType<typeof scriptDetail>>();
  server.get.mockReturnValue(load.promise);
  await render(<ReadingNew />);

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(server.get).toHaveBeenCalledWith('s1'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();

  await act(async () => load.resolve(scriptDetail(TWO_ROLE_LINES)));
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } });
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
});

test.each<[string, (post: ReturnType<typeof held<Ticket>>) => void, string]>([
  ['같은 글', (post) => post.resolve({ import_id: null, duplicate_script_id: 's1' }), '이미 넣은 대본이에요'],
  ['하루 한도', (post) => post.reject(new ApiError(429, 'limit', 'script_split_daily_limit')), '오늘은 대본을 더 넣을 수 없어요'],
  ['무료 대본 한도', (post) => post.reject(new ApiError(403, 'limit', 'free_script_limit')), '무료는 대본 3개까지 보관해요'],
  ['동의 없음', (post) => post.reject(new ApiError(403, 'consent', 'script_split_consent_required')), '대본을 넣지 못했어요'],
])('%s은 대기 화면 없이 입력 화면 위 팝업으로 보인다', async (_name, answer, title) => {
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValueOnce(post.promise);
  await render(<ReadingNew />);
  await paste();

  await fireEvent.press(screen.getByText('다음'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();

  await act(async () => answer(post));
  expect(await screen.findByText(title)).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
  expect(api.getScriptImport).not.toHaveBeenCalled();
  expect(screen.getByDisplayValue(PASTED)).toBeOnTheScreen();
});

test('「그래도 넣기」는 팝업을 지우고 모달을 연 채 확인 중으로 돌아간다(iOS 는 닫히는 모달을 곧바로 다시 못 띄운다)', async () => {
  jest.mocked(api.importScript).mockResolvedValueOnce({ import_id: null, duplicate_script_id: 's1' });
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await screen.findByText('이미 넣은 대본이에요');
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValueOnce(post.promise);

  await fireEvent.press(screen.getByText('그래도 넣기'));
  expect(screen.queryByText('이미 넣은 대본이에요')).not.toBeOnTheScreen();
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
  expect(modalOpen()).toBe(true);

  // 다시 보낸 요청이 한도에 걸려도 대기 화면 없이 같은 모달에 알림이 뜬다.
  await act(async () => post.reject(new ApiError(429, 'limit', 'script_split_daily_limit')));
  expect(await screen.findByText('오늘은 대본을 더 넣을 수 없어요')).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
});

test('「그래도 나누기」도 확인 중을 거쳐 첫 물음이 끝나지 않았을 때만 대기 화면으로 간다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'not_script', script_id: null }));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await screen.findByText('대본이 아닌 것 같아요');
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValueOnce(post.promise);
  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'running', script_id: null }));

  await fireEvent.press(screen.getByText('그래도 나누기'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();

  await act(async () => post.resolve(ACCEPTED));
  expect(await screen.findByText(WAITING)).toBeOnTheScreen();
});

test('실패 화면에서 「다시 시도」를 누르면 입력 화면의 확인 중으로 돌아온다', async () => {
  jest.mocked(api.getScriptImport).mockResolvedValueOnce(job({ status: 'failed', failure: 'no_characters', script_id: null }));
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await screen.findByText('대본을 못 나눴어요');
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValueOnce(post.promise);

  await fireEvent.press(screen.getByText('다시 시도'));
  expect(screen.queryByText('대본을 못 나눴어요')).not.toBeOnTheScreen();
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.getByDisplayValue(PASTED)).toBeOnTheScreen();
  expect(modalOpen()).toBe(false);

  await act(async () => post.resolve(ACCEPTED));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
});

test('「대본 지우고 넣기」도 지운 뒤 확인 중으로 돌아간다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  server.list.mockResolvedValue({ scripts: [{ id: 'old', title: '옥상, 밤' }], total_count: 1, in_progress_count: 0 } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));
  await fireEvent.press(await screen.findByText('하나 지우기'));
  await screen.findByText('『옥상, 밤』을 지울까요?');
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValueOnce(post.promise);

  await fireEvent.press(screen.getByText('지우고 넣기'));
  await waitFor(() => expect(api.importScript).toHaveBeenCalledTimes(2));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(screen.queryByText('『옥상, 밤』을 지울까요?')).not.toBeOnTheScreen();
  expect(screen.queryByText(WAITING)).not.toBeOnTheScreen();
  await act(async () => post.resolve(ACCEPTED));
});

test('확인 중에는 뒤로 가기를 막지 않고, 떠난 뒤 접수되면 기기에 기록이 남아 리딩 탭에 보인다', async () => {
  const post = held<Ticket>();
  jest.mocked(api.importScript).mockReturnValue(post.promise);
  const { unmount } = await render(<ReadingNew />);
  await paste();
  await fireEvent.changeText(screen.getByLabelText('제목 (선택)'), '봄날의 대화');

  await fireEvent.press(screen.getByText('다음'));
  expect(screen.getByText(CHECKING)).toBeOnTheScreen();
  expect(jest.mocked(usePreventRemove).mock.calls.slice(-2).map(([on]) => on)).toEqual([false, false]);

  await unmount();
  await act(async () => post.resolve(ACCEPTED));
  await waitFor(async () => expect(await readSplitJobs()).toEqual([{ importId: 'i1', title: '봄날의 대화' }]));
  await act(async () => new Promise((resolve) => setTimeout(resolve, 0)));
  expect(mockRouter.replace).not.toHaveBeenCalled();
  expect(await readSplitJobs()).toEqual([{ importId: 'i1', title: '봄날의 대화' }]);
});

// ── 첫 리딩(10/29) ─────────────────────────────────────────────────────────────────────
test('리딩 탭 첫 화면 「내 대본 올리기」로 오면(pick=file) 들어오자마자 파일 고르기 창을 연다', async () => {
  mockParams = { pick: 'file' };
  jest.mocked(DocumentPicker.getDocumentAsync).mockResolvedValue({ canceled: true, assets: null } as never);
  await render(<ReadingNew />);
  await waitFor(() => expect(DocumentPicker.getDocumentAsync).toHaveBeenCalledTimes(1));
});

test('리딩을 한 번도 끝내지 않은 계정은 나눈 뒤 목소리·대본 상세를 건너뛰고 배역 고르기(첫 모드)로 간다', async () => {
  setFirstUseOwner('first-user');
  jest.mocked(api.listReadingScripts).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 } as never);
  await render(<ReadingNew />);
  await waitFor(() => expect(api.listReadingScripts).toHaveBeenCalled());
  await act(async () => {
    await new Promise((r) => setTimeout(r, 0));
  });
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/reading/range', params: { first: '1' } }));
  expect(mockRouter.replace).not.toHaveBeenCalledWith({ pathname: '/reading/roles', params: { from: 'new' } });
  setFirstUseOwner(null);
});

test('붙여넣은 대본이 있으면 뒤로 가기 전에 묻고, 나가기를 누르면 그때 나간다(11/2 QA)', async () => {
  await render(<ReadingNew />);
  await paste();
  const calls = jest.mocked(usePreventRemove).mock.calls;
  expect(calls.at(-1)![0]).toBe(true);
  const action = { type: 'GO_BACK' };
  await act(async () => calls.at(-1)![1]!({ data: { action } } as never));
  expect(await screen.findByText('붙여넣은 대본이 사라져요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('계속 쓰기'));
  expect(screen.queryByText('붙여넣은 대본이 사라져요')).not.toBeOnTheScreen();
  expect(mockNavDispatch).not.toHaveBeenCalled();

  await act(async () => jest.mocked(usePreventRemove).mock.calls.at(-1)![1]!({ data: { action } } as never));
  await fireEvent.press(await screen.findByText('나가기'));
  expect(mockNavDispatch).toHaveBeenCalledWith(action);
});

// SOMA-1270 — 무료 대본 3개 팝업 버튼 아래 친구 초대 한 줄.
test('무료 대본 팝업 버튼 아래 친구 초대 줄이 있고, 누르면 공유를 열어 script_limit 으로 남긴다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  jest.mocked(api.inviteMe).mockResolvedValue({ code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0 });
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  const line = await screen.findByText('친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›');
  expect(logEvent).toHaveBeenCalledWith('invite_card_view', { from: 'script_limit' });
  const dialog = screen.container.queryAll((node) => typeof node.props.onDismiss === 'function')[0];
  const onDismiss = dialog.props.onDismiss as () => void;
  await fireEvent.press(line);
  // 확인창이 완전히 닫힌 뒤(onDismiss)에만 연다. 공유 뒤 확인창은 다시 뜨지 않는다.
  expect(screen.queryByText('무료는 대본 3개까지 보관해요')).not.toBeOnTheScreen();
  expect(share).not.toHaveBeenCalled();
  await act(async () => onDismiss());
  expect(share).toHaveBeenCalledTimes(1);
  expect(jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'invite_share')).toEqual([
    ['invite_share', { from: 'script_limit', result: 'shared' }],
  ]);
  expect(freeLimitLogs()).toEqual([
    ['free_limit_shown', { kind: 'script', from: 'reading_new' }],
    ['free_limit_action', { kind: 'script', action: 'invite' }],
  ]);
  expect(screen.queryByText('무료는 대본 3개까지 보관해요')).not.toBeOnTheScreen();
});

test('초대가 닫힌 서버(404)에서는 무료 대본 팝업에 친구 초대 줄이 없다', async () => {
  jest.mocked(api.importScript).mockRejectedValueOnce(new ApiError(403, 'limit', 'free_script_limit'));
  jest.mocked(api.inviteMe).mockRejectedValue(new ApiError(404, 'closed', 'invite_unavailable'));
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  await render(<ReadingNew />);
  await paste();
  await fireEvent.press(screen.getByText('다음'));

  expect(await screen.findByText('Pro 보기')).toBeOnTheScreen();
  await act(async () => {});
  expect(screen.queryByText('친구 초대하면 둘 다 Pro 1개월 · 초대하기 ›')).not.toBeOnTheScreen();
});
