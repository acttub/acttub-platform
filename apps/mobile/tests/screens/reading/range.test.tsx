import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { AppState, Dimensions, Keyboard, Linking, Platform, ScrollView, TextInput } from 'react-native';

import ReadingRange from '@/app/reading/range';
import { micPermissionState, requestMicPermission } from '@/hooks/use-reading-mic';
import { ApiError } from '@/lib/api-request';
import * as requestIds from '@/lib/request-id';
import { getCurrent, getCurrentSession, resetReadingState, updateCurrent } from '@/lib/reading/store';
import { isFirstReadingSession } from '@/lib/reading/first-reading';
import * as engine from '@/lib/reading/tts/engine';
import { voiceEngineFor } from '@/lib/reading/voice-engine';
import { logEvent } from '@/lib/analytics';

import { openFixtureScript, scriptDetail, sessionCard, TWO_ROLE_LINES } from './fixtures';

jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = require('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, default: storage };
});
const mockRouter = { dismissTo: jest.fn(), replace: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useLocalSearchParams: () => mockParams }));
jest.mock('@/hooks/use-reading-mic', () => ({ micPermissionState: jest.fn(), requestMicPermission: jest.fn() }));
const mockAskFirstReading = jest.fn(async (_scriptId: string) => undefined);
jest.mock('@/hooks/use-cloud-voice', () => ({ useCloudVoice: () => ({ askFirstReading: mockAskFirstReading, consentSheet: null }) }));
const mockLetGo = jest.fn();
jest.mock('@/lib/reading/tts/engine', () => ({ prepareInBackground: jest.fn(async () => undefined), hold: jest.fn(() => mockLetGo) }));
jest.mock('@/lib/reading/voice-engine', () => ({ voiceEngineFor: jest.fn(async () => 'device') }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

const TWO_SCENES = scriptDetail(
  [...TWO_ROLE_LINES, ['scene', '2장 거리'], ['dialogue', '서연', '어디 가?'], ['dialogue', '민재', '집에.']],
  {
    scenes: [
      { no: 1, title: '1장 카페', start_line_id: 'l2', end_line_id: 'l5', dialogue_count: 3 },
      { no: 2, title: null, start_line_id: 'l7', end_line_id: 'l8', dialogue_count: 2 },
      { no: 3, title: '사라진 장면', start_line_id: 'gone', end_line_id: 'l8', dialogue_count: 1 },
    ],
  },
);
const LAST_SESSION = {
  id: 'r1',
  status: 'completed' as const,
  my_character_ids: ['c1'],
  my_character_names: ['민재'],
  started_at: '2026-10-19T10:00:00Z',
  ended_at: null,
};

let appStateListeners: ((state: string) => void)[] = [];

beforeEach(async () => {
  jest.clearAllMocks();
  mockParams = {};
  appStateListeners = [];
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, fn) => {
    appStateListeners.push(fn as (state: string) => void);
    return { remove: () => (appStateListeners = appStateListeners.filter((l) => l !== fn)) } as never;
  });
  jest.mocked(micPermissionState).mockResolvedValue('granted');
  jest.mocked(requestMicPermission).mockResolvedValue('granted');
  // 핸즈프리·속도는 기기에 남는다 — 테스트끼리 섞이지 않게 비운다.
  await require('@react-native-async-storage/async-storage').default.removeItem('acttub.reading.listenPrefs');
  // 대본마다 기억하는 가리기도 비운다 — 요약(SOMA-1290)에 「가리기 켬」이 앞 테스트에서 새지 않게.
  await require('@react-native-async-storage/async-storage').default.removeItem('acttub.reading.devicePrefs');
});

async function show(detail = TWO_SCENES) {
  const { server } = await openFixtureScript(detail);
  await render(<ReadingRange />);
  return server;
}

const startButton = (_count: number) => screen.getByText(/^(이 구간 대사 \d+개 연습하기|마이크 켜고 시작하기)$/);
/** 넘기기·속도·가리기는 한 줄 요약으로 접혀 있다 — [바꾸기]로 그 자리에서 편다(SOMA-1290). */
const expandSettings = () => fireEvent.press(screen.getByRole('button', { name: /^바꾸기/ }));

test('현재 대본이 없으면 내 대본으로 돌아가는 길을 보여 준다', async () => {
  resetReadingState();
  await render(<ReadingRange />);

  await fireEvent.press(screen.getByText('내 대본으로'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
});

test('처음 연습하는 대본은 대본 전체가 기본 구간이고, 배역을 안 고르면 「전체 듣기」로 시작한다(1.1.1)', async () => {
  await show();

  expect(screen.getByText('누구로, 어디를 연습할까요?')).toBeOnTheScreen();
  expect(screen.getByText('봄날의 대화 · 대사 5개')).toBeOnTheScreen();
  expect(screen.getByText('구간')).toBeOnTheScreen();
  expect(screen.getByText('전체 듣기 · 대사 5개')).toBeOnTheScreen();
  expect(screen.queryByLabelText('내 대사 가리기')).not.toBeOnTheScreen();
  expect(screen.queryByText('내 차례 넘기기')).not.toBeOnTheScreen();
  expect(engine.prepareInBackground).toHaveBeenCalledTimes(1);

  await fireEvent.press(screen.getByText('민재'));
  expect(screen.queryByText('전체 듣기 · 대사 5개')).not.toBeOnTheScreen();
  await expandSettings();
  expect(screen.getByText('내 차례 넘기기')).toBeOnTheScreen();
  expect(startButton(5)).toBeOnTheScreen();
});

test('전체 듣기: 내 배역 없이 마이크를 묻지 않고 녹음 없는 회차를 만든다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  const server = await show();
  await fireEvent.press(screen.getByText('전체 듣기 · 대사 5개'));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(requestMicPermission).not.toHaveBeenCalled();
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: [], advance: 'manual', record: false }));
});

