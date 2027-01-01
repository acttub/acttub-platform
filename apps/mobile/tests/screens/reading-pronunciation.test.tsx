import { act, fireEvent, render, screen } from '@testing-library/react-native';
import { AppState } from 'react-native';

import PronunciationReportScreen from '@/app/reading/pronunciation';
import { api } from '@/lib/api';
import { fetchSession } from '@/lib/reading/store';

let mockParams: Record<string, string> = { sessionId: 's1' };
const mockPlayer = { addListener: jest.fn(), play: jest.fn(), seekTo: jest.fn(async () => undefined), remove: jest.fn(), pause: jest.fn() };

// 화면이 보이고 가려지는 것 — focus()·blur() 로 바꾼다.
const mockFocus = { shown: true, listeners: new Set<() => void>() };
jest.mock('expo-router', () => {
  const { useEffect, useState } = jest.requireActual('react');
  return {
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void | (() => void)) => {
      const [shown, setShown] = useState(mockFocus.shown);
      useEffect(() => {
        const sync = () => setShown(mockFocus.shown);
        mockFocus.listeners.add(sync);
        return () => void mockFocus.listeners.delete(sync);
      }, []);
      useEffect(() => (shown ? effect() : undefined), [effect, shown]);
    },
  };
});
const setShown = (shown: boolean) =>
  act(async () => {
    mockFocus.shown = shown;
    mockFocus.listeners.forEach((l) => l());
  });
jest.mock('expo-audio', () => ({ createAudioPlayer: jest.fn(() => mockPlayer) }));
jest.mock('@/lib/audio-dispose', () => ({ disposeAudioPlayer: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { getPronunciationReport: jest.fn() } }));
const mockScript = { lines: [{ type: 'direction', text: '옥상, 밤' }, { type: 'dialogue', text: '그럼, 내가 힘들면 어떡해?' }], lineIds: ['l1', 'l2'] };
let mockCurrent: typeof mockScript | null = mockScript;
jest.mock('@/lib/reading/store', () => ({
  getCurrent: () => mockCurrent,
  fetchSession: jest.fn(async () => ({
    recordings: [
      {
        id: 'r1',
        line_id: 'l2',
        attempt_no: 1,
        duration_ms: 2000,
        content_type: 'audio/m4a',
        byte_size: 1,
        transcript: '그럼 내가 힘들면 어떡해',
        transcript_source: 'stt',
        playback_url: 'https://x/r1.m4a',
        playback_expires_at: '2999-01-01T00:00:00Z',
      },
    ],
  })),
}));

const getReport = api.getPronunciationReport as jest.Mock;

const done = {
  status: 'done',
  report: {
    summary: { sounds: 20, clearSounds: 18, clearRatio: 0.9, linesUsed: 1, linesSkipped: 0 },
    misheard: [{ lineNo: 2, word: '어떡해', heard: '어떻게' }],
    habit: { habit: 'CODA', label: '받침 소리가 흐려요', count: 2, examples: [] },
    skippedLines: [],
    lines: [{ lineNo: 2, text: '그럼, 내가 힘들면 어떡해?', marks: [{ index: 2, word: '힘들면', lpr: -5, startMs: 400, endMs: 800 }] }],
  },
};

beforeEach(() => {
  jest.clearAllMocks();
  jest.useRealTimers();
  mockParams = { sessionId: 's1' };
  mockCurrent = mockScript;
  mockFocus.shown = true;
  jest.spyOn(AppState, 'addEventListener').mockImplementation(() => ({ remove: () => undefined }) as never);
});