test('내 차례 넘기기(SOMA-1053): 셋 중 기본은 목소리로 넘기기이고, 고른 것의 설명만 한 줄 보인다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  expect(screen.getByRole('radio', { name: '목소리로 넘기기' })).toBeSelected();
  expect(screen.getByText('말을 마치면 다음 대사로 넘어가요')).toBeOnTheScreen();
  expect(screen.queryByText('[다음]을 눌러야 넘어가요. 녹음은 그대로 해요')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByRole('radio', { name: '[다음]으로만 넘기기' }));
  expect(screen.getByRole('radio', { name: '[다음]으로만 넘기기' })).toBeSelected();
  expect(screen.getByText('[다음]을 눌러야 넘어가요. 녹음은 그대로 해요')).toBeOnTheScreen();
  expect(screen.queryByText('말을 마치면 다음 대사로 넘어가요')).not.toBeOnTheScreen();
  expect(screen.queryByLabelText('쉬는 시간')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('radio', { name: '목소리로 넘기기' }));

  await fireEvent.press(startButton(5));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ advance: 'silence', record: true })));
  expect(logEvent).toHaveBeenCalledWith('reading_advance_mode', { mode: 'voice' });
});

test('[다음]으로만 넘기기: 마이크를 묻고 녹음하는 manual 회차로 시작하며, 고른 값을 기억한다(SOMA-1053)', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  await fireEvent.press(screen.getByRole('radio', { name: '[다음]으로만 넘기기' }));
  await fireEvent.press(startButton(5));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(requestMicPermission).toHaveBeenCalled();
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], advance: 'manual', record: true }));
  expect(logEvent).toHaveBeenCalledWith('reading_advance_mode', { mode: 'manual' });
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  expect(JSON.parse(await AsyncStorage.getItem('acttub.reading.listenPrefs'))).toEqual(expect.objectContaining({ advanceMode: 'manual', handsFree: false }));
});

test('예전 판이 남긴 자동 넘김(handsFree=true)은 「정한 시간 쉬고 넘기기」로 골라 둔다(SOMA-1053)', async () => {
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ handsFree: true, rate: 1, pauseSec: 4 }));
  await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  await waitFor(() => expect(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' })).toBeSelected());
  expect(screen.getByLabelText('쉬는 시간')).toHaveDisplayValue('4');
});

test('전체 듣기는 넘김 방식 이벤트를 남기지 않는다', async () => {
  await show();
  await fireEvent.press(screen.getByText('전체 듣기 · 대사 5개'));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(logEvent).not.toHaveBeenCalledWith('reading_advance_mode', expect.anything());
});

test('정한 시간 쉬고 넘기기·쉬는 시간·읽는 속도: 고른 값을 기억하고, 그 회차는 마이크 없이 timed 로 시작한다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  expect(screen.queryByLabelText('쉬는 시간')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' }));
  // 켜면 쉬는 시간 입력칸이 보이고 기본은 2초다. 범위 밖은 안내만 하고 받지 않는다.
  expect(screen.getByLabelText('쉬는 시간')).toHaveDisplayValue('2');
  await fireEvent.changeText(screen.getByLabelText('쉬는 시간'), '40');
  expect(screen.getByText('0.5~30초 사이로 적어 주세요')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('쉬는 시간'), '3.5');
  expect(screen.queryByText('0.5~30초 사이로 적어 주세요')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByLabelText('읽는 속도 1.2배'));
  expect(screen.getByLabelText('읽는 속도 1.2배')).toBeSelected();

  await fireEvent.press(startButton(5));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(requestMicPermission).not.toHaveBeenCalled();
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], advance: 'timed', record: false }));
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  expect(JSON.parse(await AsyncStorage.getItem('acttub.reading.listenPrefs'))).toEqual({ advanceMode: 'timed', handsFree: true, rate: 1.2, pauseSec: 3.5, directionVoice: false });
  expect(logEvent).toHaveBeenCalledWith('reading_advance_mode', { mode: 'timed' });
});

test('정한 시간 쉬고 넘기기에서 쉬는 시간이 범위 밖이면 시작 버튼이 막힌다(1.2.0 QA 12/1)', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  await fireEvent.press(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' }));
  await fireEvent.changeText(screen.getByLabelText('쉬는 시간'), '0');
  expect(startButton(5)).toBeDisabled();
  await fireEvent.press(startButton(5));
  expect(server.startSession).not.toHaveBeenCalled();
  await fireEvent.changeText(screen.getByLabelText('쉬는 시간'), '1');
  expect(startButton(5)).toBeEnabled();
});

test('시작하기 전에 대본의 첫 리딩 고품질 목소리 동의를 먼저 확인한다(SOMA-917)', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(startButton(5));

  await waitFor(() => expect(server.startSession).toHaveBeenCalledTimes(1));
  expect(mockAskFirstReading).toHaveBeenCalledWith('s1');
  expect(mockAskFirstReading.mock.invocationCallOrder[0]).toBeLessThan(server.startSession.mock.invocationCallOrder[0]);
});

test('배역과 대사 보기를 골라 시작하면 회차를 만들고 대사 보기를 기억한 뒤 실행 화면으로 간다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('서연'));
  await expandSettings();
  // 가리기는 「내 대사 가리기」 스위치 하나다(UX 가이드, 10/28).
  await fireEvent(screen.getByLabelText('내 대사 가리기'), 'valueChange', true);

  await fireEvent.press(startButton(5));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledWith('s1', {
    request_id: expect.stringMatching(/^[0-9a-f-]{36}$/),
    my_character_ids: ['c1', 'c2'],
    mode: 'read',
    start_line_id: 'l2',
    end_line_id: 'l8',
    advance: 'silence',
    record: true,
  });
  expect(getCurrent()?.maskMode).toBe('mine');
});

test('고른 배역 카드를 다시 누르면 그 배역을 뺀다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  expect(screen.getByRole('checkbox', { name: /^민재 / })).toBeChecked();
  await fireEvent.press(screen.getByText('민재'));
  expect(screen.getByRole('checkbox', { name: /^민재 / })).not.toBeChecked();
});

test('장면으로 찾기 탭에서 장면 카드를 고르면 그 장면 안 대사로 구간을 정한다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('장면 2'));
  await fireEvent.press(startButton(2));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ start_line_id: 'l7', end_line_id: 'l8' })));
  expect(screen.queryByText('장면 3')).not.toBeOnTheScreen();
});

test('연습한 적이 있으면 최근 구간을 먼저 보이고 가장 최근 구간과 지난 배역을 골라 둔다', async () => {
  const startedAt = new Date().toISOString();
  const { server } = await openFixtureScript({ ...TWO_SCENES, last_session: LAST_SESSION });
  server.listSessions.mockResolvedValue({
    sessions: [
      sessionCard({ id: 'r2', ordinal: 2, started_at: startedAt, range: { start_dialogue_no: 4, end_dialogue_no: 5 }, range_name: { kind: 'scene', scene_no: 2, scene_title: null, start: 4, end: 5 } }),
      sessionCard({ id: 'r1', ordinal: 1, started_at: '2026-01-01T00:00:00Z', range: { start_dialogue_no: 4, end_dialogue_no: 5 } }),
      sessionCard({ id: 'r0', ordinal: 0, started_at: '2025-12-31T00:00:00Z', range: { start_dialogue_no: 1, end_dialogue_no: 9 } }),
    ],
  });
  await render(<ReadingRange />);

  expect(await screen.findAllByText('장면 2')).not.toHaveLength(0);
  expect(screen.getByRole('checkbox', { name: /^민재 / })).toBeChecked();
  expect(server.listSessions).toHaveBeenCalledWith('s1');

  await fireEvent.press(startButton(2));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], start_line_id: 'l7', end_line_id: 'l8' })));
});

test('최근 구간을 띄운 채로 날짜가 바뀌면 다시 그릴 때 오늘이 어제로 바뀐다', async () => {
  jest.useFakeTimers({ now: new Date(2026, 11, 25, 23, 59) });
  try {
    const { server } = await openFixtureScript({ ...TWO_SCENES, last_session: LAST_SESSION });
    server.listSessions.mockResolvedValue({ sessions: [sessionCard({ started_at: new Date().toISOString() })] });
    await render(<ReadingRange />);
    expect(await screen.findByText(/회차 · 오늘/)).toBeOnTheScreen();
    jest.setSystemTime(new Date(2026, 11, 26, 0, 1));
    await screen.rerender(<ReadingRange />);
    expect(screen.getByText(/회차 · 어제/)).toBeOnTheScreen();
  } finally {
    jest.useRealTimers();
  }
});

test('최근 연습 탭에 처음부터 끝까지를 고르면 그 구간으로 바꾼다', async () => {
  const startedAt = new Date().toISOString();
  const { server } = await openFixtureScript({ ...TWO_SCENES, last_session: LAST_SESSION });
  server.listSessions.mockResolvedValue({
    sessions: [
      sessionCard({ id: 'r2', started_at: startedAt, range: { start_dialogue_no: 4, end_dialogue_no: 5 }, range_name: { kind: 'dialogues', scene_no: null, scene_title: null, start: 4, end: 5 } }),
      sessionCard({ id: 'r1', started_at: '2026-01-01T00:00:00Z', range: { start_dialogue_no: 1, end_dialogue_no: 5 } }),
    ],
  });
  await render(<ReadingRange />);
  await screen.findByText('대사 4~5번');

  await fireEvent.press(screen.getByText('처음부터 끝까지'));
  expect(startButton(5)).toBeOnTheScreen();
});

test('회차 목록을 못 불러오면 최근 구간 없이 대본 전체로 시작한다', async () => {
  const { server } = await openFixtureScript({ ...TWO_SCENES, last_session: LAST_SESSION });
  server.listSessions.mockRejectedValue(new Error('offline'));
  await render(<ReadingRange />);

  expect(startButton(5)).toBeOnTheScreen();
});

test('회차 상세의 이 구간으로 다시 연습은 넘긴 배역과 구간을 골라 둔다', async () => {
  mockParams = { roles: 'c2,unknown', start: 'l4', end: 'l5' };
  await show();

  expect(screen.getByRole('checkbox', { name: /^서연 / })).toBeChecked();
  expect(screen.getByRole('checkbox', { name: /^민재 / })).not.toBeChecked();
  expect(startButton(2)).toBeOnTheScreen();
});

test('들어올 때는 마이크를 묻지 않고, 시작을 누르면 OS 창으로 물어 허락하면 시작한다(SOMA-772)', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  expect(requestMicPermission).not.toHaveBeenCalled();

  await fireEvent.press(startButton(5));
  expect(requestMicPermission).toHaveBeenCalledTimes(1);
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledTimes(1);
});

test('OS 창에서 거절하면 시작하지 않고 머물고, 다시 누르면 또 묻는다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  jest.mocked(requestMicPermission).mockResolvedValue('denied');
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));

  await fireEvent.press(startButton(5));
  await fireEvent.press(startButton(5));
  expect(requestMicPermission).toHaveBeenCalledTimes(2);
  expect(server.startSession).not.toHaveBeenCalled();
  expect(screen.queryByText('설정에서 마이크 켜기')).not.toBeOnTheScreen();
});

test('다시 물을 수 없게 거절돼 있으면 시작을 누를 때 설정에서 마이크 켜기 안내와 설정 바로가기를 띄우고, 켜고 돌아오면 시작할 수 있다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('blocked');
  jest.mocked(requestMicPermission).mockResolvedValue('blocked');
  const openSettings = jest.spyOn(Linking, 'openSettings').mockResolvedValue(undefined);
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));

  expect(await screen.findByText('마이크 권한이 필요해요')).toBeOnTheScreen();
  await fireEvent.press(startButton(5));
  expect(await screen.findByText('설정에서 마이크 켜기')).toBeOnTheScreen();
  await fireEvent.press(screen.getAllByText('설정 열기').at(-1)!);
  expect(openSettings).toHaveBeenCalledTimes(1);
  expect(server.startSession).not.toHaveBeenCalled();

  jest.mocked(micPermissionState).mockResolvedValue('granted');
  await act(async () => appStateListeners.forEach((l) => l('background')));
  expect(screen.getByText('마이크 권한이 필요해요')).toBeOnTheScreen();
  await act(async () => appStateListeners.forEach((l) => l('active')));
  await waitFor(() => expect(screen.queryByText('마이크 권한이 필요해요')).not.toBeOnTheScreen());
  jest.mocked(requestMicPermission).mockResolvedValue('granted');
  await fireEvent.press(startButton(5));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledTimes(1));
});

test('마이크를 쓰지 않는 전체 듣기에는 마이크 안내를 보이지 않는다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('blocked');
  await show();
  const role = () => screen.getByRole('checkbox', { name: /^민재 / });
  await fireEvent.press(role());
  expect(await screen.findByText('마이크 권한이 필요해요')).toBeOnTheScreen();
  await fireEvent.press(role());
  expect(screen.queryByText('마이크 권한이 필요해요')).not.toBeOnTheScreen();
});