test('채점이 끝나면 다르게 들린 어절을 칠한 줄·습관·다른 말을 보이고, 그 어절만 이번 녹음에서 튼다(SOMA-606)', async () => {
  getReport.mockResolvedValue(done);
  await render(<PronunciationReportScreen />);

  expect(await screen.findByText('대사 1개에서 다르게 들린 말이 있어요')).toBeOnTheScreen();
  expect(screen.getByText('받침 소리가 흐려요')).toBeOnTheScreen();
  expect(screen.getByText('힘들면')).toBeOnTheScreen();
  expect(screen.getByText('어떡해 → 어떻게')).toBeOnTheScreen();

  await fireEvent.press(await screen.findByText("'힘들면' 듣기"));
  expect(mockPlayer.seekTo).toHaveBeenCalledWith(0.25, 0, 0);
  expect(mockPlayer.play).toHaveBeenCalled();
  await fireEvent.press(screen.getByText('다시 듣기'));
  expect(mockPlayer.play).toHaveBeenCalledTimes(2);
});

test('알림으로 바로 열어 대본을 불러오지 않았어도 보고서의 줄 id 로 그 줄의 녹음을 튼다', async () => {
  mockCurrent = null;
  getReport.mockResolvedValue({ ...done, report: { ...done.report, lines: [{ ...done.report.lines[0], line_id: 'l2' }] } });
  await render(<PronunciationReportScreen />);
  await fireEvent.press(await screen.findByText('다시 듣기'));
  expect(mockPlayer.play).toHaveBeenCalledTimes(1);
});

test('글이 같은 줄이 둘이면 보고서의 줄 id 가 가리키는 줄의 녹음만 튼다', async () => {
  mockCurrent = { lines: [{ type: 'dialogue', text: '응.' }, { type: 'dialogue', text: '응.' }], lineIds: ['l2', 'l9'] };
  getReport.mockResolvedValue({ ...done, report: { ...done.report, lines: [{ lineNo: 1, line_id: 'l9', text: '응.', marks: [] }] } });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText('응.')).toBeOnTheScreen();
  expect(screen.queryByText('다시 듣기')).toBeNull(); // 녹음은 l2 에만 있다
});

test('녹음의 새 주소를 받지 못하면 재생하지 못했다고 알린다', async () => {
  getReport.mockResolvedValue(done);
  const { recordings } = (await fetchSession('s1'))!;
  jest.mocked(fetchSession).mockResolvedValueOnce({ recordings: [{ ...recordings[0], playback_expires_at: '2000-01-01T00:00:00Z' }] } as never);
  await render(<PronunciationReportScreen />);
  const listen = await screen.findByText('다시 듣기');

  jest.mocked(fetchSession).mockResolvedValueOnce(null);
  await fireEvent.press(listen);
  expect(await screen.findByText('재생하지 못했어요. 목록을 다시 불러왔어요.')).toBeOnTheScreen();
  expect(mockPlayer.play).not.toHaveBeenCalled();
});

test('채점 중이면 기다림을 보이고 다시 물어 끝나면 보고서로 바꾼다', async () => {
  jest.useFakeTimers();
  getReport.mockResolvedValueOnce({ status: 'running', report: null }).mockResolvedValue(done);
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText(/보고서를 만들고 있어요/)).toBeOnTheScreen();
  await act(async () => {
    jest.advanceTimersByTime(4_000);
  });
  expect(await screen.findByText('대사 1개에서 다르게 들린 말이 있어요')).toBeOnTheScreen();
  expect(getReport).toHaveBeenCalledTimes(2);
});

test('15분 넘게 만드는 중이면 묻기를 멈추고 「아직 만들고 있어요」와 다시 확인을 보인다(SOMA-1169)', async () => {
  jest.useFakeTimers();
  getReport.mockResolvedValue({ status: 'running', report: null });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText(/나가도 괜찮아요/)).toBeOnTheScreen();

  await act(async () => {
    await jest.advanceTimersByTimeAsync(15 * 60_000 + 8_000);
  });
  expect(await screen.findByText('아직 만들고 있어요')).toBeOnTheScreen();
  const calls = getReport.mock.calls.length;
  expect(calls).toBeGreaterThan(200);
  await act(async () => {
    await jest.advanceTimersByTimeAsync(60_000);
  });
  expect(getReport).toHaveBeenCalledTimes(calls);

  getReport.mockResolvedValue(done);
  await fireEvent.press(screen.getByText('다시 확인'));
  expect(await screen.findByText('대사 1개에서 다르게 들린 말이 있어요')).toBeOnTheScreen();
});