test('구간 안에 내 대사가 없으면 서버에 보내지 않고 알린다', async () => {
  const server = await show(scriptDetail([['dialogue', '민재', '오늘 왔구나.'], ['dialogue', '서연', '응.']], {
    scenes: [
      { no: 1, title: null, start_line_id: 'l1', end_line_id: 'l1', dialogue_count: 1 },
      { no: 2, title: null, start_line_id: 'l2', end_line_id: 'l2', dialogue_count: 1 },
    ],
  }));
  await fireEvent.press(screen.getByText('서연'));
  await fireEvent.press(screen.getByText('장면 1'));
  await fireEvent.press(startButton(1));
  expect(screen.getByText('구간 안에 내 대사가 없어요. 구간이나 배역을 바꿔 주세요.')).toBeOnTheScreen();
  expect(server.startSession).not.toHaveBeenCalled();
});

test.each([
  ['empty_range', '구간 안에 내 대사가 없어요. 구간이나 배역을 바꿔 주세요.'],
  ['invalid_characters', '내 배역을 하나 이상 골라 주세요.'],
  ['session_limit', '한 대본에 연습 기록을 1,000개까지 둘 수 있어요. 지난 기록을 지우면 다시 시작할 수 있어요.'],
  ['script_not_found', 'gone'],
])('서버가 %s 로 거절하면 이유를 알리고 머문다', async (code, message) => {
  const server = await show();
  server.startSession.mockRejectedValue(new ApiError(422, 'gone', code, code));
  await fireEvent.press(screen.getByText('민재'));

  await fireEvent.press(startButton(5));
  expect(await screen.findByText('연습을 시작하지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText(message)).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalled();
  expect(startButton(5)).toBeOnTheScreen();
});

test('배역을 고르고 회차 시작을 재시도해도 요청 번호는 처음 한 번만 만든다', async () => {
  const makeId = jest.spyOn(requestIds, 'newRequestId');
  try {
    const server = await show();
    server.startSession.mockRejectedValueOnce(new ApiError(503, '잠시 뒤 다시 시도해 주세요.'));
    await fireEvent.press(screen.getByText('민재'));
    await fireEvent.press(startButton(5));
    await fireEvent.press(await screen.findByText('확인'));
    await fireEvent.press(startButton(5));

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
    expect(makeId).toHaveBeenCalledTimes(1);
    const body = expect.objectContaining({ request_id: makeId.mock.results[0].value });
    expect(server.startSession).toHaveBeenCalledTimes(2);
    expect(server.startSession).toHaveBeenNthCalledWith(1, 's1', body);
    expect(server.startSession).toHaveBeenNthCalledWith(2, 's1', body);
  } finally {
    makeId.mockRestore();
  }
});

test('시작 요청 중에는 「시작하는 중」으로 바꾸고 다시 누를 수 없다', async () => {
  const server = await show();
  let answer: () => void = () => undefined;
  server.startSession.mockImplementation(() => new Promise((resolve) => (answer = () => resolve({} as never))));
  await fireEvent.press(screen.getByText('민재'));

  const pressing = fireEvent.press(startButton(5));
  expect(await screen.findByText('시작하는 중')).toBeDisabled();
  await fireEvent.press(screen.getByText('시작하는 중'));
  await act(async () => answer());
  await pressing;
  expect(server.startSession).toHaveBeenCalledTimes(1);
});

test('배역이 하나뿐인 대본은 그 배역을 골라 둔다', async () => {
  await show(scriptDetail([['dialogue', '민재', '혼자야.']]));

  expect(startButton(1)).toBeOnTheScreen();
  expect(screen.getByRole('checkbox', { name: /^민재/ })).toBeChecked();
});

test('SOMA-709: 배역 칩은 이름 옆에 대사 수를 보이고, 함께 말하는 줄의 묶음 배역은 칩에 두지 않는다', async () => {
  const detail = scriptDetail([...TWO_ROLE_LINES, ['dialogue', '민재, 서연', '같이 가!']]);
  detail.characters[2] = { ...detail.characters[2], member_ids: ['c1', 'c2'] };
  await show(detail);

  expect(screen.getByRole('checkbox', { name: /^민재 / })).toBeOnTheScreen();
  expect(screen.getByText('2')).toBeOnTheScreen();
  expect(screen.getByText('1')).toBeOnTheScreen();
  expect(screen.queryByRole('checkbox', { name: /^민재, 서연/ })).not.toBeOnTheScreen();
});

test('SOMA-709: 고른 배역의 구간 안 대사가 2줄 이하면 처음 안내 대신 노란 안내를 보이고, 시작은 막지 않는다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('서연'));

  expect(screen.getByText('이 구간엔 서연 대사가 2개뿐이에요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('민재'));
  expect(screen.queryByText(/대사가 \d줄뿐이에요/)).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('민재'));

  await fireEvent.press(startButton(5));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c2'] })));
});

test('SOMA-934: 대사가 10줄 넘는 대본도 첫 연습을 처음 10줄로 줄이지 않는다 — 리딩 화면이 10줄씩 끊어 보인다. 대사가 적은 배역은 노란 안내', async () => {
  const lines: Parameters<typeof scriptDetail>[0] = [];
  for (let i = 0; i < 12; i++) lines.push(['dialogue', i === 3 ? '서연' : '민재', `대사 ${i + 1}`]);
  await show(scriptDetail(lines));
  await fireEvent.press(screen.getByText('민재'));
  expect(screen.queryByText('처음 10줄 · 추천')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('서연'));
  expect(screen.getByText('이 구간엔 서연 대사가 1개뿐이에요')).toBeOnTheScreen();
});

test('SOMA-597: 배역이 하나뿐이면 처음부터 골라져 있고 혼자 하는 대본 안내를 보인다', async () => {
  await show(scriptDetail([
    ['dialogue', '민지', '그래서 더 말하기 싫었어.'],
    ['dialogue', '민지', '네가 그걸 아니까.'],
  ]));

  expect(screen.getByRole('checkbox', { name: /민지/ })).toBeChecked();
  expect(screen.getByText('2문장 · 혼자 하는 대본')).toBeOnTheScreen();
});

test('pen R8.3: 구간은 장면으로 찾기·대사로 찾기 탭으로 나뉘고, 장면 카드에 대사 수와 첫 대사를 보인다', async () => {
  await show();

  expect(screen.getByText('장면으로 찾기')).toBeOnTheScreen();
  expect(screen.getByText('대사로 찾기')).toBeOnTheScreen();
  expect(screen.queryByText('① 시작할 대사를 탭하세요')).not.toBeOnTheScreen();
  expect(screen.getByText('대사 2개 · 서연 어디 가?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('장면 2'));
  expect(screen.getByRole('radio', { name: /장면 2/ })).toBeChecked();
});

test('pen R8.4·R8.5: 대사로 찾기 탭에서 시작 대사 다음 끝 대사를 고르고, 전체 선택으로 되돌린다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('대사로 찾기'));

  expect(screen.getByText('① 시작할 대사를 탭하세요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('어디 가?'));
  expect(screen.getByText('② 끝낼 대사를 탭하세요')).toBeOnTheScreen();
  expect(screen.getByText('시작')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('집에.'));
  expect(screen.getByText('① 시작할 대사를 탭하세요')).toBeOnTheScreen();
  expect(screen.getByText('끝')).toBeOnTheScreen();

  await fireEvent.press(startButton(2));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ start_line_id: 'l7', end_line_id: 'l8' })));
});

const LONG = scriptDetail(Array.from({ length: 400 }, (_, i) => ['dialogue', i % 2 ? '서연' : '민재', `대사 ${i + 1}`] as const) as never);
const drawnLines = () => screen.getAllByText(/^대사 \d+$/).length;

test('수백 줄 대본의 「대사로 찾기」는 앞쪽만 그리고, 시작·끝 대사를 그대로 고른다', async () => {
  await show(LONG);
  await fireEvent.press(screen.getByText('대사로 찾기'));
  expect(drawnLines()).toBeLessThan(100);

  await fireEvent.press(screen.getByText('대사 2'));
  await fireEvent.press(screen.getByText('대사 5'));
  expect(screen.getByText('전체 듣기 · 대사 4개')).toBeOnTheScreen();
});

test('첫 리딩의 대본 미리 보기는 앞쪽만 그리고, 끝에 가까워지면 다음 줄을 더 그린다', async () => {
  mockParams = { first: '1' };
  await show(LONG);
  const before = drawnLines();
  expect(before).toBeLessThan(100);

  const preview = screen.getByLabelText('대본 미리 보기').children[0] as Parameters<typeof fireEvent.scroll>[0];
  const at = (y: number) => ({ nativeEvent: { contentOffset: { y }, contentSize: { height: 2000 }, layoutMeasurement: { height: 320 } } });
  await fireEvent.scroll(preview, at(100));
  expect(drawnLines()).toBe(before);
  await fireEvent.scroll(preview, at(1500));
  expect(drawnLines()).toBeGreaterThan(before);
});

test('pen R8.5: 끝 대사를 시작보다 앞에서 누르면 두 대사를 뒤바꾸고, 전체 선택은 대본 전체로 돌린다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('대사로 찾기'));
  await fireEvent.press(screen.getByText('집에.'));
  await fireEvent.press(screen.getByText('어디 가?'));
  expect(screen.getAllByText('시작')).toHaveLength(1);
  expect(startButton(2)).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('전체 선택'));
  expect(startButton(5)).toBeOnTheScreen();
});

test('고품질 목소리로 읽을 대본이면 기기 목소리 모델을 새로 받지 않게 알리고, 화면을 떠나면 모델을 놓는다', async () => {
  await show();
  await expect(jest.mocked(engine.prepareInBackground).mock.calls[0][0]).resolves.toBe(true);
  expect(mockLetGo).not.toHaveBeenCalled();
  await screen.unmount();
  expect(mockLetGo).toHaveBeenCalledTimes(1);

  jest.mocked(voiceEngineFor).mockResolvedValueOnce('cloud');
  await show();
  await expect(jest.mocked(engine.prepareInBackground).mock.calls[1][0]).resolves.toBe(false);
});

test('예시에서 온 대본(sample)은 목소리 모델을 미리 받지 않는다 — 미리 만든 음성으로 읽는다', async () => {
  await show({ ...TWO_SCENES, source: 'sample' });

  expect(screen.getByText('누구로, 어디를 연습할까요?')).toBeOnTheScreen();
  expect(engine.prepareInBackground).not.toHaveBeenCalled();
});

test('SOMA-727: 대사가 한 줄뿐인 대본은 같은 안내 자리에 나눠 읽는 길을 알린다(팝업 없음)', async () => {
  await show(scriptDetail([['dialogue', '세훈', '안 돼 편지까지 썼잖아 이제는 정말 안 돼 솔직하게 말씀드리자']]));

  expect(screen.getByText('대사가 하나뿐이라 한 번에 읽어요. 나눠 읽으려면 대본 보기에서 줄을 눌러 「나누기」를 고르세요.')).toBeOnTheScreen();
  expect(screen.queryByText('1문장 · 혼자 하는 대본')).not.toBeOnTheScreen();
  expect(screen.queryByRole('alert')).not.toBeOnTheScreen();
});

// ── SOMA-1290: 넘기기·속도·가리기를 한 줄 요약으로 접는다 ─────────────────────────────────────
const summary = (text: string) => screen.getByText(text);

test('SOMA-1290: 기본은 배역·구간·시작만 보이고 넘기기·속도·가리기는 지금 값을 한 줄로 접어 둔다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));

  expect(screen.getByText('내 배역')).toBeOnTheScreen();
  expect(screen.getByText('구간')).toBeOnTheScreen();
  expect(startButton(5)).toBeOnTheScreen();
  expect(summary('목소리로 넘기기 · 1배 · 가리기 끔')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: /^바꾸기/ })).toBeOnTheScreen();
  expect(screen.queryByText('내 차례 넘기기')).not.toBeOnTheScreen();
  expect(screen.queryByLabelText('내 대사 가리기')).not.toBeOnTheScreen();
  expect(screen.queryByText('읽는 속도')).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '접기' })).not.toBeOnTheScreen();
});

test('SOMA-1290: 요약은 남긴 값을 그대로 보이고, 정한 시간 넘기기면 쉬는 초까지 보인다', async () => {
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ advanceMode: 'timed', rate: 1.2, pauseSec: 4 }));
  await openFixtureScript(TWO_SCENES);
  await updateCurrent({ maskMode: 'mine' });
  await render(<ReadingRange />);
  await fireEvent.press(screen.getByText('민재'));

  expect(await screen.findByText('정한 시간 4초 · 1.2배 · 가리기 켬')).toBeOnTheScreen();
});