test('쓸 줄이 없거나 실패·허용 밖이면 그 이유만 보인다', async () => {
  getReport.mockResolvedValue({ status: 'skipped', report: null });
  const view = await render(<PronunciationReportScreen />);
  expect(await screen.findByText('녹음된 내 대사가 없거나, 대본대로 읽은 줄이 없어서 보고서를 만들지 않았어요.')).toBeOnTheScreen();
  await view.unmount();

  getReport.mockRejectedValue(Object.assign(new Error('x'), { code: 'pronunciation_not_available' }));
  await render(<PronunciationReportScreen />);
  // 허용 밖(아직 이 사람에게 열지 않음)은 실패가 아니라 준비 중이라고 알린다(10/29).
  expect(await screen.findByText(/발음 보고서는 준비 중이에요/)).toBeOnTheScreen();
  expect(screen.queryByText(/보고서를 만들지 못했어요/)).not.toBeOnTheScreen();
});

test('칠할 어절이 없으면 다르게 들린 말이 없다고 한다', async () => {
  getReport.mockResolvedValue({ ...done, report: { ...done.report, misheard: [], habit: null, lines: [{ ...done.report.lines[0], marks: [] }] } });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText('다르게 들린 말이 없었어요')).toBeOnTheScreen();
});

test('한두 번 끊긴 것은 다시 묻고, 이어서 세 번 못 받으면 오류 화면의 「다시 시도」로 다시 묻는다', async () => {
  jest.useFakeTimers();
  getReport.mockRejectedValue(new Error('offline'));
  await render(<PronunciationReportScreen />);
  await act(async () => jest.advanceTimersByTimeAsync(4_000));
  expect(getReport).toHaveBeenCalledTimes(2);
  expect(screen.queryByText('보고서를 만들지 못했어요')).toBeNull();
  await act(async () => jest.advanceTimersByTimeAsync(4_000));
  expect(await screen.findByText('보고서를 만들지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('나중에 다시 열어 주세요.')).toBeOnTheScreen();

  getReport.mockResolvedValue({ status: 'skipped', report: null });
  await fireEvent.press(screen.getByText('다시 시도'));
  expect(await screen.findByText('만들 보고서가 없어요')).toBeOnTheScreen();
  expect(getReport).toHaveBeenCalledTimes(4);
});

test('다른 화면에 가려진 동안은 묻지 않고 15분에도 넣지 않으며, 돌아오면 바로 묻는다', async () => {
  jest.useFakeTimers();
  getReport.mockResolvedValue({ status: 'running', report: null });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText(/보고서를 만들고 있어요/)).toBeOnTheScreen();
  expect(getReport).toHaveBeenCalledTimes(1);

  await setShown(false);
  await act(async () => jest.advanceTimersByTimeAsync(20 * 60_000));
  expect(getReport).toHaveBeenCalledTimes(1);

  await setShown(true);
  expect(getReport).toHaveBeenCalledTimes(2);
  await act(async () => jest.advanceTimersByTimeAsync(4_000));
  expect(getReport).toHaveBeenCalledTimes(3);
  expect(screen.queryByText('아직 만들고 있어요')).toBeNull();
});

test('앱이 배경으로 가면 묻기를 멈추고, 돌아오면 바로 묻는다', async () => {
  const listeners: ((state: string) => void)[] = [];
  jest.mocked(AppState.addEventListener).mockImplementation((_type, fn) => {
    listeners.push(fn as (state: string) => void);
    return { remove: () => undefined } as never;
  });
  jest.useFakeTimers();
  getReport.mockResolvedValue({ status: 'running', report: null });
  await render(<PronunciationReportScreen />);
  await act(async () => listeners.forEach((l) => l('background')));
  await act(async () => jest.advanceTimersByTimeAsync(60_000));
  expect(getReport).toHaveBeenCalledTimes(1);

  await act(async () => listeners.forEach((l) => l('active')));
  expect(getReport).toHaveBeenCalledTimes(2);
});

test('칠한 어절에 상세 분석이 있으면 줄 밑 「상세 보고서」로 펼치고, 같은 어절의 아래쪽 문장은 겹쳐 보이지 않는다', async () => {
  const detail = {
    heard: "'힘들먼'처럼 들렸어요",
    where: "'면'의 모음 ㅕ가 ㅓ에 가까웠어요",
    kind: '모음이 바뀜',
    diff: 'ㅕ는 ㅣ에서 ㅓ로 미끄러지듯 열고, ㅓ는 입술을 편 채 턱을 내려요.',
    practice: "ㅣ에서 ㅓ로 미끄러지듯 '며-며-면', 그다음 '힘들면'.",
  };
  getReport.mockResolvedValue({
    status: 'done',
    report: {
      ...done.report,
      habit: null,
      misheard: [{ lineNo: 2, word: '힘들면', heard: `${detail.heard}. ${detail.where}` }, { lineNo: 2, word: '어떡해', heard: '어떻게' }],
      lines: [{ lineNo: 2, text: '그럼, 내가 힘들면 어떡해?', marks: [{ index: 2, word: '힘들면', lpr: -5, startMs: 400, endMs: 800, detail }] }],
    },
  });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText('상세 보고서')).toBeOnTheScreen();
  expect(screen.queryByText(detail.practice)).toBeNull();
  expect(screen.queryByText(/힘들면 → '힘들먼'처럼 들렸어요\. /)).toBeNull();
  expect(screen.getByText('어떡해 → 어떻게')).toBeOnTheScreen();

  expect(screen.queryByText("'힘들면' 듣기")).toBeNull(); // 분석이 있는 어절의 단어 듣기는 펼친 칸 안에 있다
  expect(screen.getByText('다시 듣기')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('상세 보고서'));
  expect(screen.getByText(`${detail.where} · ${detail.kind}`)).toBeOnTheScreen();
  await fireEvent.press(await screen.findByText("'힘들면' 듣기"));
  expect(mockPlayer.seekTo).toHaveBeenCalledWith(0.25, 0, 0);
  expect(screen.getByText(detail.diff)).toBeOnTheScreen();
  expect(screen.getByText(detail.practice)).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('상세 보고서'));
  expect(screen.queryByText(detail.practice)).toBeNull();
});