test('SOMA-1290: [바꾸기]는 그 자리에서 설정을 펴고 [접기]로 다시 접는다 — 바꾼 값이 요약에 든다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();

  expect(screen.getByText('내 차례 넘기기')).toBeOnTheScreen();
  expect(screen.getByLabelText('내 대사 가리기')).toBeOnTheScreen();
  expect(screen.getByText('읽는 속도')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: /^바꾸기/ })).not.toBeOnTheScreen();
  // 팝업·시트가 아니다 — 배역·구간·시작이 같은 화면에 그대로 있다.
  expect(screen.getByText('구간')).toBeOnTheScreen();
  expect(startButton(5)).toBeOnTheScreen();

  await fireEvent(screen.getByLabelText('내 대사 가리기'), 'valueChange', true);
  await fireEvent.press(screen.getByLabelText('읽는 속도 0.8배'));
  await fireEvent.press(screen.getByRole('button', { name: '접기' }));

  expect(screen.queryByText('내 차례 넘기기')).not.toBeOnTheScreen();
  expect(summary('목소리로 넘기기 · 0.8배 · 가리기 켬')).toBeOnTheScreen();
});

test('SOMA-1290: 편 상태에서 바꾼 넘기기·속도·쉬는 시간은 다음 리딩에도 남는다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  await fireEvent.press(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' }));
  await fireEvent.changeText(screen.getByLabelText('쉬는 시간'), '5');
  await fireEvent.press(screen.getByLabelText('읽는 속도 1.5배'));
  await fireEvent.press(screen.getByRole('button', { name: '접기' }));
  expect(summary('정한 시간 5초 · 1.5배 · 가리기 끔')).toBeOnTheScreen();

  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  expect(JSON.parse(await AsyncStorage.getItem('acttub.reading.listenPrefs'))).toEqual({ advanceMode: 'timed', handsFree: true, rate: 1.5, pauseSec: 5, directionVoice: false });

  await screen.unmount();
  await render(<ReadingRange />);
  await fireEvent.press(screen.getByText('민재'));
  expect(await screen.findByText('정한 시간 5초 · 1.5배 · 가리기 끔')).toBeOnTheScreen();
});

test('SOMA-1290: 전체 듣기(배역 없음)는 요약도 편 설정도 속도만이다', async () => {
  await show();

  expect(summary('1배')).toBeOnTheScreen();
  await expandSettings();
  expect(screen.getByText('읽는 속도')).toBeOnTheScreen();
  expect(screen.queryByText('내 차례 넘기기')).not.toBeOnTheScreen();
  expect(screen.queryByLabelText('내 대사 가리기')).not.toBeOnTheScreen();
});

test('SOMA-1290: 독백(배역 1명)은 요약도 편 설정도 가리기·속도만이고 넘기기는 없다', async () => {
  await show(scriptDetail([['dialogue', '민지', '그래서 더 말하기 싫었어.'], ['dialogue', '민지', '네가 그걸 아니까.']]));

  expect(summary('1배 · 가리기 끔')).toBeOnTheScreen();
  await expandSettings();
  expect(screen.getByLabelText('내 대사 가리기')).toBeOnTheScreen();
  expect(screen.getByText('읽는 속도')).toBeOnTheScreen();
  expect(screen.queryByText('내 차례 넘기기')).not.toBeOnTheScreen();
});

test('SOMA-1290: 쉬는 시간은 칸을 떠나거나 접을 때 0.5~30초 안으로 맞추고, 숫자가 아니면 마지막 바른 값으로 돌린다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  await expandSettings();
  await fireEvent.press(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' }));
  const field = () => screen.getByLabelText('쉬는 시간');

  await fireEvent.changeText(field(), '40');
  await fireEvent(field(), 'blur');
  expect(field()).toHaveDisplayValue('30');
  await fireEvent.changeText(field(), '0.2');
  await fireEvent(field(), 'blur');
  expect(field()).toHaveDisplayValue('0.5');
  await fireEvent.changeText(field(), 'ab');
  await fireEvent(field(), 'blur');
  expect(field()).toHaveDisplayValue('0.5');

  // 칸을 떠나지 않고 [접기]를 눌러도 맞춘 값으로 요약한다.
  await fireEvent.changeText(field(), '99');
  await fireEvent.press(screen.getByRole('button', { name: '접기' }));
  expect(summary('정한 시간 30초 · 1배 · 가리기 끔')).toBeOnTheScreen();
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  expect(JSON.parse(await AsyncStorage.getItem('acttub.reading.listenPrefs'))).toEqual(expect.objectContaining({ pauseSec: 30 }));
  expect(startButton(5)).toBeEnabled();
});

test('SOMA-1290: 첫 리딩은 지금처럼 배역만 묻고 설정 요약을 두지 않는다', async () => {
  mockParams = { first: '1' };
  await show();
  expect(screen.queryByRole('button', { name: /^바꾸기/ })).not.toBeOnTheScreen();
  expect(screen.queryByText(/가리기 (켬|끔)/)).not.toBeOnTheScreen();
});

// ── 첫 리딩 모드(10/29) — 배역만 묻고 대본 전체를 처음부터 ─────────────────────────────────────
test('첫 리딩이면 배역만 묻고 대사 보기·구간은 보이지 않으며, 대본 전체를 처음부터 시작한다', async () => {
  mockParams = { first: '1' };
  const server = await show();

  expect(screen.getByText('어떤 배역을 읽으실 건가요?')).toBeOnTheScreen();
  expect(screen.queryByText('구간')).not.toBeOnTheScreen();
  expect(screen.queryByText('내 대사만 가리기')).not.toBeOnTheScreen();
  // 대본을 위에 먼저 보여 주고(11/2 우영), 그 아래 「읽을 배역」 카드에 대사 수를 보인다.
  expect(screen.getByLabelText('대본 미리 보기')).toBeOnTheScreen();
  expect(screen.getByText('읽을 배역')).toBeOnTheScreen();
  expect(screen.getAllByText(/^대사 \d+개$/).length).toBeGreaterThan(0);

  await fireEvent.press(screen.getByRole('checkbox', { name: /민재/ }));
  await fireEvent.press(screen.getByText('처음부터 읽기'));

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], start_line_id: 'l2', end_line_id: 'l8' }));
  expect(isFirstReadingSession(getCurrentSession()?.id)).toBe(true);
});