test('줄마다 또렷한 소리 점수를, 상세 보고서에는 어절 점수를 보여 주고 이전 보고서엔 줄 점수를 숨긴다', async () => {
  const detail = { heard: "'힘들먼'처럼 들렸어요", where: "'면'의 모음 ㅕ가 ㅓ에 가까웠어요", kind: '모음이 바뀜', diff: '차이', practice: '연습' };
  getReport.mockResolvedValue({
    status: 'done',
    report: {
      ...done.report,
      habit: null,
      misheard: [],
      lines: [{ lineNo: 2, text: '그럼, 내가 힘들면 어떡해?', sounds: 20, clearSounds: 18, marks: [{ index: 2, word: '힘들면', lpr: -4.96, startMs: 400, endMs: 800, detail }] }],
    },
  });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText('또렷한 소리 18/20 · 90%')).toBeOnTheScreen();
  expect(screen.queryByText(/0에 가까울수록/)).toBeNull();
  await fireEvent.press(screen.getByText('상세 보고서'));
  expect(screen.getByText('−5.0 · 0에 가까울수록 대본 소리에 가까워요')).toBeOnTheScreen();
});

test('이전 보고서(줄 소리 수 없음)는 줄 점수를 내지 않는다', async () => {
  getReport.mockResolvedValue({ ...done, report: { ...done.report, misheard: [], habit: null, lines: [{ ...done.report.lines[0], marks: [] }] } });
  await render(<PronunciationReportScreen />);
  expect(await screen.findByText('다르게 들린 말이 없었어요')).toBeOnTheScreen();
  expect(screen.queryByText(/또렷한 소리/)).toBeNull();
});