test('첫 리딩은 목소리 정하기를 거치지 않으므로 배역을 고르는 동안 늦게 채워진 성별의 목소리를 받아 둔다', async () => {
  const filled = { ...TWO_SCENES, characters: TWO_SCENES.characters.map((c, i) => ({ ...c, gender: 'f' as const, voice: `F${i + 1}` })) };
  jest.useFakeTimers();
  try {
    for (const [params, voices] of [[{ first: '1' }, ['F1', 'F2']], [{}, ['M1', 'F1']]] as const) {
      mockParams = params;
      const { server } = await openFixtureScript(TWO_SCENES);
      server.get.mockResolvedValue(filled);
      const { unmount } = await render(<ReadingRange />);
      await act(() => jest.advanceTimersByTimeAsync(2_000));
      expect(getCurrent()?.characters.map((c) => c.voice)).toEqual(voices);
      await unmount();
    }
  } finally {
    jest.useRealTimers();
  }
});

test('첫 리딩이 아니면 시작한 회차를 첫 리딩으로 적지 않는다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(startButton(5));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledTimes(1));
  expect(isFirstReadingSession(getCurrentSession()?.id)).toBe(false);
});

test('첫 리딩의 독백은 배역을 묻지 않고 바로 시작한다', async () => {
  mockParams = { first: '1' };
  const server = await show(scriptDetail([['dialogue', '민재', '안녕.'], ['dialogue', '민재', '잘 가.']]));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
});

// ── 여기서부터 읽기(SOMA-1071) — 대본 전체 보기에서 고른 줄부터 대본 끝까지 ─────────────────────────
test('SOMA-1071: 여기서부터 읽기는 지난 배역이 골라져 있으면 그 줄부터 대본 끝까지로 한 번 바로 시작한다', async () => {
  mockParams = { start: 'l4', end: 'l8', go: '1' };
  const server = await show({ ...TWO_SCENES, last_session: LAST_SESSION });

  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledTimes(1);
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], start_line_id: 'l4', end_line_id: 'l8' }));
  expect(mockAskFirstReading).toHaveBeenCalledWith('s1');
});

test('SOMA-1071: 여기서부터 읽기도 마이크를 허락받지 못하면 시작하지 않는다', async () => {
  jest.mocked(micPermissionState).mockResolvedValue('ask');
  jest.mocked(requestMicPermission).mockResolvedValue('denied');
  mockParams = { start: 'l4', end: 'l8', go: '1' };
  const server = await show({ ...TWO_SCENES, last_session: LAST_SESSION });

  await waitFor(() => expect(requestMicPermission).toHaveBeenCalledTimes(1));
  expect(server.startSession).not.toHaveBeenCalled();
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('SOMA-1071: 여기서부터 읽기에 고른 배역이 없으면 시작하지 않고 대사로 찾기 탭에 그 시작 줄을 보인 채 배역을 고르게 한다', async () => {
  mockParams = { start: 'l4', end: 'l8', go: '1' };
  const server = await show();

  expect(await screen.findByText('① 시작할 대사를 탭하세요')).toBeOnTheScreen();
  expect(screen.getByText('시작')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('checkbox', { name: /^민재 / }));
  expect(server.startSession).not.toHaveBeenCalled();

  await fireEvent.press(startButton(4));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ my_character_ids: ['c1'], start_line_id: 'l4', end_line_id: 'l8' })));
});

// ── SOMA-1117: 지문 읽어 주기 · 「인물」 탭 ────────────────────────────────────────────────
test('SOMA-1117: 지문 읽어 주기는 편 설정에 기본 꺼짐으로 있고, 켜면 요약 끝에 「지문 읽기」가 붙고 다음 리딩에도 남는다', async () => {
  await show();
  await fireEvent.press(screen.getByText('민재'));
  expect(summary('목소리로 넘기기 · 1배 · 가리기 끔')).toBeOnTheScreen();
  await expandSettings();
  expect(screen.getByText('지문을 기기 목소리로 읽고, 다 읽으면 다음 대사로 넘어가요')).toBeOnTheScreen();
  expect(screen.getByLabelText('지문 읽어 주기')).toHaveProp('value', false);

  await fireEvent(screen.getByLabelText('지문 읽어 주기'), 'valueChange', true);
  await fireEvent.press(screen.getByRole('button', { name: '접기' }));
  expect(summary('목소리로 넘기기 · 1배 · 가리기 끔 · 지문 읽기')).toBeOnTheScreen();
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  await waitFor(async () => expect(JSON.parse(await AsyncStorage.getItem('acttub.reading.listenPrefs')).directionVoice).toBe(true));

  await screen.unmount();
  await render(<ReadingRange />);
  await fireEvent.press(screen.getByText('민재'));
  expect(await screen.findByText('목소리로 넘기기 · 1배 · 가리기 끔 · 지문 읽기')).toBeOnTheScreen();
});

test('SOMA-1117: 독백은 켜 둔 지문 읽어 주기를 고르지도 요약하지도 않는다', async () => {
  const AsyncStorage = require('@react-native-async-storage/async-storage').default;
  await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: true }));
  await show(scriptDetail([['dialogue', '민지', '그래서 더 말하기 싫었어.'], ['dialogue', '민지', '네가 그걸 아니까.']]));

  expect(await screen.findByText('1배 · 가리기 끔')).toBeOnTheScreen();
  await expandSettings();
  expect(screen.queryByLabelText('지문 읽어 주기')).not.toBeOnTheScreen();
});

test('SOMA-1117: 첫 리딩은 지문 읽어 주기를 두지 않는다', async () => {
  mockParams = { first: '1' };
  await show();
  expect(screen.queryByLabelText('지문 읽어 주기')).not.toBeOnTheScreen();
  expect(screen.queryByText('인물')).not.toBeOnTheScreen();
});

test('SOMA-1117 「인물」 탭: 내 배역이 기본 인물이고, 장면마다 그 인물의 첫~마지막 대사를 카드로 보여 고르면 그 구간으로 시작한다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('인물'));

  expect(screen.getByRole('radio', { name: '민재' })).toBeSelected();
  expect(screen.getByRole('radio', { name: '서연' })).not.toBeSelected();
  expect(screen.getByText('1장 카페')).toBeOnTheScreen();
  expect(screen.getByText('대사 1~3번 · 이 인물 대사 2개')).toBeOnTheScreen();
  expect(screen.getByText('장면 2')).toBeOnTheScreen();
  expect(screen.getByText('대사 5번 · 이 인물 대사 1개')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('대사 5번 · 이 인물 대사 1개'));
  await fireEvent.press(startButton(1));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ start_line_id: 'l8', end_line_id: 'l8' })));
});

test('SOMA-1117 「인물」 탭: 「앞에서 N 대사 먼저」는 고른 카드의 시작을 대사 N개만큼 당기고(장면을 넘어도), 0~10 밖은 맞추고 숫자가 아니면 되돌린다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('인물'));
  await fireEvent.press(screen.getByText('대사 5번 · 이 인물 대사 1개'));
  const field = () => screen.getByLabelText('앞에서 먼저 읽을 대사 수');
  expect(field()).toHaveProp('value', '0');

  await fireEvent.changeText(field(), '2');
  // 장면 머리는 세지 않고 앞 장면 대사(3번)까지 간다. 고른 카드가 그대로 골라져 있다.
  // 앞 장면으로 넘어가면 거기 있는 이 인물의 대사(3번)도 센다.
  expect(screen.getByText('대사 3~5번 · 이 인물 대사 2개')).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: /대사 3~5번/ })).toBeChecked();

  await fireEvent.changeText(field(), 'abc');
  await fireEvent(field(), 'blur');
  expect(field()).toHaveProp('value', '2');

  // 칸을 떠나기 전에도 범위 안 값(10)으로 반영된다 — 그대로 [시작]을 눌러도 이전 값으로 시작하지 않는다. 대본 처음은 넘지 않는다.
  await fireEvent.changeText(field(), '40');
  expect(screen.getByText('대사 1~5번 · 이 인물 대사 3개')).toBeOnTheScreen();
  await fireEvent(field(), 'blur');
  expect(field()).toHaveProp('value', '10');

  await fireEvent.press(startButton(5));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ start_line_id: 'l2', end_line_id: 'l8' })));
});

test('SOMA-1117 「인물」 탭: 다른 인물을 골라 내 대사가 없는 구간이 되면 다른 탭처럼 시작할 때 알린다', async () => {
  const server = await show();
  await fireEvent.press(screen.getByText('민재'));
  await fireEvent.press(screen.getByText('인물'));
  await fireEvent.press(screen.getByRole('radio', { name: '서연' }));
  expect(screen.getByRole('radio', { name: '서연' })).toBeSelected();
  expect(screen.getByText('대사 2번 · 이 인물 대사 1개')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('대사 2번 · 이 인물 대사 1개'));
  await fireEvent.press(startButton(1));
  expect(await screen.findByText('구간 안에 내 대사가 없어요. 구간이나 배역을 바꿔 주세요.')).toBeOnTheScreen();
  expect(server.startSession).not.toHaveBeenCalled();
});

test('SOMA-1117 「인물」 탭: 대사가 있는 인물이 없으면 빈 안내를 보인다', async () => {
  // 서버가 센 대사 수가 모두 0인 대본 — 고를 인물이 없다.
  const detail = scriptDetail([['dialogue', '민재', '오늘 왔구나.'], ['dialogue', '서연', '응.']]);
  await show({ ...detail, characters: detail.characters.map((c) => ({ ...c, dialogue_count: 0 })) });
  await fireEvent.press(screen.getByText('인물'));
  expect(screen.getByText('이 인물의 대사가 없어요')).toBeOnTheScreen();
});

describe('숫자 칸은 숫자판에 가리지 않는다(SOMA-1414)', () => {
  const os = Platform.OS;
  const handlers: Record<string, (event?: unknown) => void> = {};
  const proto = ScrollView.prototype as unknown as { scrollTo: jest.Mock; getInnerViewRef: jest.Mock };

  beforeEach(() => {
    Platform.OS = 'android';
    jest.spyOn(Dimensions, 'get').mockReturnValue({ width: 400, height: 800, scale: 2, fontScale: 1 });
    jest.spyOn(Keyboard, 'addListener').mockImplementation(((name: string, handler: (event?: unknown) => void) => {
      handlers[name] = handler;
      return { remove: () => undefined };
    }) as never);
  });
  afterEach(() => {
    Platform.OS = os;
    jest.restoreAllMocks();
  });

  /** 화면 아래쪽(y 700)의 칸을 눌러 300짜리 숫자판이 뜬다. 보이는 칸은 800에서 500으로 준다. */
  async function openNumberPad(field: ReturnType<typeof screen.getByLabelText>) {
    await fireEvent(screen.getByTestId('reading-range-scroll'), 'layout', { nativeEvent: { layout: { x: 0, y: 0, width: 400, height: 500 } } });
    proto.getInnerViewRef.mockReturnValue({});
    jest.spyOn(TextInput.State, 'currentlyFocusedInput').mockReturnValue({
      measureLayout: (_to: unknown, done: (x: number, y: number, w: number, h: number) => void) => done(0, 700, 72, 40),
    } as never);
    await fireEvent(field, 'focus');
    expect(handlers.keyboardDidShow).toBeDefined();
    await act(async () => handlers.keyboardDidShow({ endCoordinates: { height: 300, screenY: 500 } }));
  }

  test('「앞에서 N 대사」를 누르면 화면이 숫자판만큼 줄고 그 칸이 보이는 자리로 올라온다', async () => {
    await show();
    await fireEvent.press(screen.getByText('민재'));
    await fireEvent.press(screen.getByText('인물'));
    await openNumberPad(screen.getByLabelText('앞에서 먼저 읽을 대사 수'));

    expect(screen.getByTestId('reading-range-scroll').parent).toHaveStyle({ paddingBottom: 300 });
    await waitFor(() => expect(proto.scrollTo).toHaveBeenCalledWith({ y: 700 + 40 + 24 - 500, animated: true }));
  });

  test('숫자판이 떠 있을 때 바깥을 처음 누르면 숫자판만 닫힌다 — 칸이 사라지기 전에 넣은 값이 고쳐진다', async () => {
    await show();
    expect(screen.getByTestId('reading-range-scroll').props.keyboardShouldPersistTaps).toBe('never');
  });

  test('「쉬는 시간」도 같다', async () => {
    await show();
    await fireEvent.press(screen.getByText('민재'));
    await expandSettings();
    await fireEvent.press(screen.getByRole('radio', { name: '정한 시간 쉬고 넘기기' }));
    await openNumberPad(screen.getByLabelText('쉬는 시간'));

    expect(screen.getByTestId('reading-range-scroll').parent).toHaveStyle({ paddingBottom: 300 });
    await waitFor(() => expect(proto.scrollTo).toHaveBeenCalledWith({ y: 700 + 40 + 24 - 500, animated: true }));
  });
});
