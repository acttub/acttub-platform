import AsyncStorage from '@react-native-async-storage/async-storage';
import Constants from 'expo-constants';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react-native';
import { AppState, Linking, Platform, ScrollView, Share } from 'react-native';

import ReadingPlay from '@/app/reading/play';
import { requestMicPermission, micPermissionState } from '@/hooks/use-reading-mic';
import { detectSttPolicy } from '@/hooks/use-reading-stt';
import { logEvent } from '@/lib/analytics';
import { logAdvance } from '@/lib/reading/advance-log';
import { api } from '@/lib/api';
import { DEFAULT_APP_CONFIG, parseAppConfig, setAppConfig } from '@/lib/app-config';
import { ApiError } from '@/lib/api-request';
import { currentNetworkType } from '@/lib/reading/network';
import { deleteDeviceFile } from '@/lib/account-files';
import { enqueueLineRecording, onRecordingQueueChange, pendingRecordingUploads, recordingAttempts, retryRecordingUploads } from '@/lib/reading/recording-runner';
import { getLastRunReview, resetReadingState, setCurrentSession } from '@/lib/reading/store';
import { setFirstReadingSession } from '@/lib/reading/first-reading';
import { activeVariant, missingModelBytes, removeDownloadedAssets } from '@/lib/reading/tts/assets';
import { hasDeviceVoice, speakWithDevice, stopDeviceVoice } from '@/lib/reading/tts/device-voice';
import { readingPlaybackRate } from '@/lib/reading/tts/playback-rate';
import { NEXT_TAP_GUARD_MS, setNextTapGuardMs } from '@/lib/reading/next-tap-guard';
import * as tts from '@/lib/reading/tts/engine';
import { synthesizeCloudSpeech } from '@/lib/reading/cloud-voice-runtime';
import * as turnChipModule from '@/lib/reading/turn-chip';
import { VoicePrepareError } from '@/lib/reading/tts/voice-errors';
import { exampleLineUri, loadExampleAudio, prefetchExampleLines } from '@/lib/reading/example-audio-runtime';
import type { SessionDetail } from '@/lib/reading/types';
import type { VadEvent } from '@/lib/reading/vad';

import { openFixtureScript, scriptDetail, sessionDetail, TWO_ROLE_LINES } from './fixtures';
import { markFirstUseDone } from '@/lib/practice/first-use-graduation';

jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = jest.requireActual('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, default: storage };
});
const mockRouter = { replace: jest.fn(), push: jest.fn(), dismissTo: jest.fn() };
const mockRemoveListeners: (() => void)[] = [];
const mockNavigation = {
  addListener: jest.fn((event: string, fn: () => void) => {
    if (event === 'removed') mockRemoveListeners.push(fn);
    return () => undefined;
  }),
};
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useNavigation: () => mockNavigation }));
jest.mock('expo-router/react-navigation', () => ({ usePreventRemove: jest.fn(), useNavigation: () => ({ dispatch: jest.fn() }) }));
jest.mock('@/lib/practice/first-use-graduation', () => ({ markFirstUseDone: jest.fn(async () => undefined), currentFirstUseOwner: () => null }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/reading/advance-log', () => ({ logAdvance: jest.fn() }));
let mockAccountType: 'member' | 'guest' = 'member';
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ profile: { me: { account_type: mockAccountType } } }) }));
// 지문 멈춤(SOMA-937)은 기본 0초로 두고 기존 흐름을 본다. 멈춤 자체는 아래 SOMA-937 테스트가 시간을 정해 본다.
const mockBeatMs = { value: 0 };
jest.mock('@/lib/reading/direction-beat', () => ({
  ...jest.requireActual('@/lib/reading/direction-beat'),
  beatMs: () => mockBeatMs.value,
}));
jest.mock('@/lib/api', () => ({
  api: { getCloudVoiceStatus: jest.fn(), listReadingScripts: jest.fn(), inviteMe: jest.fn(), billingMe: jest.fn() },
}));
const mockAskRating = jest.fn(async () => undefined);
jest.mock('@/hooks/use-app-rating', () => ({
  useAppRating: () => ({ after: mockAskRating, element: null }),
}));
const mockSendReadingRating = jest.fn(async (..._args: unknown[]) => 'sent' as const);
jest.mock('@/lib/reading-rating', () => ({
  readingRatings: { send: (...args: unknown[]) => mockSendReadingRating(...args) },
  flushReadingRatings: jest.fn(async () => undefined),
}));

type Listener = { onEvent: (event: VadEvent) => void; onInterim?: (text: string) => void; onEnd?: () => void };
const mockMic = { start: jest.fn(), stop: jest.fn() };
const mockStt = {
  start: jest.fn(),
  finish: jest.fn(),
  abort: jest.fn(),
  detachRecording: jest.fn(),
  canPersist: jest.fn(),
  failed: jest.fn(),
};
jest.mock('@/hooks/use-reading-mic', () => ({
  requestMicPermission: jest.fn(),
  micPermissionState: jest.fn(),
  useReadingMic: () => mockMic,
}));
jest.mock('@/hooks/use-reading-stt', () => ({ detectSttPolicy: jest.fn(), useReadingStt: () => mockStt }));
jest.mock('@/lib/reading/tts/engine', () => ({
  createQueueFor: jest.fn(),
  play: jest.fn(),
  speak: jest.fn(),
  stop: jest.fn(),
  discardSpeechFile: jest.fn(),
  ensureReady: jest.fn(),
  isReady: jest.fn(),
  onPlaybackCut: jest.fn(),
  hold: jest.fn(() => () => undefined),
}));
jest.mock('@/lib/reading/tts/assets', () => ({
  activeVariant: jest.fn(),
  missingModelBytes: jest.fn(),
  modelDownloadBytes: () => 400 * 1024 * 1024,
  removeDownloadedAssets: jest.fn(),
}));
jest.mock('@/lib/reading/tts/device-voice', () => ({
  hasDeviceVoice: jest.fn(),
  speakWithDevice: jest.fn(),
  stopDeviceVoice: jest.fn(),
}));
jest.mock('@/lib/reading/network', () => ({ currentNetworkType: jest.fn() }));
jest.mock('@/lib/reading/cloud-voice-runtime', () => ({ synthesizeCloudSpeech: jest.fn() }));
jest.mock('@/lib/reading/example-audio-runtime', () => ({
  loadExampleAudio: jest.fn(),
  exampleLineUri: jest.fn(),
  prefetchExampleLines: jest.fn(async () => undefined),
}));
jest.mock('@/lib/reading/recording-runner', () => ({
  enqueueLineRecording: jest.fn(),
  onRecordingQueueChange: jest.fn(() => () => undefined),
  pendingRecordingUploads: jest.fn(),
  recordingAttempts: jest.fn(),
  retryRecordingUploads: jest.fn(() => () => undefined),
}));
jest.mock('@/lib/account-files', () => ({ deleteDeviceFile: jest.fn(async () => undefined) }));
jest.mock('@/lib/reading/ios-audio-restore', () => ({ startReadingAudio: jest.fn(), restorePlaybackAudio: jest.fn() }));
let mockInterrupt: () => void = () => undefined;
jest.mock('@/modules/audio-interruption', () => ({
  onAudioInterrupted: (fn: () => void) => {
    mockInterrupt = fn;
    return () => undefined;
  },
}));
const mockFileOps: string[][] = [];
jest.mock('expo-file-system', () => ({
  Paths: { cache: { uri: 'file:///cache' } },
  File: class {
    uri: string;
    constructor(...parts: (string | { uri: string })[]) {
      this.uri = parts.map((p) => (typeof p === 'string' ? p : p.uri)).join('/');
    }
    copy(dest: { uri: string }) {
      mockFileOps.push(['copy', this.uri, dest.uri]);
    }
    delete() {
      mockFileOps.push(['delete', this.uri]);
    }
  },
}));

const queue = { prime: jest.fn(), settled: jest.fn(), take: jest.fn(), make: jest.fn(), cancel: jest.fn(), forget: jest.fn() };
let mic: Listener | null = null;
let recognizer: Listener | null = null;
let appStateListeners: ((state: string) => void)[] = [];
/** 재생기가 알리는 소리 끊김(전화·이어폰 뽑힘). */
let playbackCut: () => void = () => undefined;

const ME = '민재 · 내 차례';

beforeEach(async () => {
  jest.clearAllMocks();
  mockRemoveListeners.length = 0;
  mockFileOps.length = 0;
  await AsyncStorage.clear();
  await AsyncStorage.setItem('acttub.reading.firstGuideSeen', '1');
  mic = null;
  recognizer = null;
  appStateListeners = [];
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, fn) => {
    appStateListeners.push(fn as (state: string) => void);
    return { remove: () => (appStateListeners = appStateListeners.filter((l) => l !== fn)) } as never;
  });
  jest.mocked(requestMicPermission).mockResolvedValue('granted');
  jest.mocked(micPermissionState).mockResolvedValue('granted');
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'typing', reason: 'unavailable' });
  jest.mocked(api.getCloudVoiceStatus).mockRejectedValue(new Error('offline'));
  jest.mocked(hasDeviceVoice).mockResolvedValue(true);
  jest.mocked(speakWithDevice).mockResolvedValue(undefined);
  jest.mocked(activeVariant).mockReturnValue('fp32');
  jest.mocked(missingModelBytes).mockReturnValue(0);
  jest.mocked(currentNetworkType).mockResolvedValue('wifi');
  jest.mocked(tts.ensureReady).mockResolvedValue(undefined);
  jest.mocked(loadExampleAudio).mockResolvedValue(null);
  jest.mocked(exampleLineUri).mockImplementation(async (_audio, lineId) => `file:///example-${lineId}.mp3`);
  jest.mocked(tts.isReady).mockReturnValue(true);
  jest.mocked(tts.onPlaybackCut).mockImplementation((listener) => {
    playbackCut = listener;
    return () => undefined;
  });
  jest.mocked(tts.play).mockResolvedValue(undefined);
  jest.mocked(tts.speak).mockResolvedValue(undefined);
  jest.mocked(tts.createQueueFor).mockReturnValue(queue as never);
  queue.settled.mockResolvedValue(undefined);
  queue.take.mockResolvedValue('file:///speech.wav');
  queue.make.mockResolvedValue(null);
  mockMic.start.mockImplementation(async (onEvent: Listener['onEvent']) => {
    mic = { onEvent };
    return true;
  });
  mockMic.stop.mockResolvedValue({ uri: 'file:///turn.m4a', durationMs: 1500 });
  mockStt.start.mockImplementation((listener: Listener) => {
    recognizer = listener;
    return true;
  });
  mockStt.finish.mockResolvedValue('');
  mockStt.detachRecording.mockResolvedValue('file:///turn.wav');
  mockStt.canPersist.mockReturnValue(true);
  mockStt.failed.mockReturnValue(false);
  jest.mocked(enqueueLineRecording).mockResolvedValue({ kind: 'queued' });
  jest.mocked(pendingRecordingUploads).mockResolvedValue(0);
  jest.mocked(recordingAttempts).mockImplementation(() => ({}));
});

afterEach(() => setAppConfig(DEFAULT_APP_CONFIG));

const uploaded = () => jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => [input.lineId, input.uri, input.transcript]);

/** 서버가 줄마다 모아 둔 말한 것 — 저장마다 새로 바뀐 줄만 실린다. */
const savedLines = (server: { saveProgress: jest.Mock }) =>
  Object.fromEntries(server.saveProgress.mock.calls.flatMap(([, body]) => body.line_results ?? []).map((r: { line_id: string; said: string }) => [r.line_id, r.said]));

/** 지금 앱 버전에서 남긴 「앱 목소리 못 씀」 표시. */
const APP_VERSION = Constants.expoConfig?.version ?? '';
const markUnsupported = (state: '1' | 'noticed') => AsyncStorage.setItem('acttub.reading.appVoiceUnsupported', `${state}@${APP_VERSION}`);

/** 준비가 끝나면 「리딩 시작 전」에 멈춘다 — [시작]을 눌러 첫 줄을 연다(SOMA-772). */
async function begin() {
  await fireEvent.press(await screen.findByText('시작'));
}

/** 완료 화면 버튼은 뜬 직후 잠깐 막혀 있다(SOMA-772) — 풀린 뒤 누른다. */
async function pressWhenReady(label: string) {
  await waitFor(() => expect(screen.getByRole('button', { name: label })).toBeEnabled(), { timeout: 2000 });
  await fireEvent.press(screen.getByRole('button', { name: label }));
}

/** 일시정지·이어서로 버튼 줄이 바뀐 뒤 잠깐 누름을 받지 않는다(CONTROLS_SWAP_LOCK_MS) — 그 뒤에 누른다. */
async function afterControlsSwap() {
  await act(async () => new Promise((r) => setTimeout(r, 550)));
}

async function startPlay(over: Partial<SessionDetail> = {}, detail = scriptDetail(TWO_ROLE_LINES), options: { begin?: boolean } = {}) {
  const { server } = await openFixtureScript(detail);
  setCurrentSession(sessionDetail({ advance: 'silence', record: true, ...over }));
  await render(<ReadingPlay />);
  if (options.begin ?? true) await begin();
  return server;
}

/**
 * 내 차례에 침묵 감지가 말 끝을 알린다. 받아쓰기면 대본 글자 수의 90% 이상 받아써야 넘어가므로(SOMA-804) 그 줄을 다
 * 말한 것으로 받아쓴 뒤 알린다 — 넘긴 뒤 올리는 글은 각 테스트의 stt.finish 값이다.
 */
async function speechEnds(source: () => Listener | null = () => mic) {
  await waitFor(() => expect(source()).not.toBeNull());
  const listener = source()!;
  mic = null;
  recognizer = null;
  if (listener.onInterim) await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
  await act(async () => listener.onEvent('speech_end'));
}
/** 어느 줄보다도 긴 받아쓴 글 — 「다 말했다」로 친다. */
const SAID_WHOLE_LINE = '가'.repeat(400);

test('현재 대본이나 회차가 없으면 내 대본으로 돌아가는 길을 보여 준다', async () => {
  resetReadingState();
  await render(<ReadingPlay />);

  await fireEvent.press(screen.getByText('내 대본으로'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
});

test('회차 구간의 줄이 대본에 없으면 실행하지 않는다', async () => {
  await startPlay({ start_line_id: 'gone' }, undefined, { begin: false });
  expect(screen.getByText('대본이 없어요')).toBeOnTheScreen();
});

test('상대 대사를 읽고 내 대사에서 기다렸다가 말이 끝나면 넘기고, 끝까지 가면 완료 화면을 보인다', async () => {
  const server = await startPlay();

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.getByText('0 / 3 · 01:05')).toBeOnTheScreen();
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();

  await speechEnds();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.getByText('응, 늦어서 미안해.')).toBeOnTheScreen();
  expect(screen.getByText('(서연이 자리에 앉는다.)')).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledWith('file:///speech.wav');
  expect(queue.take).toHaveBeenCalledWith({ text: '응, 늦어서 미안해.', preset: 'F1', lang: 'ko', lineId: 'l4', part: 0 });
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());

  await speechEnds();
  // 음성 인식을 못 쓰는 기기(typing)는 인식된 대사 없이도 끝까지 가면 완료다(SOMA-773 예외).
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.queryByText('연습으로 세지 않았어요')).not.toBeOnTheScreen();
  // 마지막 줄까지 갔으니 첫 사용자 화면은 졸업이다(SOMA-827). 홈 안내가 리딩 뒤 문구를 고르게 리딩으로 남긴다(SOMA-1292).
  expect(markFirstUseDone).toHaveBeenCalledWith('read');
  expect(screen.getByText(/^민재 · 대사 3개 · \d\d:\d\d$/)).toBeOnTheScreen();
  expect(screen.getByText('이 기기에서는 말한 것을 글자로 바꾸지 못해 비교하지 않았어요.')).toBeOnTheScreen();
  await waitFor(() =>
    expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: null, complete: true, line_results: [] })),
  );
  expect(server.saveProgress.mock.calls.map(([, body]) => body.current_line_id)).toEqual(['l4', null]); // 읽는 동안의 진행은 15초씩 모아 보낸다
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => [input.lineId, input.attemptNo, input.uri, input.contentType])).toEqual([
    ['l2', 1, 'file:///turn.m4a', 'audio/mp4'],
    ['l5', 1, 'file:///turn.m4a', 'audio/mp4'],
  ]);
  await waitFor(() => expect(mockAskRating).toHaveBeenCalledWith({ kind: 'reading' }));

  await pressWhenReady('홈으로 가기');
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
  expect(server.deleteSession).not.toHaveBeenCalled();
});

test('음성 인식이 되면 내 차례에 알아들은 말을 보이고, 완료 저장 응답의 다르게 말한 대사를 완료 화면에 보인다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const different = [
    { line_id: 'l5', dialogue_no: 3, said: '괜찮다', different_words: [{ text: '괜찮아.', differs: true }] },
  ];
  const server = await startPlay();
  server.saveProgress.mockImplementation(async (_id, body) => ({
    current_line_id: body.current_line_id ?? null,
    elapsed_seconds: 0,
    progress_seq: body.progress_seq,
    status: body.complete ? 'completed' : 'in_progress',
    different_lines: body.complete ? different : [],
  }));

  expect(await screen.findByText('아직 인식된 말이 없어요')).toBeOnTheScreen();
  expect(mockStt.start).toHaveBeenCalledWith(expect.anything(), { persist: true, locale: 'ko-KR' });
  await act(async () => recognizer!.onInterim!('오늘 왔'));
  expect(screen.getByText('오늘 왔')).toBeOnTheScreen();

  mockStt.finish.mockResolvedValueOnce('오늘 왔구나');
  await speechEnds(() => recognizer);
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  mockStt.finish.mockResolvedValueOnce('괜찮다');
  await speechEnds(() => recognizer);

  expect(await screen.findByText('원문과 다르게 말한 대사')).toBeOnTheScreen();
  expect(screen.getByText('1개')).toBeOnTheScreen();
  expect(screen.getByText('3번 대사')).toBeOnTheScreen();
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true, line_results: [{ line_id: 'l5', said: '괜찮다' }] }));
  expect(savedLines(server)).toEqual({ l2: '오늘 왔구나', l5: '괜찮다' });
  expect(jest.mocked(enqueueLineRecording).mock.calls[0][0]).toEqual(expect.objectContaining({
    lineId: 'l2',
    uri: 'file:///turn.wav',
    contentType: 'audio/wav',
    transcript: '오늘 왔구나',
    transcriptSource: 'stt',
  }));
  expect(getLastRunReview()).toEqual({ sessionId: 'r1', startIndex: 1, endIndex: 4, myRoles: ['민재'], different });

  await fireEvent.press(screen.getByText('전체 보기'));
  expect(mockRouter.push).toHaveBeenCalledWith('/reading/diff');
});

test('받아쓰기면 대본 글자 수의 90% 이상 말한 뒤의 침묵에만 넘긴다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  // 「오늘 와 줬구나.」는 6자 — 4자 말하고 멈추면 계속 듣는다
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘 와 줬'));
  await act(async () => listener.onEvent('speech_end'));
  expect(mockStt.finish).not.toHaveBeenCalled();
  expect(screen.queryByText('괜찮아.')).toBeNull();
  // 마저 말하고 멈추면 넘어간다
  mockStt.finish.mockResolvedValueOnce('오늘 와 줬구나');
  await act(async () => listener.onInterim!('오늘 와 줬구나'));
  await act(async () => listener.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
});


test('말 끝에 글이 모자랐어도 늦게 온 마지막 결과가 기준을 넘으면 다시 말하지 않아도 넘긴다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  // 말 끝 순간에는 앞부분만 받아써져 있다
  await act(async () => listener.onInterim!('오늘'));
  await act(async () => listener.onEvent('speech_end'));
  expect(mockStt.finish).not.toHaveBeenCalled();
  // 마지막 결과가 조금 늦게 온다 — 새 소리·말 끝 없이 넘어가야 한다
  mockStt.finish.mockResolvedValueOnce('오늘 와 줬구나');
  await act(async () => listener.onInterim!('오늘 와 줬구나'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1), { timeout: 4000 });
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
});

test('말 끝에 글이 모자란 채로 다시 말하기 시작하면 늦은 넘김을 버리고 다음 말 끝을 기다린다(SOMA-804)', async () => {
  // 늦은 넘김만 본다 — 글이 다 찬 채 멈추면 넘기는 보조 넘김(stable_advance_ms)은 끈다.
  setAppConfig(parseAppConfig({ reading: { stable_advance_ms: 0 } }));
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘'));
  await act(async () => listener.onEvent('speech_end'));
  await act(async () => listener.onEvent('speech_start'));
  await act(async () => listener.onInterim!('오늘 와 줬구나'));
  await act(async () => new Promise((r) => setTimeout(r, 1800)));
  expect(mockStt.finish).not.toHaveBeenCalled();
  await act(async () => listener.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
});

test('말 끝에 글이 모자란 채로 인식기가 끝나면 침묵을 한 번 더 잰 뒤 넘긴다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘'));
  await act(async () => listener.onEvent('speech_end'));
  await act(async () => listener.onEnd!());
  await waitFor(() => expect(mockMic.start).toHaveBeenCalled());
  // 마이크로 넘어간 뒤 아무 소리도 없다 — 그래도 넘어간다
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1), { timeout: 4000 });
});

/**
 * 말 끝 없이 글이 다 찬 채 멈추면 넘기는 보조 넘김(11/27, stable_advance_ms 기본 1800ms). 받아쓰기 차례를 연 뒤
 * 가짜 타이머로 시간을 민다. 넘기기 시작하면 stt.finish 가 곧바로 불리므로 그것으로 넘김을 본다.
 */
async function openSttTurn() {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  recognizer = null; // 다음 내 차례의 인식기를 새로 받는다
  return listener;
}

async function withFakeTimers(body: () => Promise<void>) {
  jest.useFakeTimers();
  try {
    await body();
  } finally {
    jest.useRealTimers();
  }
}

const tick = (ms: number) => act(async () => jest.advanceTimersByTime(ms));

test('글이 90% 넘게 찬 뒤 말 끝 없이 1.8초 동안 새 글이 없으면 넘긴다(11/27)', async () => {
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await tick(1799);
    expect(mockStt.finish).not.toHaveBeenCalled();
    await tick(1);
    expect(mockStt.finish).toHaveBeenCalledTimes(1);
  });
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
});

test('글이 90%에 못 미치면 새 글이 없어도 말 끝 없이 넘기지 않는다(11/27)', async () => {
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!('오늘'));
    await tick(5000);
  });
  expect(mockStt.finish).not.toHaveBeenCalled();
  expect(screen.getByText(ME)).toBeOnTheScreen();
});

test('1.8초 안에 새 중간 결과가 오면 그때부터 다시 잰다(11/27)', async () => {
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await tick(1000);
    await act(async () => listener.onInterim!(`${SAID_WHOLE_LINE}가`));
    await tick(1000);
    expect(mockStt.finish).not.toHaveBeenCalled();
    await tick(800);
    expect(mockStt.finish).toHaveBeenCalledTimes(1);
  });
});

test('글이 찬 뒤 말 시작(speech_start)이 오면 처음부터 다시 재고, 새 글이 계속 오는 동안은 넘기지 않는다(11/27)', async () => {
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await tick(1500);
    // 잡음이 「말 시작」으로 잡혀도 말 끝이 안 오는 차례 — 끊지 않고 처음부터 다시 잰다.
    await act(async () => listener.onEvent('speech_start'));
    await tick(1500);
    expect(mockStt.finish).not.toHaveBeenCalled();
    // 정말 다시 말하는 중이면 새 글이 와서 계속 밀린다.
    await act(async () => listener.onInterim!(`${SAID_WHOLE_LINE}가`));
    await tick(1500);
    await act(async () => listener.onInterim!(`${SAID_WHOLE_LINE}가 나`));
    await tick(1500);
    expect(mockStt.finish).not.toHaveBeenCalled();
    await tick(300);
    expect(mockStt.finish).toHaveBeenCalledTimes(1);
  });
});

test('stable_advance_ms 가 0 이면 글이 다 차도 말 끝 없이 넘기지 않는다(11/27)', async () => {
  setAppConfig(parseAppConfig({ reading: { stable_advance_ms: 0 } }));
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await tick(10_000);
  });
  expect(mockStt.finish).not.toHaveBeenCalled();
  expect(screen.getByText(ME)).toBeOnTheScreen();
});

test('말 끝으로 이미 넘겼으면 보조 넘김 타이머가 두 번 넘기지 않는다(11/27)', async () => {
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await act(async () => listener.onEvent('speech_end'));
    expect(mockStt.finish).toHaveBeenCalledTimes(1);
    // 닫는 동안 늦게 온 중간 결과도 다시 걸지 않는다
    await act(async () => listener.onInterim!(`${SAID_WHOLE_LINE}가`));
    await tick(3000);
    expect(mockStt.finish).toHaveBeenCalledTimes(1);
  });
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
});
test('녹음을 남기지 못하는 인식기면 녹음기로 받는다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockStt.canPersist.mockReturnValue(false);
  await startPlay();

  await screen.findByText('듣는 중');
  expect(mockStt.start).not.toHaveBeenCalled();
  expect(mockMic.start).toHaveBeenCalledTimes(1);
});

test('마이크 권한이 없으면 안내하고, 설정에서 켜고 돌아오면 이어서 시작한다', async () => {
  jest.mocked(requestMicPermission).mockResolvedValue('blocked');
  const openSettings = jest.spyOn(Linking, 'openSettings').mockResolvedValue(undefined);
  await startPlay({}, undefined, { begin: false });

  expect(await screen.findByText('마이크 권한이 필요해요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('설정 열기'));
  expect(openSettings).toHaveBeenCalledTimes(1);

  jest.mocked(micPermissionState).mockResolvedValueOnce('blocked');
  await act(async () => appStateListeners.forEach((l) => l('active')));
  expect(screen.getByText('마이크 권한이 필요해요')).toBeOnTheScreen();

  await act(async () => appStateListeners.forEach((l) => l('background')));
  expect(screen.getByText('마이크 권한이 필요해요')).toBeOnTheScreen();

  await act(async () => appStateListeners.forEach((l) => l('active')));
  await begin();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test('마이크 안내에서 나가면 대본 상세로 간다', async () => {
  jest.mocked(requestMicPermission).mockResolvedValue('blocked');
  const server = await startPlay({}, undefined, { begin: false });

  await fireEvent.press(await screen.findByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(mockRouter.replace).not.toHaveBeenCalledWith('/reading/detail');
  // [시작] 전이라 이번 회차를 남기지 않는다.
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
});

test('일시정지하면 위치를 저장하고, 이어서를 누르면 그 줄을 처음부터 다시 듣는다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();
  expect(screen.getByText('이어서를 누르면 이 줄을 처음부터 다시 해요. 마이크는 그때 켜져요.')).toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false })));

  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
  expect(mockMic.start).toHaveBeenCalledTimes(2);
});

test('일시정지 동안 시간은 멈추고 0.5초 뒤 이어서 누르면 다시 흐른다', async () => {
  await withFakeTimers(async () => {
    await startPlay({ elapsed_seconds: 0 });
    await screen.findByText('듣는 중');
    await tick(2000);
    expect(screen.getByText(/· 00:02$/)).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('일시정지'));
    await tick(499);
    await fireEvent.press(screen.getByText('이어서'));
    expect(screen.getByText('이어서')).toBeOnTheScreen();
    await tick(1501);
    expect(screen.getByText(/· 00:02$/)).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('이어서'));
    await tick(1000);
    expect(screen.getByText(/· 00:03$/)).toBeOnTheScreen();
    expect(mockMic.start).toHaveBeenCalledTimes(2);
  });
});

test('다른 앱으로 넘어가면 멈춘다 — 리딩 백그라운드 재생을 뺐다(11/3 사용자 결정)', async () => {
  await startPlay();
  await screen.findByText('듣는 중');

  await act(async () => appStateListeners.forEach((l) => l('background')));
  expect(screen.getByText('이어서')).toBeOnTheScreen();
});

test('권한 창 같은 iOS inactive 는 멈추지 않는다 — 권한 응답 뒤 늦게 와 첫 리딩이 멈춘 채 시작했다(SOMA-1052)', async () => {
  await startPlay();
  await screen.findByText('듣는 중');

  await act(async () => appStateListeners.forEach((l) => l('inactive')));
  await act(async () => appStateListeners.forEach((l) => l('active')));
  expect(screen.getByText('듣는 중')).toBeOnTheScreen();
  expect(screen.queryByText('이어서')).not.toBeOnTheScreen();
});

test('자동 넘김 회차도 화면을 끄거나 다른 앱으로 가면 멈춘다(백그라운드 재생을 뺐다)', async () => {
  await startPlay({ advance: 'timed', record: false }, undefined, { begin: false });
  expect(await screen.findByText('속으로 말해 보세요')).toBeOnTheScreen();

  await act(async () => appStateListeners.forEach((l) => l('background')));
  expect(screen.getByText('이어서')).toBeOnTheScreen();
});

test('일시정지하면 일시정지를 누른 쪽(왼쪽)에 「이어서」, 오른쪽에 「그만하기」가 온다(SOMA-1119)', async () => {
  await startPlay({ advance: 'timed', record: false }, undefined, { begin: false });
  expect(await screen.findByText('속으로 말해 보세요')).toBeOnTheScreen();

  const before = screen.getAllByRole('button');
  const pauseAt = before.indexOf(screen.getByRole('button', { name: '일시정지' }));
  const nextAt = before.indexOf(screen.getByRole('button', { name: '다음' }));
  expect(pauseAt).toBeLessThan(nextAt);

  await fireEvent.press(screen.getByText('일시정지'));
  const after = screen.getAllByRole('button');
  const resumeAt = after.indexOf(screen.getByRole('button', { name: '이어서' }));
  const stopAt = after.indexOf(screen.getByRole('button', { name: '그만하기' }));
  expect(resumeAt).toBeGreaterThanOrEqual(0);
  expect(resumeAt).toBeLessThan(stopAt);
});

test('일시정지를 두 번 빠르게 눌러도 「그만하기」가 바로 눌리지 않는다(11/1 폰 확인)', async () => {
  await startPlay({ advance: 'timed', record: false }, undefined, { begin: false });
  expect(await screen.findByText('속으로 말해 보세요')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('일시정지'));
  await fireEvent.press(screen.getByRole('button', { name: '그만하기' }));
  expect(screen.queryByText('리딩 완료')).toBeNull();
  expect(screen.queryByText('연습으로 세지 않았어요')).toBeNull();
  expect(screen.getByText('이어서를 누르면 이 줄을 처음부터 다시 해요.')).toBeOnTheScreen();

  // 잠깐 뒤에는 그대로 눌린다.
  await act(async () => new Promise((r) => setTimeout(r, 600)));
  await fireEvent.press(screen.getByRole('button', { name: '그만하기' }));
  expect((await screen.findAllByText(/연습으로 세지 않았어요|리딩 완료/)).length).toBeGreaterThan(0);
});

test('전화로 소리가 끊기면 멈추고 까닭을 알리며, 이어서 한 뒤의 일시정지에는 그 까닭이 남지 않는다(R9.18 변형)', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  await act(async () => mockInterrupt());
  await afterControlsSwap();
  expect(screen.getByText('멈춤')).toBeOnTheScreen();
  expect(screen.getByText('소리가 끊겨서 멈췄어요. 이어서를 누르면 이 줄을 처음부터 다시 해요.')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
  expect(screen.queryByText('멈춤')).toBeNull();

  await afterControlsSwap();
  await fireEvent.press(screen.getByText('일시정지'));
  expect(screen.getByText('이어서를 누르면 이 줄을 처음부터 다시 해요. 마이크는 그때 켜져요.')).toBeOnTheScreen();
});

test('상대 대사를 읽다 이어폰이 뽑혀 소리가 끊기면 그 줄을 읽은 것으로 넘기지 않고 멈췄다가, 이어서 처음부터 다시 읽는다', async () => {
  let endPlay: () => void = () => undefined;
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>((resolve) => (endPlay = resolve)));
  const server = await startPlay(PARTNER_FIRST);
  await waitFor(() => expect(tts.play).toHaveBeenCalledTimes(1));

  // 실제 엔진처럼 끊김을 알린 바로 뒤에 재생이 끝난 것으로 돌아온다.
  await act(async () => {
    playbackCut();
    endPlay();
  });
  await afterControlsSwap();
  expect(screen.getByText('소리가 끊겨서 멈췄어요. 이어서를 누르면 이 줄을 처음부터 다시 해요.')).toBeOnTheScreen();
  expect(speakWithDevice).not.toHaveBeenCalled();
  expect(server.saveProgress).not.toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l5' }));

  jest.mocked(tts.play).mockResolvedValue(undefined);
  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledTimes(2);
});

test('목소리를 준비하는 동안 다른 앱으로 가 있었으면 소리를 내지 않고 멈춘 채 시작한다', async () => {
  let ready: () => void = () => undefined;
  jest.mocked(tts.ensureReady).mockReturnValue(new Promise<void>((resolve) => (ready = resolve)));
  await AsyncStorage.setItem('acttub.reading.autoAdvanceTipHidden', '1');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await waitFor(() => expect(tts.ensureReady).toHaveBeenCalled());

  // jest 의 AppState 대역은 currentState 가 함수라 값으로 잠깐 바꾼다.
  const state = AppState as unknown as { currentState: unknown };
  const original = state.currentState;
  state.currentState = 'background';
  await act(async () => ready());
  state.currentState = original;
  expect(await screen.findByText('이어서')).toBeOnTheScreen();
  expect(tts.play).not.toHaveBeenCalled();

  await afterControlsSwap();
  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledTimes(1);
});

test('기기 목소리도 남은 상대 대사를 모두 만들지 않고 앞의 열 줄만 미리 만든다', async () => {
  const lines = Array.from({ length: 14 }, (_, i): [string, string, string][] => [['dialogue', '민재', `내 말 ${i + 1}.`], ['dialogue', '서연', `상대 말 ${i + 1}.`]]).flat();
  await startPlay({ start_line_id: 'l1', end_line_id: `l${lines.length}` }, scriptDetail(lines as never));
  await screen.findByText('듣는 중');

  const primed = queue.prime.mock.calls.at(-1)![0].map((part: { text: string }) => part.text);
  expect(primed).toEqual(Array.from({ length: 10 }, (_, i) => `상대 말 ${i + 1}.`));
});

test('상대 대사를 읽는 동안 가리기를 바꿔도 그 줄을 처음부터 다시 읽지 않는다', async () => {
  let endPlay: () => void = () => undefined;
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>((resolve) => (endPlay = resolve)));
  await startPlay(PARTNER_FIRST);
  await waitFor(() => expect(tts.play).toHaveBeenCalledTimes(1));
  jest.mocked(tts.stop).mockClear();

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await fireEvent.press(screen.getByText('모든 대사 가리기'));
  await act(async () => undefined);
  expect(tts.stop).not.toHaveBeenCalled();
  expect(tts.play).toHaveBeenCalledTimes(1);

  await act(async () => endPlay());
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test.each([
  ['멈추면', async () => fireEvent.press(screen.getByText('일시정지'))],
  ['화면을 떠나면', async () => screen.unmount()],
])('내 차례를 닫는 중에 %s 뒤늦게 끝난 닫기가 그 줄의 녹음을 올리지 않는다', async (_how, leave) => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  let finish: (text: string) => void = () => undefined;
  mockStt.finish.mockReturnValueOnce(new Promise<string>((resolve) => (finish = resolve)));
  await startPlay();
  await speechEnds(() => recognizer);
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
  await leave();

  await act(async () => finish('오늘 왔구나'));
  expect(enqueueLineRecording).not.toHaveBeenCalled();
});

test('내 차례를 닫는 중에 멈췄다 이어서 하면, 앞의 닫기가 새로 연 같은 줄을 넘기지 않는다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  let finishFirst: (text: string) => void = () => undefined;
  mockStt.finish.mockReturnValueOnce(new Promise<string>((resolve) => (finishFirst = resolve)));
  const server = await startPlay();
  await speechEnds(() => recognizer);
  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();
  await fireEvent.press(screen.getByText('이어서'));
  await waitFor(() => expect(mockStt.start).toHaveBeenCalledTimes(2));
  mockStt.detachRecording.mockClear();

  await act(async () => finishFirst('오늘 왔구나'));
  expect(mockStt.detachRecording).not.toHaveBeenCalled();
  expect(enqueueLineRecording).not.toHaveBeenCalled();
  expect(tts.play).not.toHaveBeenCalled();
  expect(server.saveProgress).not.toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l4' }));

  // 새로 연 차례는 그대로 살아 있어, 말이 끝나면 넘어간다.
  mockStt.finish.mockResolvedValueOnce('오늘 왔구나');
  await speechEnds(() => recognizer);
  await waitFor(() => expect(uploaded()).toEqual([['l2', 'file:///turn.wav', '오늘 왔구나']]));
});

test('나가기를 누르면 확인 없이 위치를 저장하고 바로 상세로 간다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');

  // 확인 창 없이 바로 저장하고 나간다(SOMA-821).
  await fireEvent.press(screen.getByText('나가기'));
  expect(screen.queryByText('리딩을 멈출까요?')).not.toBeOnTheScreen();
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false }));
  expect(server.deleteSession).not.toHaveBeenCalled();
});

test('나가기는 저장이 닿기를 기다리지 않고 바로 상세로 간다 — 저장은 화면 밖에서 마저 보낸다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');
  let land: () => void = () => undefined;
  server.saveProgress.mockImplementation((_id, body) => new Promise((resolve) => {
    land = () => resolve({ current_line_id: body.current_line_id ?? null, elapsed_seconds: 0, progress_seq: body.progress_seq, status: 'in_progress', different_lines: [] });
  }));

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false }));
  // 저장은 상세로 간 뒤에 닿는다.
  await act(async () => land());
});

test('내 대사를 한 줄 읽고 그만하기를 누르면 읽은 데까지로 끝내고 연습으로 센다(10/29)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const server = await startPlay();
  expect(await screen.findByText('아직 인식된 말이 없어요')).toBeOnTheScreen();
  mockStt.finish.mockResolvedValueOnce('오늘 왔구나');
  await speechEnds(() => recognizer);
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());

  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();
  await fireEvent.press(screen.getByText('그만하기'));
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.queryByText('연습으로 세지 않았어요')).not.toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true })));
  expect(savedLines(server)).toEqual({ l2: '오늘 왔구나' });
  // 끝까지 가 본 건 아니다 — 첫 사용자 졸업 표시는 남기지 않는다(SOMA-827).
  expect(markFirstUseDone).not.toHaveBeenCalled();
});

test('알아들은 대사 없이 그만하기를 누르면 완료로 남기지 않고 멈춘 위치만 저장한다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();
  await fireEvent.press(screen.getByText('그만하기'));
  expect(await screen.findByText('연습으로 세지 않았어요')).toBeOnTheScreen();
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false }));
  // 중간에 그만둔 건 끝까지 가 본 게 아니다 — 첫 사용자 졸업 표시를 남기지 않는다(SOMA-827).
  expect(markFirstUseDone).not.toHaveBeenCalled();
  expect(server.saveProgress).not.toHaveBeenCalledWith('r1', expect.objectContaining({ complete: true }));
});

test('이전 대사를 누르면 앞 대사로 돌아가 다시 한다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  expect(screen.getByLabelText('이전 대사')).toBeDisabled();

  await speechEnds();
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByLabelText('이전 대사'));
  expect(await screen.findByText('서연')).toBeOnTheScreen();
  await waitFor(() => expect(queue.take).toHaveBeenCalledTimes(2));
});

test('내 대사만 가리면 내 줄이 막대로 바뀌고, 첫 단어·원문 보기로 그 줄만 드러낸다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  // 시트 대신 컨트롤 바 위에 세 칸이 펼쳐진다(SOMA-821). 펼친 동안은 자동 넘김이 멈춘다.
  expect(screen.getByRole('radio', { name: '내 대사만 가리기' })).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '모든 대사 보기' })).toBeChecked();
  // 세 칸이 아래 컨트롤 바 경계선에 붙지 않게 아래 여백을 둔다(SOMA-840).
  expect(screen.getByRole('radio', { name: '내 대사만 가리기' }).parent).toHaveStyle({ paddingBottom: 12 });
  expect(screen.getByText('넘김 멈춤')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('내 대사만 가리기'));
  // 고르면 접힌다.
  expect(screen.queryByRole('radio', { name: '내 대사만 가리기' })).not.toBeOnTheScreen();
  expect(screen.queryByText('오늘 왔구나.')).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByText('첫 단어'));
  expect(screen.getByText('오늘')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('원문 보기'));
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.queryByText('첫 단어')).not.toBeOnTheScreen();
});

const PARTNER_FIRST = { start_line_id: 'l4', end_line_id: 'l5' };

test('고품질 목소리를 켰고 쓸 수 있으면 서버 음성으로 읽고, 못 받은 줄은 기기 목소리로 읽으며 한 번 알린다', async () => {
  jest.mocked(tts.isReady).mockReturnValue(false); // 앱 목소리를 받아 두지 않은 기기 — 기기 목소리로 대신한다(SOMA-937)
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue(null);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('고품질 목소리를 못 받아 기기 목소리로 읽어요')).toBeOnTheScreen();
  expect(jest.mocked(tts.createQueueFor).mock.calls[0]).toEqual(['s1', expect.any(Function)]);
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test('무료 배우의 두 번째 리딩부터 Pro 안내 한 줄을 보이고 분석 이벤트를 남긴다(SOMA-917)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: false, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0, reason: null, pro_only: true });
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('Pro는 계속 고품질 목소리로 연습해요')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('pro_hint_shown', { trigger: 'reading_voice' });
  expect(api.getCloudVoiceStatus).toHaveBeenCalledWith({ sessionId: expect.any(String) });
});

test('Pro 목소리 안내 아래 친구 초대 줄이 있고, 누르면 Pro 화면 대신 바로 공유를 연다(SOMA-1270)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: false, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0, reason: null, pro_only: true });
  jest.mocked(api.inviteMe).mockResolvedValue({ code: 'ABC234', can_redeem: false, redeem_until: null, redeemed: false, rewarded: false, reward_count: 0, pro_until: null });
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  const share = jest.spyOn(Share, 'share').mockResolvedValue({ action: Share.sharedAction, activityType: undefined });
  await startPlay(PARTNER_FIRST);

  await fireEvent.press(await screen.findByText('친구 초대하면 Pro 1개월 무료 · 초대하기 ›'));
  await act(async () => {});
  expect(share).toHaveBeenCalledTimes(1);
  expect(mockRouter.push).not.toHaveBeenCalledWith(expect.objectContaining({ pathname: '/pro' }));
  expect(logEvent).toHaveBeenCalledWith('invite_card_view', { from: 'reading_voice' });
  expect(logEvent).toHaveBeenCalledWith('invite_share', { from: 'reading_voice', result: 'shared' });
});

test('초대가 닫힌 서버(404)면 Pro 목소리 안내만 있고 친구 초대 줄은 없다(SOMA-1270)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: false, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0, reason: null, pro_only: true });
  jest.mocked(api.inviteMe).mockRejectedValue(new ApiError(404, 'closed', 'invite_unavailable'));
  jest.mocked(api.billingMe).mockResolvedValue({ status: 'none', pro: false } as never);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('Pro는 계속 고품질 목소리로 연습해요')).toBeOnTheScreen();
  await act(async () => {});
  expect(screen.queryByText('친구 초대하면 Pro 1개월 무료 · 초대하기 ›')).not.toBeOnTheScreen();
});

test('첫 리딩이거나 Pro·무료 기간이면 Pro 안내 한 줄을 보이지 않는다(SOMA-917)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0, reason: 'first_reading', pro_only: false });
  queue.take.mockResolvedValue(null);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.queryByText('Pro는 계속 고품질 목소리로 연습해요')).not.toBeOnTheScreen();
  expect(logEvent).not.toHaveBeenCalledWith('pro_hint_shown', expect.anything());
});

test('서버 음성 회차에서 큐가 아직 못 만든 줄은 기기 목소리로 넘기지 않고 서버 음성으로 지금 만든다(SOMA-912)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue(null);
  queue.make.mockResolvedValue('file:///cache/now.wav');
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(queue.make).toHaveBeenCalledWith({ text: '응, 늦어서 미안해.', preset: 'F1', lang: 'ko', lineId: 'l4', part: 0 });
  expect(tts.play).toHaveBeenCalledWith('file:///cache/now.wav');
  expect(speakWithDevice).not.toHaveBeenCalled();
});

test('서버 음성은 회차와 줄 id 로 요청하고, 여러 말로 나눠 읽는 줄은 소리 낼 글자가 없는 조각까지 센 번호를 보낸다', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0, voice_model: 'voice-2' });
  jest.mocked(synthesizeCloudSpeech).mockResolvedValue('file:///cache/cloud.wav');
  const detail = scriptDetail([['dialogue', '서연', '정말?! shukran.'], ['dialogue', '민재', '응.']]);
  Object.assign(detail.lines[0], { speech: '\u27E6ko\u27E7?! \u27E6ar\u27E7شكراً.' });
  await startPlay({ start_line_id: 'l1', end_line_id: 'l2' }, detail);

  const [line] = queue.prime.mock.calls[0][0];
  expect(line).toEqual({ text: 'شكراً.', preset: 'M1', lang: 'ar', lineId: 'l1', part: 1 });
  await jest.mocked(tts.createQueueFor).mock.calls[0][1]!(line);
  expect(synthesizeCloudSpeech).toHaveBeenCalledWith(line, { scriptId: 's1', sessionId: 'r1', model: 'voice-2' });
});

test('남은 하루 한도로 이번 회차 상대 대사를 다 못 읽으면 처음부터 앱 목소리로 읽는다(SOMA-912)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  // 남은 한도 1줄, 이번 회차 상대 대사는 그보다 많다.
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 9 });
  await startPlay({ start_line_id: 'l2', end_line_id: 'l6' }, scriptDetail([...TWO_ROLE_LINES, ['dialogue', '서연', '오래 기다렸지?']]));

  await waitFor(() => expect(tts.createQueueFor).toHaveBeenCalled());
  expect(jest.mocked(tts.createQueueFor).mock.calls[0]).toEqual(['s1', undefined]);
});

test('서버 음성을 못 받거나 틀지 못한 줄은 앱 목소리가 준비돼 있으면 같은 목소리로 읽고, 기기 목소리·안내 없이 기록만 남긴다(SOMA-937)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue(null);
  queue.make.mockResolvedValue(null);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.speak).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', expect.objectContaining({ scriptId: 's1' }));
  expect(speakWithDevice).not.toHaveBeenCalled();
  expect(screen.queryByText('고품질 목소리를 못 받아 기기 목소리로 읽어요')).not.toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_line_voice_fallback', { engine: 'cloud', to: 'supertonic', reason: 'missing' });
});

test('받아 둔 서버 음성을 틀지 못해도 앱 목소리가 준비돼 있으면 그것으로 읽는다(SOMA-937)', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue('file:///cache/broken.wav');
  jest.mocked(tts.play).mockRejectedValueOnce(Object.assign(new Error('재생 실패: not_started'), { kind: 'playback' }));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.discardSpeechFile).toHaveBeenCalledWith('file:///cache/broken.wav');
  expect(tts.speak).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', expect.objectContaining({ scriptId: 's1' }));
  expect(speakWithDevice).not.toHaveBeenCalled();
  expect(logEvent).toHaveBeenCalledWith('reading_line_voice_fallback', { engine: 'cloud', to: 'supertonic', reason: 'play_failed' });
});

test('대사 바로 앞의 지문은 지문 카드로 띄워 멈추고 상대 읽기를 미뤘다가, 다음을 누르면 그 대사로 간다(SOMA-937)', async () => {
  mockBeatMs.value = 60_000;
  try {
    await startPlay(PARTNER_FIRST);

    expect(await screen.findByText('서연이 자리에 앉는다.')).toBeOnTheScreen();
    expect(screen.getByText('지문')).toBeOnTheScreen();
    expect(screen.queryByText('응, 늦어서 미안해.')).not.toBeOnTheScreen();
    expect(tts.speak).not.toHaveBeenCalled();
    expect(tts.play).not.toHaveBeenCalled();
    expect(speakWithDevice).not.toHaveBeenCalled();

    await fireEvent.press(screen.getByText('다음'));
    expect(await screen.findByText(ME)).toBeOnTheScreen();
    expect(screen.queryByText('지문')).not.toBeOnTheScreen();
    expect(screen.getByText('(서연이 자리에 앉는다.)')).toBeOnTheScreen();
  } finally {
    mockBeatMs.value = 0;
  }
});

test('첫 대사 앞의 장면 머리는 시작 전엔 기록 맨 위에 보이고, 시작하면 지문 카드로 띄운 뒤 시간이 지나면 넘어간다(SOMA-937)', async () => {
  mockBeatMs.value = 300;
  try {
    await startPlay({ start_line_id: 'l2', end_line_id: 'l5' }, scriptDetail(TWO_ROLE_LINES), { begin: false });
    expect(await screen.findByText('1장 카페')).toBeOnTheScreen();
    expect(screen.queryByText('지문')).not.toBeOnTheScreen();

    await begin();
    expect(await screen.findByText('지문')).toBeOnTheScreen();
    expect(await screen.findByText(ME, {}, { timeout: 3000 })).toBeOnTheScreen();
    expect(screen.getByText('1장 카페')).toBeOnTheScreen();
  } finally {
    mockBeatMs.value = 0;
  }
});

// ── SOMA-1117: 지문 읽어 주기 ─────────────────────────────────────────────────────
/** 목 함수가 처음 불린 순서 — 안 불렸으면 무한대. */
const firstCall = (fn: unknown) => (fn as jest.Mock).mock.invocationCallOrder[0] ?? Infinity;
/** 지문 읽어 주기를 켜 두고, 기기 목소리 읽기가 끝나는 때를 테스트가 정한다. */
async function directionVoiceOn() {
  await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ advanceMode: 'voice', rate: 1.2, pauseSec: 2, directionVoice: true }));
  const speech: { finish: () => void } = { finish: () => undefined };
  jest.mocked(speakWithDevice).mockImplementationOnce(() => new Promise<void>((resolve) => (speech.finish = resolve)));
  return speech;
}

test('SOMA-1117: 지문 읽어 주기를 켜면 지문 카드의 지문을 기기 목소리로 읽고, 다 읽은 뒤에야 다음 대사로 간다', async () => {
  mockBeatMs.value = 60_000;
  try {
    const speech = await directionVoiceOn();
    await startPlay(PARTNER_FIRST);

    expect(await screen.findByText('지문')).toBeOnTheScreen();
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledWith('서연이 자리에 앉는다.', '', { locale: 'ko-KR' }));
    // 읽는 동안은 상대 읽기·마이크를 열지 않는다.
    expect(tts.play).not.toHaveBeenCalled();
    expect(mic).toBeNull();
    // 정한 속도(1.2배)가 기기 목소리에 든다 — 기기 목소리는 읽을 때 이 값을 쓴다.
    expect(readingPlaybackRate()).toBe(1.2);

    await act(async () => speech.finish());
    expect(await screen.findByText(ME, {}, { timeout: 3000 })).toBeOnTheScreen();
    expect(screen.queryByText('지문')).not.toBeOnTheScreen();
    // 다 읽고 넘어갔으니 상대 대사를 읽기 전에 멈추기를 부르지 않았다.
    expect(firstCall(stopDeviceVoice)).toBeGreaterThan(firstCall(tts.play));
  } finally {
    mockBeatMs.value = 0;
  }
});

test('SOMA-1117: 지문을 읽는 중에 다음을 누르면 읽기를 멈추고 바로 그 대사로 간다', async () => {
  mockBeatMs.value = 60_000;
  try {
    await directionVoiceOn();
    await startPlay(PARTNER_FIRST);
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledWith('서연이 자리에 앉는다.', '', { locale: 'ko-KR' }));

    await fireEvent.press(screen.getByText('다음'));
    expect(await screen.findByText(ME)).toBeOnTheScreen();
    // 상대 대사를 읽기 전에 지문 읽기부터 멈췄다.
    expect(firstCall(tts.play)).toBeLessThan(Infinity);
    expect(firstCall(stopDeviceVoice)).toBeLessThan(firstCall(tts.play));
    expect(screen.queryByText('지문')).not.toBeOnTheScreen();
  } finally {
    mockBeatMs.value = 0;
  }
});

test('SOMA-1117: 지문을 읽는 중에 일시정지하거나 화면을 나가면 읽기를 멈춘다', async () => {
  mockBeatMs.value = 60_000;
  try {
    await directionVoiceOn();
    await startPlay(PARTNER_FIRST);
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledWith('서연이 자리에 앉는다.', '', { locale: 'ko-KR' }));

    await fireEvent.press(screen.getByText('일시정지'));
    await waitFor(() => expect(stopDeviceVoice).toHaveBeenCalled());
    expect(screen.queryByText(ME)).not.toBeOnTheScreen();

    jest.mocked(stopDeviceVoice).mockClear();
    await screen.unmount();
    expect(stopDeviceVoice).toHaveBeenCalled();
  } finally {
    mockBeatMs.value = 0;
  }
});

test('SOMA-1117: 지문 읽어 주기를 켜도 기기 목소리가 없으면 지금처럼 정한 시간만 띄우고 넘긴다', async () => {
  mockBeatMs.value = 300;
  try {
    // 기기 목소리 읽기를 붙잡아 두지 않는다 — 불리지 않은 한 번짜리 흉내가 다음 테스트로 새지 않게 설정만 켠다.
    await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: true }));
    jest.mocked(hasDeviceVoice).mockResolvedValue(false);
    await startPlay(PARTNER_FIRST);

    expect(await screen.findByText('지문')).toBeOnTheScreen();
    expect(await screen.findByText(ME, {}, { timeout: 3000 })).toBeOnTheScreen();
    expect(speakWithDevice).not.toHaveBeenCalled();
  } finally {
    mockBeatMs.value = 0;
  }
});

test('SOMA-1117: 일시정지가 끊은 지문 읽기는 다 읽은 것으로 치지 않고, 이어서 하면 그 지문을 처음부터 다시 읽는다', async () => {
  mockBeatMs.value = 60_000;
  try {
    const speech = await directionVoiceOn();
    // 실제 기기 목소리처럼 멈추면 읽기가 끝난 것으로 돌아온다. 최소로 보이는 시간(1.5초)이 지난 뒤라 바로 넘어갈 수 있는 때다.
    jest.mocked(stopDeviceVoice).mockImplementation(() => speech.finish());
    await startPlay(PARTNER_FIRST);
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledTimes(1));
    await act(async () => new Promise((resolve) => setTimeout(resolve, 1600)));

    await fireEvent.press(screen.getByText('일시정지'));
    expect(await screen.findByText('이어서')).toBeOnTheScreen();
    expect(screen.getByText('지문')).toBeOnTheScreen();

    jest.mocked(speakWithDevice).mockImplementationOnce(() => new Promise<void>(() => undefined));
    await act(async () => new Promise((resolve) => setTimeout(resolve, 600))); // 버튼 줄이 바뀐 직후의 누름 잠금
    await fireEvent.press(screen.getByText('이어서'));
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledTimes(2));
    expect(speakWithDevice).toHaveBeenLastCalledWith('서연이 자리에 앉는다.', '', { locale: 'ko-KR' });
    expect(tts.play).not.toHaveBeenCalled();
  } finally {
    jest.mocked(stopDeviceVoice).mockReset();
    mockBeatMs.value = 0;
  }
});

test('SOMA-1117: 모든 배역이 내 배역이라 상대 대사가 없어도 지문을 읽고, 다 읽은 뒤에 마이크를 연다', async () => {
  mockBeatMs.value = 60_000;
  try {
    const speech = await directionVoiceOn();
    await startPlay({ ...PARTNER_FIRST, my_character_ids: ['c1', 'c2'], my_character_names: ['민재', '서연'] });
    await waitFor(() => expect(speakWithDevice).toHaveBeenCalledWith('서연이 자리에 앉는다.', '', { locale: 'ko-KR' }));
    expect(mic).toBeNull();

    await act(async () => speech.finish());
    await waitFor(() => expect(mic).not.toBeNull(), { timeout: 3000 });
  } finally {
    mockBeatMs.value = 0;
  }
});

test('받아 둔 서버 음성을 틀지 못하면 그 파일을 지우고 이 줄은 기기 목소리로 읽은 뒤 넘어간다', async () => {
  jest.mocked(tts.isReady).mockReturnValue(false); // 앱 목소리를 받아 두지 않은 기기 — 기기 목소리로 대신한다(SOMA-937)
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue('file:///cache/broken.wav');
  jest.mocked(tts.play).mockRejectedValueOnce(Object.assign(new Error('재생 실패: not_started'), { kind: 'playback' }));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledWith('file:///cache/broken.wav');
  expect(tts.discardSpeechFile).toHaveBeenCalledWith('file:///cache/broken.wav');
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
});

test('서버 음성을 못 받았는데 기기 목소리도 없으면 글로 보이고 다음을 눌러 넘긴다', async () => {
  jest.mocked(tts.isReady).mockReturnValue(false); // 앱 목소리를 받아 두지 않은 기기 — 기기 목소리로 대신한다(SOMA-937)
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  jest.mocked(hasDeviceVoice).mockResolvedValue(false);
  queue.take.mockResolvedValue(null);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('글로 보기')).toBeOnTheScreen();
  expect(speakWithDevice).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test('앱 목소리를 못 쓰는 기기는 처음 한 번 안내하고, 계속하면 기기 목소리로 읽으며 다시 묻지 않게 남긴다', async () => {
  await markUnsupported('1');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('이 기기에서는\n앱 목소리를 쓸 수 없어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('계속하기'));
  await begin();

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(await AsyncStorage.getItem('acttub.reading.appVoiceUnsupported')).toBe(`noticed@${APP_VERSION}`);
});

test('앱 목소리를 못 쓴다는 안내를 이미 봤으면 바로 기기 목소리로 시작한다', async () => {
  await markUnsupported('noticed');
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
});

test('앱 목소리 안내에서 나가면 상세로 간다', async () => {
  await markUnsupported('1');
  const server = await startPlay(PARTNER_FIRST, undefined, { begin: false });

  await fireEvent.press(await screen.findByLabelText('뒤로'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
});

test('목소리가 없고 Wi-Fi 가 아니면 용량을 묻고, 받지 않으면 기기 목소리로 읽는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 내려받을까요?')).toBeOnTheScreen();
  expect(screen.getByText('Wi-Fi가 아니에요. 약 400.0MB를 한 번 내려받아요. 지금 받지 않으면 상대 대사를 기기 기본 목소리로 읽어요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('나중에'));
  await begin();

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test.each(['cellular', 'unknown'] as const)('%s에서 처음 시작하면 남은 크기를 소수점 한 자리까지 묻는다', async (network) => {
  jest.mocked(missingModelBytes).mockReturnValue(398_075_273);
  jest.mocked(currentNetworkType).mockResolvedValue(network);
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 내려받을까요?')).toBeOnTheScreen();
  expect(screen.getByText('Wi-Fi가 아니에요. 약 379.6MB를 한 번 내려받아요. 지금 받지 않으면 상대 대사를 기기 기본 목소리로 읽어요.')).toBeOnTheScreen();
});

test('Wi-Fi에서 처음 시작하면 내려받기를 묻지 않는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(398_075_273);
  jest.mocked(currentNetworkType).mockResolvedValue('wifi');
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.queryByText('상대역 목소리를 내려받을까요?')).not.toBeOnTheScreen();
  expect(tts.ensureReady).toHaveBeenCalled();
});

test('목소리 모델을 다 받아 둔 기기는 이동통신이어도 내려받기를 묻지 않는다(SOMA-772)', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(0);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.queryByText('상대역 목소리를 내려받을까요?')).not.toBeOnTheScreen();
  expect(tts.ensureReady).toHaveBeenCalled();
  expect(missingModelBytes).toHaveBeenCalledWith('fp32');
});

test('받다 만 모델이 있으면 남은 양만 묻는다(SOMA-772)', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(100 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('Wi-Fi가 아니에요. 약 100.0MB를 한 번 내려받아요. 지금 받지 않으면 상대 대사를 기기 기본 목소리로 읽어요.')).toBeOnTheScreen();
});

test('내려받기를 고르면 받는 양과 불러오는 단계를 보이고, 다 되면 앱 목소리로 읽는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  let report: (p: Parameters<NonNullable<Parameters<typeof tts.ensureReady>[0]>>[0]) => void = () => undefined;
  let done: () => void = () => undefined;
  jest.mocked(tts.ensureReady).mockImplementation((onProgress) => {
    report = onProgress!;
    return new Promise<void>((resolve) => (done = resolve));
  });
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  await fireEvent.press(await screen.findByText('내려받기'));
  expect(await screen.findByText('음성을 준비하고 있어요…')).toBeOnTheScreen();

  await act(async () => report({ phase: 'download', receivedBytes: 100 * 1024 * 1024, totalBytes: 400 * 1024 * 1024, percent: 25, etaSeconds: 30 }));
  expect(screen.getByText('상대역 목소리를 준비하고 있어요…')).toBeOnTheScreen();
  expect(screen.getByText('25% · 100 / 400MB · 곧 끝나요')).toBeOnTheScreen();
  expect(screen.getByText('처음 한 번만 받아요')).toBeOnTheScreen();
  expect(screen.getByText('와이파이에서 받는 걸 권해요.')).toBeOnTheScreen();

  await act(async () => report({ phase: 'load', done: 2, total: 4 }));
  expect(screen.getByText('목소리를 불러오고 있어요…')).toBeOnTheScreen();
  expect(screen.getByText('40%')).toBeOnTheScreen();
  await waitFor(async () => expect(await AsyncStorage.getItem('acttub.reading.modelLoadStarted')).toBe('1'));

  await act(async () => report({ phase: 'ready' }));
  expect(screen.getByText('80%')).toBeOnTheScreen();
  await waitFor(async () => expect(await AsyncStorage.getItem('acttub.reading.modelLoadStarted')).toBeNull());

  await act(async () => done());
  await begin();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledWith('file:///speech.wav');
});

test('목소리를 내려받는 중에 뒤로 가면(안드로이드 뒤로 키) 리딩 탭 첫 화면으로 간다', async () => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('wifi');
  let report: (p: Parameters<NonNullable<Parameters<typeof tts.ensureReady>[0]>>[0]) => void = () => undefined;
  jest.mocked(tts.ensureReady).mockImplementation((onProgress) => {
    report = onProgress!;
    return new Promise<void>(() => undefined);
  });
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  expect(await screen.findByText('음성을 준비하고 있어요…')).toBeOnTheScreen();
  await act(async () => report({ phase: 'download', receivedBytes: 100 * 1024 * 1024, totalBytes: 400 * 1024 * 1024, percent: 25, etaSeconds: 30 }));
  expect(screen.getByText('상대역 목소리를 준비하고 있어요…')).toBeOnTheScreen();

  const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
  const back = preventRemove.mock.calls.filter(([on]) => on).at(-1)[1];
  await act(async () => back({ data: { action: { type: 'GO_BACK' } } }));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
  os.restore();
});

test.each([
  ['storage', new VoicePrepareError('storage', 'full', { neededBytes: 500 * 1024 * 1024 }), '저장 공간이 부족해요. 500.0MB 이상 비운 뒤 다시 시도해 주세요.'],
  ['storage(크기 모름)', new VoicePrepareError('storage', 'full'), '저장 공간이 부족해요. 400.0MB 이상 비운 뒤 다시 시도해 주세요.'],
  ['network', new VoicePrepareError('network', 'down'), '인터넷 연결을 확인한 뒤 다시 시도해 주세요.'],
])('목소리 준비가 %s 오류로 실패하면 이유를 알리고 다시 받기로 이어 간다', async (_name, error, message) => {
  jest.mocked(tts.ensureReady).mockRejectedValueOnce(error);
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 못 만들었어요')).toBeOnTheScreen();
  expect(screen.getByText(message)).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_voice_failed', { kind: (error as VoicePrepareError).kind });

  await fireEvent.press(screen.getByText('다시 시도'));
  await begin();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test('이유를 모르는 준비 실패는 이유 줄 없이 안내만 보이고, 뒤로 가면 상세로 간다', async () => {
  jest.mocked(tts.ensureReady).mockRejectedValueOnce(new Error('boom'));
  const server = await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 못 만들었어요')).toBeOnTheScreen();
  expect(screen.getByText('「다시 시도」를 누르세요. 안 되면 기기 목소리로 해요.')).toBeOnTheScreen();
  expect(screen.queryByText('인터넷 연결을 확인한 뒤 다시 시도해 주세요.')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByLabelText('뒤로'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
});

test('모델을 한 번 못 올리면 다시 시도하게 하고, 이어서 또 못 올리면 앱 목소리 불가로 남기고 받은 모델을 지운 뒤 안내한다', async () => {
  jest.mocked(tts.ensureReady).mockRejectedValue(new VoicePrepareError('model_load', 'bad model'));
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 못 만들었어요')).toBeOnTheScreen();
  expect(removeDownloadedAssets).not.toHaveBeenCalled();
  expect(await AsyncStorage.getItem('acttub.reading.appVoiceUnsupported')).toBeNull();

  await fireEvent.press(screen.getByText('다시 시도'));
  expect(await screen.findByText('이 기기에서는\n앱 목소리를 쓸 수 없어요')).toBeOnTheScreen();
  expect(removeDownloadedAssets).toHaveBeenCalledWith('fp32');
  expect(await AsyncStorage.getItem('acttub.reading.appVoiceUnsupported')).toBe(`1@${APP_VERSION}`);
});

test('불러오다 네트워크로 그만두면 불러오기 시작 표시를 지운다 — 다음에 못 쓰는 기기로 세지 않는다', async () => {
  jest.mocked(tts.ensureReady).mockImplementationOnce(async (onProgress) => {
    onProgress!({ phase: 'load', done: 0, total: 4 });
    throw new VoicePrepareError('network', 'offline');
  });
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('상대역 목소리를 못 만들었어요')).toBeOnTheScreen();
  expect(await AsyncStorage.getItem('acttub.reading.modelLoadStarted')).toBeNull();
});

test('서버에 작은 묶음이 없어 두 배 큰 원본을 받아야 하면, 그 크기로 다시 묻고 허락한 뒤에만 받는다', async () => {
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  jest.mocked(activeVariant).mockReturnValue('fp16');
  jest.mocked(missingModelBytes).mockImplementation((variant) => (variant === 'fp16' ? 190 : 380) * 1024 * 1024);
  jest.mocked(tts.ensureReady).mockImplementationOnce(async () => {
    jest.mocked(activeVariant).mockReturnValue('fp32');
    throw new VoicePrepareError('unknown', 'fp16 bundle unavailable');
  });
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText(/약 190\.0MB를 한 번 내려받아요/)).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('내려받기'));
  expect(await screen.findByText(/약 380\.0MB를 한 번 내려받아요/)).toBeOnTheScreen();
  expect(tts.ensureReady).toHaveBeenCalledTimes(1);
  expect(logEvent).not.toHaveBeenCalledWith('reading_voice_failed', expect.anything());

  await fireEvent.press(screen.getByText('내려받기'));
  await begin();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.ensureReady).toHaveBeenCalledTimes(2);
});

test('미리 만든 음성이 없으면 앱 목소리로 그 자리에서 읽는다', async () => {
  queue.take.mockResolvedValue(null);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.speak).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { scriptId: 's1', lang: 'ko' });
});

test('저장한 소리를 못 틀면 기기 목소리로 읽고, 지운 저장본은 큐에서 잊어 다시 꺼내지 않는다', async () => {
  jest.mocked(tts.play).mockRejectedValueOnce(new Error('player crashed'));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('reading_line_voice_failed', expect.objectContaining({ engine: 'supertonic', kind: 'unknown', reason: 'other', message: 'player crashed' }));
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(tts.discardSpeechFile).toHaveBeenCalledWith('file:///speech.wav');
  expect(queue.forget).toHaveBeenCalledWith('file:///speech.wav');
});

// SOMA-1062 — 원인을 가르려고 실패 기록에 경우·앱 상태·직전 마이크 실패를 싣는다.
test('저장한 소리를 못 틀면 어느 경우인지·화면 밖이었는지·직전 마이크 실패를 함께 남긴다', async () => {
  mockMic.start.mockResolvedValue(false);
  jest.mocked(tts.play).mockRejectedValueOnce(new VoicePrepareError('playback', '재생 실패: not_started'));
  const state = AppState as unknown as { currentState: unknown };
  const original = state.currentState;
  state.currentState = 'background';
  try {
    await startPlay();
    expect(await screen.findByText('말이 들리지 않아요. 다음을 눌러 넘길 수 있어요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('다음'));
    await waitFor(() => expect(logEvent).toHaveBeenCalledWith('reading_line_voice_failed', expect.objectContaining({
      engine: 'supertonic',
      kind: 'playback',
      reason: 'not_started',
      message: '재생 실패: not_started',
      app_state: 'background',
      mic_failed_ms_ago: expect.any(Number),
    })));
  } finally {
    state.currentState = original;
  }
});

// SOMA-1062 — 멈춤의 tts.stop() 이 재생을 끝난 것으로 돌려주자 줄이 다음으로 넘어가 화면 밖에서 다음 재생을 시작했다.
test('상대 줄을 읽다 배경으로 가며 멈추면 넘기지도 다른 목소리로 바꾸지도 않고, 이어서 그 줄을 같은 소리로 다시 읽는다', async () => {
  let endPlay: () => void = () => undefined;
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>((resolve) => (endPlay = resolve)));
  // 실제 엔진처럼 멈춤은 읽던 재생을 끝난 것으로 돌려준다.
  jest.mocked(tts.stop).mockImplementation(() => endPlay());
  const server = await startPlay(PARTNER_FIRST);
  await waitFor(() => expect(tts.play).toHaveBeenCalledTimes(1));
  expect(tts.play).toHaveBeenCalledWith('file:///speech.wav');

  await act(async () => appStateListeners.forEach((l) => l('background')));
  await afterControlsSwap();
  expect(screen.getByText('이어서')).toBeOnTheScreen();
  expect(mockMic.start).not.toHaveBeenCalled();
  expect(speakWithDevice).not.toHaveBeenCalled();
  expect(tts.speak).not.toHaveBeenCalled();
  expect(logEvent).not.toHaveBeenCalledWith('reading_line_voice_failed', expect.anything());
  expect(server.saveProgress).not.toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l5' }));

  jest.mocked(tts.stop).mockImplementation(() => undefined);
  jest.mocked(tts.play).mockResolvedValue(undefined);
  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledTimes(2);
  expect(tts.play).toHaveBeenLastCalledWith('file:///speech.wav');
  expect(speakWithDevice).not.toHaveBeenCalled();
});

// 11/5 문의 「인원이 많은 대본에서 상대 배역 대사 하나가 씹힌다」 — 목소리 실패를 기록만 하고 넘기던 길을 막는다.
test('앱 목소리로 그 자리에서 읽다 실패한 상대 줄은 건너뛰지 않고 기기 목소리로 읽는다', async () => {
  queue.take.mockResolvedValue(null);
  jest.mocked(tts.speak).mockRejectedValueOnce(new Error('synth failed'));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(logEvent).toHaveBeenCalledWith('reading_line_voice_failed', { engine: 'supertonic', kind: 'unknown', to: 'device_voice' });
});

test('앱 목소리가 실패하고 기기 목소리도 없으면 그 줄을 글로 보이고 다음을 눌러 넘긴다', async () => {
  jest.mocked(hasDeviceVoice).mockResolvedValue(false);
  queue.take.mockResolvedValue(null);
  jest.mocked(tts.speak).mockRejectedValueOnce(new Error('synth failed'));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('글로 보기')).toBeOnTheScreen();
  expect(screen.queryByText(ME)).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test('저장한 소리를 못 틀었는데 기기 목소리가 없으면 그 줄을 건너뛰지 않고 글로 보인다', async () => {
  jest.mocked(hasDeviceVoice).mockResolvedValue(false);
  jest.mocked(tts.play).mockRejectedValueOnce(new Error('player crashed'));
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('글로 보기')).toBeOnTheScreen();
  expect(screen.queryByText(ME)).not.toBeOnTheScreen();
});

test('괄호가 닫히지 않은 상대 줄도 소리 내 읽는다 — 지문이 다음 줄로 넘어간 대본(11/5 문의)', async () => {
  const detail = scriptDetail([
    ['scene', '1장 카페'],
    ['dialogue', '민재', '오늘 왔구나.'],
    ['dialogue', '서연', '(문을 열며 그래, 들어와'],
    ['dialogue', '민재', '괜찮아.'],
  ]);
  queue.take.mockResolvedValue(null);
  await startPlay({ start_line_id: 'l3', end_line_id: 'l4' }, detail);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.speak).toHaveBeenCalledWith('문을 열며 그래, 들어와', expect.any(String), expect.anything());
});

test('구간에 상대 대사가 없으면 목소리를 준비하지 않는다', async () => {
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test('자동 넘김 안내를 숨기지 않았으면 [시작] 위에 안내를 보이고, [시작]을 누르면 다음부터 숨기도록 이 기기에 남긴 뒤 시작한다(10/29)', async () => {
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText('말이 끝나면 저절로 넘어가요. 준비되면 「시작」을 누르세요.')).toBeOnTheScreen();
  expect(screen.getByText('시작 전')).toBeOnTheScreen();
  expect(queue.take).not.toHaveBeenCalled();

  expect(screen.queryByText('시작하고 이 안내는 다음부터 숨기기')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('시작'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(await AsyncStorage.getItem('acttub.reading.autoAdvanceTipHidden')).toBe('1');
});

test('시작 팝업이 떠 있어도 [나가기]로 나가고, 시작 전이라 회차를 남기지 않는다(SOMA-839)', async () => {
  const server = await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await screen.findByText('시작');

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
});

test('자동 넘김 안내를 [시작]으로 닫으면 다음부터 띄우지 않는다(10/29 — 예전엔 다음에 또 띄웠다)', async () => {
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(await AsyncStorage.getItem('acttub.reading.autoAdvanceTipHidden')).toBe('1');
});

test('자동 넘김 안내를 숨겼으면 시작 팝업 없이 준비가 끝나는 대로 읽는다(SOMA-886)', async () => {
  await AsyncStorage.setItem('acttub.reading.autoAdvanceTipHidden', '1');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.play).toHaveBeenCalledWith('file:///speech.wav');
  expect(screen.queryByText('준비됐나요?')).not.toBeOnTheScreen();
  expect(screen.queryByText('시작')).not.toBeOnTheScreen();
});

test('버튼으로 넘기는 옛 회차에는 자동 넘김 안내가 없고 말이 끝나도 넘어가지 않는다', async () => {
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay({ advance: 'manual' }, undefined, { begin: false });
  await screen.findByText('듣는 중');
  expect(screen.queryByText('준비됐나요?')).not.toBeOnTheScreen();
  expect(screen.queryByText('말이 끝나면 저절로 넘어가요. 준비되면 「시작」을 누르세요.')).not.toBeOnTheScreen();

  await speechEnds();
  expect(screen.getByText(ME)).toBeOnTheScreen();
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('서연')).toBeOnTheScreen();
});

test('[다음]으로만 넘기기 회차(manual·녹음)는 받아쓰기·녹음을 하되 말 끝·보조 넘김·늦은 넘김으로 넘어가지 않고 [다음]으로만 넘긴다(SOMA-1053)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay({ advance: 'manual', record: true }, undefined, { begin: false });
  await waitFor(() => expect(recognizer).not.toBeNull());
  expect(mockStt.start).toHaveBeenCalledWith(expect.anything(), { persist: true, locale: 'ko-KR' });
  const listener = recognizer!;
  await withFakeTimers(async () => {
    // 늦은 넘김의 조건(말 끝에 글이 모자람 → 뒤에 찬 글)과 보조 넘김의 조건(글이 찬 채 조용함)을 모두 만든다.
    await act(async () => listener.onInterim!('오늘'));
    await act(async () => listener.onEvent('speech_end'));
    await act(async () => listener.onInterim!(SAID_WHOLE_LINE));
    await tick(10_000);
    await act(async () => listener.onEvent('speech_end'));
    await tick(10_000);
  });
  expect(mockStt.finish).not.toHaveBeenCalled();
  expect(screen.getByText(ME)).toBeOnTheScreen();
  expect(screen.queryByText('괜찮아.')).toBeNull();

  mockStt.finish.mockResolvedValueOnce('오늘 왔구나');
  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('서연')).toBeOnTheScreen();
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledWith(expect.objectContaining({ lineId: 'l2', transcript: '오늘 왔구나' })));
});

test('대사 보기 줄이 펼쳐진 동안 말이 끝나면 넘김을 미뤘다가, 줄을 접고 침묵이 이어지면 넘긴다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  const listener = mic!;

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await act(async () => listener.onEvent('speech_end'));
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();

  jest.useFakeTimers();
  try {
    await fireEvent.press(screen.getByText('모든 대사 보기'));
    await act(async () => jest.advanceTimersByTime(2000));
  } finally {
    jest.useRealTimers();
  }
  expect(await screen.findByText('서연')).toBeOnTheScreen();
});

test('펼친 줄을 접은 뒤 다시 말하기 시작하면 미뤄 둔 넘김을 버린다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  const listener = mic!;

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await act(async () => listener.onEvent('speech_end'));
  jest.useFakeTimers();
  try {
    await fireEvent.press(screen.getByLabelText('대사 보기'));
    await act(async () => listener.onEvent('speech_start'));
    await act(async () => jest.advanceTimersByTime(5000));
  } finally {
    jest.useRealTimers();
  }
  expect(screen.getByText(ME)).toBeOnTheScreen();
});

test('상대 대사를 읽는 동안 대사 보기 줄이 펼쳐져 있으면 다 읽어도 접을 때까지 넘기지 않는다', async () => {
  let spoken: () => void = () => undefined;
  jest.mocked(tts.play).mockImplementationOnce(() => new Promise<void>((resolve) => (spoken = resolve)));
  await startPlay(PARTNER_FIRST);
  await waitFor(() => expect(tts.play).toHaveBeenCalled());
  expect(screen.getByText('읽는 중')).toBeOnTheScreen();

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await act(async () => spoken());
  expect(screen.queryByText(ME)).not.toBeOnTheScreen();

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
});

test('말이 오래 없으면 다음으로 넘기라고 알린다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');

  await act(async () => mic!.onEvent('timeout'));
  expect(screen.getByText('말이 들리지 않아요. 다음을 눌러 넘길 수 있어요.')).toBeOnTheScreen();
});

test('마이크를 못 열면 버튼으로 넘기라고 알린다', async () => {
  mockMic.start.mockResolvedValue(false);
  await startPlay();

  expect(await screen.findByText('말이 들리지 않아요. 다음을 눌러 넘길 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('마이크 켜는 중')).toBeOnTheScreen();
});

test('한 줄 녹음이 3분에 이르면 녹음을 멈춰 올리고, 다음을 눌러도 다시 올리지 않는다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  mockStt.finish.mockResolvedValue('오늘 왔구나');
  jest.useFakeTimers();
  try {
    await startPlay();
    await act(async () => undefined);
    await act(async () => undefined);
    expect(screen.getByText('듣는 중')).toBeOnTheScreen();
    await act(async () => jest.advanceTimersByTime(180_000));
    await act(async () => undefined);
  } finally {
    jest.useRealTimers();
  }
  expect(await screen.findByText('녹음 3분 끝')).toBeOnTheScreen();
  expect(screen.getByText('녹음은 한 줄에 3분까지예요. 다음을 눌러 넘겨요.')).toBeOnTheScreen();
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(1));

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('서연')).toBeOnTheScreen();
  expect(enqueueLineRecording).toHaveBeenCalledTimes(1);
});

test('줄이 막 바뀐 직후 [다음]을 한 번 더 눌러도 새로 시작한 상대 대사를 건너뛰지 않는다(11/5 문의 「대사가 씹힘」)', async () => {
  setNextTapGuardMs(NEXT_TAP_GUARD_MS);
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined)); // 상대 대사를 읽는 중으로 둔다
  await startPlay();
  await screen.findByText('듣는 중');
  await act(() => new Promise<void>((resolve) => setTimeout(resolve, NEXT_TAP_GUARD_MS + 50))); // 내 줄을 충분히 본 뒤

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('읽는 중')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('다음')); // 앞 줄을 넘기려던 두 번째 누름

  expect(screen.getByText('읽는 중')).toBeOnTheScreen();
  expect(screen.getByText('서연')).toBeOnTheScreen();
});

test('내 차례 [다음]은 받아쓰기를 마무리하는 동안 「넘기는 중」으로 보이고 다시 누름을 받지 않는다(11/27 검토)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  let resolveFinish: (text: string) => void = () => undefined;
  mockStt.finish.mockImplementationOnce(() => new Promise<string>((resolve) => (resolveFinish = resolve)));
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());

  await fireEvent.press(screen.getByText('다음'));
  expect(await screen.findByText('넘기는 중…')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다음' })).toBeDisabled();
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(mockStt.finish).toHaveBeenCalledTimes(1);

  await act(async () => resolveFinish('오늘 왔구나'));
  expect(await screen.findByText('서연')).toBeOnTheScreen();
  expect(screen.queryByText('넘기는 중…')).toBeNull();
  // 받아쓴 글과 녹음은 원래 줄로 남는다
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledWith(expect.objectContaining({ lineId: 'l2', transcript: '오늘 왔구나' })));
});

test('너무 커서 못 보낸 녹음은 위쪽에 잠깐 알린다', async () => {
  jest.mocked(enqueueLineRecording).mockResolvedValue({ kind: 'rejected', reason: 'too_large' });
  await startPlay();
  await screen.findByText('듣는 중');

  await speechEnds();
  expect(await screen.findByText('녹음 1개 저장 못 함')).toBeOnTheScreen();
});

test('비어 있는 녹음은 알리지 않고 종류만 기록한다', async () => {
  jest.mocked(enqueueLineRecording).mockResolvedValue({ kind: 'rejected', reason: 'empty' });
  await startPlay();
  await screen.findByText('듣는 중');

  await speechEnds();
  await waitFor(() => expect(logEvent).toHaveBeenCalledWith('reading_recording_empty', { kind: 'recorder', reason: 'empty', platform: 'ios' }));
  expect(screen.queryByText('녹음 1개 저장 못 함')).not.toBeOnTheScreen();
});

test('녹음을 끈 회차는 내 차례의 녹음 파일을 올리지 않고 지운다', async () => {
  await startPlay({ record: false });
  await screen.findByText('듣는 중');

  await speechEnds();
  await waitFor(() => expect(deleteDeviceFile).toHaveBeenCalledWith('file:///turn.m4a'));
  expect(enqueueLineRecording).not.toHaveBeenCalled();
});

test('같은 줄을 다시 말하면 시도 번호를 올려 앞 녹음을 대체한다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await speechEnds();
  await waitFor(() => expect(tts.play).toHaveBeenCalled());

  await fireEvent.press(screen.getByLabelText('이전 대사'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  await speechEnds();

  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(2));
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => [input.lineId, input.attemptNo])).toEqual([
    ['l2', 1],
    ['l2', 2],
  ]);
});

test('리딩 중 지금 줄을 고치면 멈췄다가, 저장하면 고친 글로 그 줄을 처음부터 다시 한다', async () => {
  const fixed = scriptDetail([TWO_ROLE_LINES[0], ['dialogue', '민재', '오늘 와 줬구나.'], ...TWO_ROLE_LINES.slice(2)]);
  const server = await startPlay();
  server.patchLine.mockResolvedValue(fixed);
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByLabelText('줄 고치기'));
  expect(screen.getByText('이어서')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('글'), '오늘 와 줬구나.');
  await fireEvent.press(screen.getByText('저장'));

  expect(await screen.findByText('오늘 와 줬구나.')).toBeOnTheScreen();
  expect(server.patchLine).toHaveBeenCalledWith('s1', 'l2', { text: '오늘 와 줬구나.' });
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l2' })));
});

test('멈춘 채 줄 고치기를 열었다 닫으면 멈춘 채로 둔다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();

  await fireEvent.press(screen.getByLabelText('줄 고치기'));
  await fireEvent.press(screen.getByText('취소'));
  expect(screen.getByText('이어서')).toBeOnTheScreen();
});

test('고친 줄이 대사가 아니게 되고 남은 대사가 없으면 완료로 간다', async () => {
  // 배역이 둘인 대본의 마지막 줄 하나만 구간이다 — 배역이 하나뿐이면 독백이라 다른 화면이다(SOMA-597).
  const detail = scriptDetail(TWO_ROLE_LINES);
  const asDirection = { ...detail, lines: detail.lines.map((l) => (l.id === 'l5' ? { ...l, kind: 'direction' as const, character_id: null, dialogue_no: null } : l)) };
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' }, detail);
  server.patchLine.mockResolvedValue(asDirection);
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByLabelText('줄 고치기'));
  await fireEvent.press(screen.getByText('지문'));
  await fireEvent.press(screen.getByText('저장'));

  // 인식을 못 쓰는 기기(typing)라 말한 대사 없이 끝나도 완료다(SOMA-773 예외).
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(server.patchLine).toHaveBeenCalledWith('s1', 'l5', { kind: 'direction' });
});

test('인식된 말이 없어도 끝까지 가면 완료로 보내고 별점을 묻는다(10/25 — 마이크가 못 알아들어도 연습 1회)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('아직 인식된 말이 없어요');

  await speechEnds(() => recognizer);
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.queryByText('연습으로 세지 않았어요')).not.toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true })));
  await waitFor(() => expect(mockAskRating).toHaveBeenCalledWith({ kind: 'reading' }));
});

test('음성 인식을 못 쓰는 기기는 인식된 말 없이 끝까지 가도 완료로 보내고 별점을 묻는다(SOMA-773 예외)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'typing', reason: 'denied' });
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');

  await speechEnds();
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.queryByText('연습으로 세지 않았어요')).not.toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true })));
  await waitFor(() => expect(mockAskRating).toHaveBeenCalledWith({ kind: 'reading' }));
});

test('이어하기 전에 서버가 받은 인식이 있으면 이번에 말이 없어도 완료다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  const server = await startPlay({
    start_line_id: 'l5',
    end_line_id: 'l5',
    different_lines: [{ line_id: 'l2', dialogue_no: 1, said: '오늘 왔다', different_words: [{ text: '오늘', differs: false }] }],
  });
  await screen.findByText('아직 인식된 말이 없어요');

  await speechEnds(() => recognizer);
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true })));
  await waitFor(() => expect(mockAskRating).toHaveBeenCalledWith({ kind: 'reading' }));
});

test('진행 저장이 끝난 회차라고 거절되면 실행을 닫고 상세로 안내한다', async () => {
  const server = await startPlay();
  server.saveProgress.mockRejectedValue(new ApiError(409, 'closed', 'session_closed'));
  await screen.findByText('듣는 중');

  await speechEnds();
  expect(await screen.findByText('이미 끝난 회차예요. 상세에서 새로 시작해 주세요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('상세로'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).not.toHaveBeenCalled();
});

test('완료 저장이 끊기면 나중에 보여 준다고 알린다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  server.saveProgress.mockRejectedValue(new Error('offline'));
  await screen.findByText('아직 인식된 말이 없어요');

  mockStt.finish.mockResolvedValueOnce('괜찮아');
  await speechEnds(() => recognizer);
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(await screen.findByText('연결되면 비교 결과를 보여 드릴게요.')).toBeOnTheScreen();
});

test('완료 저장의 응답을 잃어 끝난 회차라고 거절되면 회차 상세의 비교 결과를 보인다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  const different = [{ line_id: 'l5', dialogue_no: 3, said: '괜찮다', different_words: [{ text: '괜찮아.', differs: true }] }];
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  server.saveProgress.mockRejectedValue(new ApiError(409, 'closed', 'session_closed'));
  let answer: () => void = () => undefined;
  server.getSession.mockImplementation(() => new Promise((resolve) => (answer = () => resolve(sessionDetail({ different_lines: different })))));
  await screen.findByText('아직 인식된 말이 없어요');

  mockStt.finish.mockResolvedValueOnce('괜찮다');
  await speechEnds(() => recognizer);
  expect(await screen.findByText('말한 것을 원문과 비교하고 있어요.')).toBeOnTheScreen();
  await act(async () => answer());
  expect(await screen.findByText('원문과 다르게 말한 대사')).toBeOnTheScreen();
  expect(screen.getByText('이번 연습 구간의 대사예요.', { exact: false })).toBeOnTheScreen();
  expect(screen.queryByText('이미 끝난 회차예요. 상세에서 새로 시작해 주세요.')).not.toBeOnTheScreen();
});

test('완료 화면의 다시 연습은 같은 설정으로 새 회차를 시작해 실행 화면을 다시 연다', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  server.startSession.mockResolvedValue(sessionDetail({ id: 'r2' }));
  await screen.findByText('듣는 중');
  await speechEnds();

  await pressWhenReady('다시 읽기');
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({
    my_character_ids: ['c1'],
    start_line_id: 'l5',
    end_line_id: 'l5',
    mode: 'read',
    advance: 'silence',
    record: true,
  }));
});

test('자동 넘김 회차의 다시 읽기는 자동 넘김·녹음 없음 그대로 새 회차를 시작한다(11/1 폰 확인)', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5', advance: 'timed', record: false }, undefined, { begin: false });
  server.startSession.mockResolvedValue(sessionDetail({ id: 'r2', advance: 'timed', record: false }));
  // 내 줄 하나 — 기본 2초 쉬고 끝난다.
  expect(await screen.findByText('리딩 완료', {}, { timeout: 5000 })).toBeOnTheScreen();

  await pressWhenReady('다시 읽기');
  await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play'));
  expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ advance: 'timed', record: false }));
});

test('다시 연습을 시작하지 못하면 이유를 알린다', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  server.startSession.mockRejectedValue(new ApiError(422, 'bad', 'invalid_characters'));
  await screen.findByText('듣는 중');
  await speechEnds();

  await pressWhenReady('다시 읽기');
  expect(await screen.findByText('연습을 시작하지 못했어요')).toBeOnTheScreen();
  expect(mockRouter.replace).not.toHaveBeenCalledWith('/reading/play');
});

test('완료 화면이 뜬 직후에는 다시 연습·완료를 받지 않고, 다시 연습은 실행 중 [다음] 자리(아래 줄)에 두지 않는다(SOMA-772)', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.getByText('이번 리딩 어땠나요?')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다시 읽기' })).toBeDisabled();
  await fireEvent.press(screen.getByText('다시 읽기'));
  await fireEvent.press(screen.getByText('홈으로 가기'));
  expect(server.startSession).not.toHaveBeenCalled();
  expect(mockRouter.dismissTo).not.toHaveBeenCalledWith('/(tabs)');
  await waitFor(() => expect(screen.getByRole('button', { name: '다시 읽기' })).toBeEnabled(), { timeout: 2000 });
});

test('완료 화면에 상대역 구하기·물어보기 줄이 있고, 누르면 미리 채운 글쓰기를 연다(SOMA-1054)', async () => {
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('community_prompt_shown', { from: 'reading_done' });
  await fireEvent.press(screen.getByRole('button', { name: '이 장면 같이 할 상대역 구하기' }));
  expect(logEvent).toHaveBeenCalledWith('community_prompt_tap', { from: 'reading_done', kind: 'partner' });
  expect(mockRouter.push).toHaveBeenLastCalledWith({
    pathname: '/community-new',
    params: expect.objectContaining({ category: 'free', from: 'reading_done', kind: 'partner', title: expect.stringMatching(/^\[상대역 구함\] /) }),
  });
  const partner = jest.mocked(mockRouter.push).mock.calls.at(-1)?.[0] as { params: { body: string } };
  expect(partner.params.body).toMatch(/^같이 리딩할 상대역을 구해요\.\n작품: .+\n제 배역: .+$/);

  await fireEvent.press(screen.getByRole('button', { name: '다른 배우한테 물어보기' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith({
    pathname: '/community-new',
    params: expect.objectContaining({ category: 'question', from: 'reading_done', kind: 'question', title: expect.stringMatching(/ 질문$/) }),
  });
});

test('게스트는 완료 화면에 게시판으로 이어 주는 줄이 없다(SOMA-1054)', async () => {
  mockAccountType = 'guest';
  try {
    await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
    await screen.findByText('듣는 중');
    await speechEnds();

    expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
    expect(screen.queryByText('이 장면 같이 할 상대역 구하기')).not.toBeOnTheScreen();
    expect(screen.queryByText('다른 배우한테 물어보기')).not.toBeOnTheScreen();
    expect(logEvent).not.toHaveBeenCalledWith('community_prompt_shown', expect.anything());
  } finally {
    mockAccountType = 'member';
  }
});

test('올리는 중인 녹음이 있으면 완료 화면에 수를 보인다', async () => {
  jest.mocked(pendingRecordingUploads).mockResolvedValue(2);
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText('녹음 2개 저장 중')).toBeOnTheScreen();
});

test('이어 하기는 저장된 줄 바로 앞 상대 대사부터 읽고, 그 상대 대사의 위치는 저장하지 않는다', async () => {
  const server = await startPlay({ current_line_id: 'l5', progress_seq: 3, progress: { done: 2, total: 3 } });

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(queue.take).toHaveBeenCalledWith({ text: '응, 늦어서 미안해.', preset: 'F1', lang: 'ko', lineId: 'l4', part: 0 });
  await screen.findByText('괜찮아.');
  await waitFor(() => expect(server.saveProgress).toHaveBeenCalledWith('r1', expect.objectContaining({ progress_seq: 4, current_line_id: 'l5' })));
  expect(server.saveProgress).toHaveBeenCalledTimes(1);
});

test('예전에 기기에서 발음 피드백(실험)을 켜 두었어도 완료 화면에 무료 발음 피드백을 보이지 않는다 — 발음은 Pro 발음 보고서만', async () => {
  await AsyncStorage.setItem('acttub.reading.voiceFeedback', '1');
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay({ start_line_id: 'l2', end_line_id: 'l2' });
  await screen.findByText('아직 인식된 말이 없어요');

  mockStt.finish.mockResolvedValueOnce('오늘 갔구나');
  await speechEnds(() => recognizer);

  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(screen.queryByText('발음 피드백')).not.toBeOnTheScreen();
  expect(screen.queryByText('‘왔구나’ → ‘갔구나’로 들렸어요')).not.toBeOnTheScreen();
  expect(logEvent).not.toHaveBeenCalledWith('reading_pronunciation_feedback', expect.anything());
});

test('녹음을 끈 회차는 음성 인식에 녹음을 남기라고 하지 않는다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  await startPlay({ record: false });

  await screen.findByText('아직 인식된 말이 없어요');
  expect(mockStt.start).toHaveBeenCalledWith(expect.anything(), { persist: false, locale: 'ko-KR' });
});

test('못 보낸 녹음이 이어지면 수를 더해 알리고 잠시 뒤 지운다', async () => {
  jest.mocked(enqueueLineRecording).mockResolvedValue({ kind: 'rejected', reason: 'too_long' });
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay();
  await screen.findByText('듣는 중');
  await speechEnds();
  expect(await screen.findByText('녹음 1개 저장 못 함')).toBeOnTheScreen();

  await fireEvent.press(screen.getByLabelText('이전 대사'));
  jest.useFakeTimers();
  try {
    await act(async () => undefined);
    await act(async () => mic!.onEvent('speech_end'));
    await act(async () => undefined);
    expect(screen.getByText('녹음 2개 저장 못 함')).toBeOnTheScreen();
    await act(async () => jest.advanceTimersByTime(4000));
  } finally {
    jest.useRealTimers();
  }
  expect(screen.queryByText('녹음 2개 저장 못 함')).not.toBeOnTheScreen();
});

test('녹음 올리기 대기 수가 바뀌면 완료 화면에 바로 반영한다', async () => {
  let notify: (n: number) => void = () => undefined;
  jest.mocked(onRecordingQueueChange).mockImplementation((fn: (n: number) => void) => {
    notify = fn;
    return () => undefined;
  });
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();
  await screen.findByText('리딩 완료');

  await act(async () => notify(3));
  expect(screen.getByText('녹음 3개 저장 중')).toBeOnTheScreen();
});

test('완료 화면에 못 올린 녹음이 남아 있는 동안만 다시 보내기를 켜 둔다', async () => {
  let notify: (n: number) => void = () => undefined;
  jest.mocked(onRecordingQueueChange).mockImplementation((fn: (n: number) => void) => {
    notify = fn;
    return () => undefined;
  });
  const stop = jest.fn();
  jest.mocked(retryRecordingUploads).mockReturnValue(stop);
  jest.mocked(pendingRecordingUploads).mockResolvedValue(1);
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  expect(retryRecordingUploads).not.toHaveBeenCalled();

  await speechEnds();
  expect(await screen.findByText('녹음 1개 저장 중')).toBeOnTheScreen();
  expect(retryRecordingUploads).toHaveBeenCalledTimes(1);

  await act(async () => notify(2));
  expect(retryRecordingUploads).toHaveBeenCalledTimes(1);
  expect(stop).not.toHaveBeenCalled();

  await act(async () => notify(0));
  expect(stop).toHaveBeenCalledTimes(1);
  expect(screen.queryByText('녹음 2개 저장 중')).not.toBeOnTheScreen();
});

test('목소리가 없어도 Wi-Fi 면 묻지 않고 바로 받는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.queryByText('상대역 목소리를 내려받을까요?')).not.toBeOnTheScreen();
  expect(tts.ensureReady).toHaveBeenCalledTimes(1);
});

test('앱 목소리도 기기 목소리도 없는 기기는 상대 대사를 글로 보인다', async () => {
  await markUnsupported('noticed');
  jest.mocked(hasDeviceVoice).mockResolvedValue(false);
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText('글로 보기')).toBeOnTheScreen();
  expect(screen.getByText('응, 늦어서 미안해.')).toBeOnTheScreen();
});

test('서버 음성을 못 받은 안내는 회차에서 한 번만 띄운다', async () => {
  jest.mocked(tts.isReady).mockReturnValue(false); // 앱 목소리를 받아 두지 않은 기기 — 기기 목소리로 대신한다(SOMA-937)
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  queue.take.mockResolvedValue(null);
  const detail = scriptDetail([['dialogue', '서연', '먼저 왔어?'], ['dialogue', '서연', '앉아.'], ['dialogue', '민재', '응.']]);
  await startPlay({ start_line_id: 'l1', end_line_id: 'l3' }, detail);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(jest.mocked(speakWithDevice).mock.calls).toEqual([['먼저 왔어?', 'M1', { locale: 'ko-KR' }], ['앉아.', 'M1', { locale: 'ko-KR' }]]);
  expect(screen.getAllByText('고품질 목소리를 못 받아 기기 목소리로 읽어요')).toHaveLength(1);
});

test('한 줄 녹음이 3분에 이르면 녹음기 녹음도 멈춰 올리고 넘기기를 기다린다', async () => {
  jest.useFakeTimers();
  try {
    await startPlay();
    await act(async () => undefined);
    await act(async () => undefined);
    await act(async () => jest.advanceTimersByTime(180_000));
    await act(async () => undefined);
  } finally {
    jest.useRealTimers();
  }
  expect(await screen.findByText('녹음 3분 끝')).toBeOnTheScreen();
  await waitFor(() => expect(jest.mocked(enqueueLineRecording).mock.calls.map(([i]) => [i.lineId, i.transcriptSource])).toEqual([['l2', 'none']]));
});

test.each([
  ['멈추면', () => fireEvent.press(screen.getByText('일시정지'))],
  ['나가면', () => fireEvent.press(screen.getByText('나가기'))],
  ['화면이 내려가면', () => screen.unmount()],
])('줄이 끝나기 전에 %s 녹음기가 쓰던 녹음 조각을 지운다', async (_how, close) => {
  await startPlay();
  await screen.findByText('듣는 중');

  await close();
  await waitFor(() => expect(jest.mocked(deleteDeviceFile).mock.calls).toEqual([['file:///turn.m4a']]));
  expect(enqueueLineRecording).not.toHaveBeenCalled();
});

test.each([['일시정지하면', '일시정지'], ['나가면', '나가기']])('받아쓰는 줄이 끝나기 전에 %s 인식기가 쓰던 녹음 조각을 지운다', async (_how, button) => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());

  await fireEvent.press(screen.getByText(button));
  await waitFor(() => expect(jest.mocked(deleteDeviceFile).mock.calls).toEqual([['file:///turn.wav']]));
  expect(mockStt.abort).toHaveBeenCalled();
  expect(enqueueLineRecording).not.toHaveBeenCalled();
});

test('인식기가 녹음 파일을 다 쓰기 전에도 다음 줄로 넘어가고, 다 쓰면 그 줄의 녹음으로 올린다(SOMA-631)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  let written: (uri: string) => void = () => undefined;
  mockStt.detachRecording.mockReturnValueOnce(new Promise((resolve) => (written = resolve)));
  await startPlay();
  mockStt.finish.mockResolvedValueOnce('오늘 와 줬구나');
  await speechEnds(() => recognizer);
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  expect(enqueueLineRecording).not.toHaveBeenCalled();

  await act(async () => written('file:///late.wav'));
  await waitFor(() => expect(uploaded()).toEqual([['l2', 'file:///late.wav', '오늘 와 줬구나']]));
});

test('모든 대사를 가리면 지금 줄만 가리고, 지나간 대사(내 것·상대 것)와 장면 줄은 그대로 보인다', async () => {
  let finishPartner: () => void = () => undefined;
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>((resolve) => (finishPartner = resolve)));
  await startPlay({ start_line_id: 'l1' });
  await screen.findByText('듣는 중');
  expect(screen.getByText('1장 카페')).toBeOnTheScreen();

  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await fireEvent.press(screen.getByText('모든 대사 가리기'));
  await speechEnds();
  await waitFor(() => expect(tts.play).toHaveBeenCalled());

  // 지나간 내 대사는 원문으로 펼치고(SOMA-785), 지금 읽는 상대 대사는 가린 그대로다.
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.queryByText('응, 늦어서 미안해.')).not.toBeOnTheScreen();
  expect(screen.getByText('1장 카페')).toBeOnTheScreen();
  expect(screen.queryByText('첫 단어')).not.toBeOnTheScreen();

  // 상대 대사가 지나가면 원문으로 보이고(SOMA-802, 10/22 결정), 지금 내 줄만 가린다.
  await act(async () => finishPartner());
  expect(await screen.findByText('응, 늦어서 미안해.')).toBeOnTheScreen();
  expect(screen.queryByText('괜찮아.')).not.toBeOnTheScreen();
});

test('멈춘 채 나가면 다시 멈추지 않고 그 위치를 저장한다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');
  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l2' }));
});

test('다시 연습을 여러 번 눌러도 새 회차는 하나만 시작한다', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  let started: () => void = () => undefined;
  server.startSession.mockImplementation(() => new Promise((resolve) => (started = () => resolve(sessionDetail({ id: 'r2' })))));
  await screen.findByText('듣는 중');
  await speechEnds();

  await pressWhenReady('다시 읽기');
  // SOMA-828: 누른 뒤에는 버튼 글자가 「준비하는 중…」으로 바뀐다. 그 버튼을 한 번 더 눌러도 새 회차는 하나다.
  await fireEvent.press(screen.getByText('준비하는 중…'));
  await act(async () => started());
  expect(server.startSession).toHaveBeenCalledTimes(1);
  expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play');
});

test('시작 전에는 대사 보기·다음 버튼 대신 [시작]만 있어 대사 보기 시트를 열 수 없다', async () => {
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await screen.findByText('말이 끝나면 저절로 넘어가요. 준비되면 「시작」을 누르세요.');

  expect(screen.queryByLabelText('대사 보기')).not.toBeOnTheScreen();
  expect(screen.queryByText('다음')).not.toBeOnTheScreen();
  expect(screen.queryByText('고르는 동안은 다음 줄로 넘어가지 않아요')).not.toBeOnTheScreen();
});

test('목소리를 준비하는 중에 화면을 떠나면 마이크를 확인하지 않는다', async () => {
  let micAnswer: (ok: 'granted') => void = () => undefined;
  jest.mocked(requestMicPermission).mockImplementation(() => new Promise((resolve) => (micAnswer = resolve)));
  await startPlay({}, undefined, { begin: false });
  await screen.unmount();

  await act(async () => micAnswer('granted'));
  expect(detectSttPolicy).not.toHaveBeenCalled();
});

test('목소리를 받는 중에 화면을 떠나면 준비가 끝나도 실행하지 않는다', async () => {
  let ready: () => void = () => undefined;
  jest.mocked(tts.ensureReady).mockImplementation(() => new Promise<void>((resolve) => (ready = resolve)));
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await waitFor(() => expect(tts.ensureReady).toHaveBeenCalled());
  await screen.unmount();

  await act(async () => ready());
  expect(queue.take).not.toHaveBeenCalled();
});

test('화면을 떠난 뒤 모델 올리기가 두 번째로 실패해도 못 쓰는 기기로 남기고 받은 모델을 지운다', async () => {
  await AsyncStorage.setItem('acttub.reading.modelLoadFailures', '1');
  let fail: () => void = () => undefined;
  jest.mocked(tts.ensureReady).mockImplementation(() => new Promise<void>((_resolve, reject) => (fail = () => reject(new VoicePrepareError('model_load', 'bad')))));
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await waitFor(() => expect(tts.ensureReady).toHaveBeenCalled());
  await screen.unmount();

  await act(async () => fail());
  await waitFor(async () => expect(await AsyncStorage.getItem('acttub.reading.appVoiceUnsupported')).toBe(`1@${APP_VERSION}`));
  expect(removeDownloadedAssets).toHaveBeenCalledWith('fp32');
});

test('녹음을 큐에 넣다 실패해도 다음 줄로 넘어간다', async () => {
  jest.mocked(enqueueLineRecording).mockRejectedValue(new Error('disk'));
  await startPlay();
  await screen.findByText('듣는 중');

  await speechEnds();
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  expect(screen.queryByText('녹음 1개 저장 못 함')).not.toBeOnTheScreen();
});

test('이어 하기도 준비가 끝나면 [시작]을 눌러야 이어 읽는다', async () => {
  await startPlay({ current_line_id: 'l5', progress_seq: 3, progress: { done: 2, total: 3 } }, undefined, { begin: false });

  expect(await screen.findByText('시작')).toBeOnTheScreen();
  expect(queue.take).not.toHaveBeenCalled();
  await begin();
  await waitFor(() => expect(queue.take).toHaveBeenCalled());
});

test('다르게 말한 대사가 여럿이면 두 줄까지만 보이고 수를 알린다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  const word = (text: string) => [{ text, differs: true }];
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  server.saveProgress.mockResolvedValue({
    current_line_id: null,
    elapsed_seconds: 0,
    progress_seq: 1,
    status: 'completed',
    different_lines: [
      { line_id: 'l2', dialogue_no: 1, said: '오늘', different_words: word('오늘') },
      { line_id: 'l5', dialogue_no: 3, said: '괜찮', different_words: word('괜찮아.') },
      { line_id: 'gone', dialogue_no: 9, said: '없음', different_words: word('없는 줄') },
    ],
  });
  await screen.findByText('아직 인식된 말이 없어요');
  mockStt.finish.mockResolvedValueOnce('괜찮');
  await speechEnds(() => recognizer);

  expect(await screen.findByText('3개')).toBeOnTheScreen();
  expect(screen.getByText('1번 대사')).toBeOnTheScreen();
  expect(screen.getByText('3번 대사')).toBeOnTheScreen();
  expect(screen.queryByText('9번 대사')).not.toBeOnTheScreen();
});

test('[시작] 전에 나가기: 확인 없이 회차를 지운 뒤 이미 있는 상세로 돌아간다', async () => {
  const server = await startPlay({}, undefined, { begin: false });
  await screen.findByText('시작');

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
  expect(server.deleteSession).toHaveBeenCalledTimes(1);
  expect(server.saveProgress).not.toHaveBeenCalled();
  expect(mockRouter.replace).not.toHaveBeenCalled();

  // 화면이 내려간 뒤(removed) 다시 지우지 않는다.
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));
  expect(server.deleteSession).toHaveBeenCalledTimes(1);
});

test('[시작] 전 회차 지우기가 실패해도 상세로 나간다', async () => {
  const server = await startPlay({}, undefined, { begin: false });
  server.deleteSession.mockRejectedValue(new Error('offline'));
  await screen.findByText('시작');

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
});

test('이어하기 회차는 [시작] 전에 나가도 지우지 않는다', async () => {
  const server = await startPlay({ progress_seq: 2, current_line_id: 'l4' }, undefined, { begin: false });
  await screen.findByText('시작');

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  expect(server.deleteSession).not.toHaveBeenCalled();
});

test('[시작] 전에 버튼이 아닌 길(뒤로 가기)로 내려가도 회차를 지운다, 시작한 뒤에는 지우지 않는다', async () => {
  // removed 는 화면이 unmount 된 뒤에 온다(SDK 58).
  const server = await startPlay({}, undefined, { begin: false });
  await screen.findByText('시작');
  await screen.unmount();
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));
  expect(server.deleteSession).toHaveBeenCalledWith('r1');
  expect(server.saveProgress).not.toHaveBeenCalled();

  mockRemoveListeners.length = 0;
  const started = await startPlay();
  await screen.findByText('듣는 중');
  await screen.unmount();
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));
  expect(started.deleteSession).not.toHaveBeenCalled();
});

async function maskMine() {
  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await fireEvent.press(screen.getByText('내 대사만 가리기'));
}

test('가린 내 대사는 말한 뒤 원문으로 펼치고, 다르게 말한 어절에 밑줄을 긋고 말한 것을 아래에 보인다(SOMA-785)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay();
  await screen.findByText('듣는 중');
  await maskMine();
  expect(screen.queryByText('오늘 왔구나.')).not.toBeOnTheScreen();

  mockStt.finish.mockResolvedValueOnce('오늘 왔');
  await speechEnds(() => recognizer);
  await waitFor(() => expect(tts.play).toHaveBeenCalled());

  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.getByText('왔구나.')).toHaveStyle({ textDecorationLine: 'underline' });
  expect(screen.getByText('오늘')).not.toHaveStyle({ textDecorationLine: 'underline' });
  expect(screen.getByText('말한 것  오늘 왔')).toBeOnTheScreen();
});

test('가린 내 대사를 말하지 않고 넘겨도 지나간 줄은 원문으로 보이고, 말한 것 줄은 없다(SOMA-785)', async () => {
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay();
  await screen.findByText('듣는 중');
  await maskMine();

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(tts.play).toHaveBeenCalled());
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.queryByText(/^말한 것/)).not.toBeOnTheScreen();
});

test('말이 끝나면 지금 내 줄 카드도 원문을 펼치고 「다 말했어요」를 보이며 첫 단어·원문 보기를 숨긴다(SOMA-785)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  await startPlay();
  await screen.findByText('듣는 중');
  await maskMine();
  expect(screen.getByText('원문 보기')).toBeOnTheScreen();

  mockStt.finish.mockImplementation(() => new Promise<string>(() => undefined)); // 받아쓰기를 거두는 중에 멈춰 둔다
  await speechEnds(() => recognizer);

  expect(await screen.findByText('다 말했어요')).toBeOnTheScreen();
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.queryByText('원문 보기')).not.toBeOnTheScreen();
  expect(screen.queryByText('첫 단어')).not.toBeOnTheScreen();
});

test('지나간 대사를 누르면 상대 목소리를 멈추고 그 줄부터 다시 하며 안내를 띄운다 — 녹음 규칙은 [이전]과 같다(SOMA-785)', async () => {
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay();
  await screen.findByText('듣는 중');
  await speechEnds();
  await waitFor(() => expect(tts.play).toHaveBeenCalledTimes(1));

  await fireEvent.press(screen.getByText('오늘 왔구나.'));

  expect(await screen.findByText('「오늘 왔구나.」부터 다시 읽어요')).toBeOnTheScreen();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.stop).toHaveBeenCalled();
  await speechEnds();
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(2));
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => [input.lineId, input.attemptNo])).toEqual([
    ['l2', 1],
    ['l2', 2],
  ]);
});

test('내 차례에 녹음하던 중 지나간 상대 대사를 누르면 녹음 조각을 지우고 그 상대 대사를 다시 읽는다(SOMA-785)', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');
  await speechEnds();
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  await screen.findByText('듣는 중');
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  jest.mocked(deleteDeviceFile).mockClear();

  await fireEvent.press(screen.getByText('응, 늦어서 미안해.'));

  expect(await screen.findByText('「응, 늦어서 미안해.」부터 다시 읽어요')).toBeOnTheScreen();
  await waitFor(() => expect(deleteDeviceFile).toHaveBeenCalledWith('file:///turn.m4a'));
  await waitFor(() => expect(queue.take).toHaveBeenLastCalledWith({ text: '응, 늦어서 미안해.', preset: 'F1', lang: 'ko', lineId: 'l4', part: 0 }));
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l4' })));
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => input.lineId)).toEqual(['l2']);
});

test('긴 대사로 돌아가면 안내는 대사 앞부분만 보인다(SOMA-785)', async () => {
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay({ start_line_id: 'l1', end_line_id: 'l2' }, scriptDetail([['dialogue', '민재', '오늘은 정말 오래 기다렸어, 너 안 오는 줄 알았거든.'], ['dialogue', '서연', '미안해.']]));
  await screen.findByText('듣는 중');
  await speechEnds();
  await waitFor(() => expect(tts.play).toHaveBeenCalled());

  await fireEvent.press(screen.getByText('오늘은 정말 오래 기다렸어, 너 안 오는 줄 알았거든.'));
  expect(await screen.findByText('「오늘은 정말 오래 기다렸어,…」부터 다시 읽어요')).toBeOnTheScreen();
});

/** 함께 말하는 줄(SOMA-709)이 든 대본 — 묶음 배역은 g1·g2 이고 member_ids 로 멤버를 가리킨다. */
function togetherScript() {
  const seeds: [string, string][] = [
    ['민재', '오늘 왔구나.'],
    ['민재, 서연', '같이 가자.'],
    ['서연, 지호', '우리 먼저 갈게.'],
    ['서연', '응.'],
    ['지호', '그래.'],
  ];
  const detail = scriptDetail(seeds.map(([role, text]) => ['dialogue', role, text] as const) as never);
  const ids: Record<string, string> = { 민재: 'c1', 서연: 'c2', 지호: 'c3', '민재, 서연': 'g1', '서연, 지호': 'g2' };
  const members: Record<string, string[]> = { g1: ['c1', 'c2'], g2: ['c2', 'c3'] };
  // scriptDetail 은 묶음 이름에 c1·c2… 를 겹쳐 주므로 이름으로 다시 맞춘다.
  detail.characters = detail.characters.map((c) => ({ ...c, id: ids[c.name], member_ids: members[ids[c.name]] ?? [] }));
  detail.lines = detail.lines.map((l, i) => ({ ...l, character_id: ids[seeds[i][0]] }));
  return detail;
}

test('함께 말하는 줄에 내 배역이 들어 있으면 내 차례로 듣고, 들어 있지 않으면 상대역이 읽는다. 이름표는 「함께 · 멤버」다(SOMA-785)', async () => {
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startPlay({ start_line_id: 'l1', end_line_id: 'l5' }, togetherScript());
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText('함께 · 민재·서연 · 내 차례')).toBeOnTheScreen();
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
  await speechEnds();

  expect(await screen.findByText('함께 · 서연·지호')).toBeOnTheScreen();
  await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '우리 먼저 갈게.' })));
  expect(screen.getByText('함께 · 민재·서연')).toBeOnTheScreen();
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => input.lineId)).toEqual(['l1', 'l2']);
  expect(queue.prime).toHaveBeenCalledWith(expect.not.arrayContaining([expect.objectContaining({ text: '같이 가자.' })]));
});

// ── 독백(SOMA-597) ─────────────────────────────────────────────────────────────
const MONO = scriptDetail([
  ['dialogue', '민지', '그래서 더 말하기 싫었어.'],
  ['dialogue', '민지', '네가 그걸 아니까.'],
  ['dialogue', '민지', '나도 내가 얼마나 준비했는지 알아.'],
  ['dialogue', '민지', '그래서 더 아팠어.'],
]);
type MonoListener = Listener & { onEnd?: () => void };

async function startMonologue() {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const server = await startPlay({ start_line_id: 'l1', end_line_id: 'l4', my_character_ids: ['c1'], my_character_names: ['민지'] }, MONO);
  await waitFor(() => expect(recognizer).not.toBeNull());
  return server;
}

test('SOMA-934: 일반 대본도 같은 배역이 10줄 넘게 이어 말하면 10줄씩 말풍선을 끊는다', async () => {
  const lines = [
    ...Array.from({ length: 11 }, (_, i) => ['dialogue', '민재', `민재 ${i + 1}번 줄.`] as ['dialogue', string, string]),
    ['dialogue', '서연', '서연 대답.'] as ['dialogue', string, string],
  ];
  await startPlay({ start_line_id: 'l1', end_line_id: 'l12' }, scriptDetail(lines));

  expect(await screen.findByText('민재 1번 줄.')).toBeOnTheScreen();
  expect(screen.getByText('민재 10번 줄.')).toBeOnTheScreen();
  expect(screen.queryByText('민재 11번 줄.')).not.toBeOnTheScreen();
});

test('SOMA-934: 독백은 대사 10줄씩 말풍선으로 끊어, 처음엔 첫 말풍선(1~10줄)만 보인다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const twelve = scriptDetail(Array.from({ length: 12 }, (_, i) => ['dialogue', '민지', `독백 ${i + 1}번 줄이야.`] as ['dialogue', string, string]));
  await startPlay({ start_line_id: 'l1', end_line_id: 'l12', my_character_ids: ['c1'], my_character_names: ['민지'] }, twelve);

  expect(await screen.findByText('독백 1번 줄이야.')).toBeOnTheScreen();
  expect(screen.getByText('독백 10번 줄이야.')).toBeOnTheScreen();
  expect(screen.queryByText('독백 11번 줄이야.')).not.toBeOnTheScreen();
});

test('SOMA-934: 독백은 뒤에 말풍선이 남았으면 아래 주 버튼이 「다음 대사」이고, 누르면 다음 말풍선이 생긴다 — 마지막 말풍선에서만 「끝내기」', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const twelve = scriptDetail(Array.from({ length: 12 }, (_, i) => ['dialogue', '민지', `독백 ${i + 1}번 줄이야.`] as ['dialogue', string, string]));
  await startPlay({ start_line_id: 'l1', end_line_id: 'l12', my_character_ids: ['c1'], my_character_names: ['민지'] }, twelve);
  await waitFor(() => expect(recognizer).not.toBeNull());
  const abortsBefore = mockStt.abort.mock.calls.length;

  expect(screen.queryByText('끝내기')).not.toBeOnTheScreen();
  await fireEvent.press(await screen.findByText('다음 대사'));
  expect(await screen.findByText('독백 11번 줄이야.')).toBeOnTheScreen();
  expect(screen.getByText('독백 1번 줄이야.')).toBeOnTheScreen();
  expect(screen.getByText('끝내기')).toBeOnTheScreen();
  expect(screen.queryByText('다음 대사')).not.toBeOnTheScreen();
  // 녹음·받아쓰기는 끊지 않고 이어진다.
  expect(mockStt.abort.mock.calls.length).toBe(abortsBefore);
});

test('첫 리딩 독백에서 아무것도 못 알아들은 채 그만 읽기를 누르면 끝 화면과 저장 위치 모두 0줄이다(10/29)', async () => {
  setFirstReadingSession(sessionDetail({}).id);
  try {
    const server = await startMonologue();
    await fireEvent.press(screen.getByText('그만 읽기'));

    expect(await screen.findByText(/첫 리딩을 해 봤어요/)).toBeOnTheScreen();
    expect(screen.getByText(/대사 4개 중 0개/)).toBeOnTheScreen();
    // 이어 읽기 카드(서버 K/N)도 0 — 첫 문장을 현재 줄로 남긴다.
    await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ current_line_id: 'l1', complete: false })));
  } finally {
    setFirstReadingSession(null);
  }
});

test('SOMA-597: 독백 시작 전에는 자동 넘김 대신 끝까지 읽고 끝내기를 누르는 안내를 보인다', async () => {
  await AsyncStorage.removeItem('acttub.reading.autoAdvanceTipHidden');
  await startPlay({ start_line_id: 'l1', end_line_id: 'l4', my_character_ids: ['c1'], my_character_names: ['민지'] }, MONO, { begin: false });

  expect(await screen.findByText('독백은 끝까지 이어서 읽고 「끝내기」를 눌러요. 준비되면 「시작」을 누르세요.')).toBeOnTheScreen();
  expect(screen.queryByText('말이 끝나면 저절로 넘어가요. 준비되면 「시작」을 누르세요.')).not.toBeOnTheScreen();
  expect(mockStt.start).not.toHaveBeenCalled();
  await begin();
  expect(await screen.findByText('계속 녹음 중')).toBeOnTheScreen();
});

test('SOMA-597: 독백은 문장 목록을 한 카드에 보이고 계속 녹음한다 — 상대역 목소리·[이전] 없이 [끝내기], 위에 N / M문장', async () => {
  await startMonologue();

  expect(screen.getByText('민지 · 혼자 읽기')).toBeOnTheScreen();
  expect(await screen.findByText('계속 녹음 중')).toBeOnTheScreen();
  expect(screen.getByText('1 / 4문장 · 01:05')).toBeOnTheScreen();
  for (const text of ['그래서 더 말하기 싫었어.', '네가 그걸 아니까.', '나도 내가 얼마나 준비했는지 알아.', '그래서 더 아팠어.']) {
    expect(screen.getByText(text)).toBeOnTheScreen();
  }
  expect(screen.getByText('끝내기')).toBeOnTheScreen();
  expect(screen.queryByLabelText('이전')).not.toBeOnTheScreen();
  expect(screen.queryByText('다음')).not.toBeOnTheScreen();
  expect(tts.speak).not.toHaveBeenCalled();
  expect(mockStt.start).toHaveBeenCalledTimes(1);
  expect(mockStt.start).toHaveBeenCalledWith(expect.anything(), { persist: true, locale: 'ko-KR' });
});

test('SOMA-597: 읽는 위치를 따라 강조만 옮기고, 말이 멈춰도(일부러 3초 넘게 쉼) 줄이 넘어가거나 녹음이 잘리지 않는다', async () => {
  await startMonologue();
  const listener = recognizer as MonoListener;

  await act(async () => listener.onInterim!('그래서 더 말하기 싫었어'));
  await waitFor(() => expect(screen.getByText('2 / 4문장 · 01:05')).toBeOnTheScreen(), { timeout: 2000 });

  await act(async () => listener.onEvent('speech_end'));
  await act(async () => listener.onEvent('timeout'));
  expect(mockStt.finish).not.toHaveBeenCalled();
  expect(enqueueLineRecording).not.toHaveBeenCalled();
  expect(screen.getByText('2 / 4문장 · 01:05')).toBeOnTheScreen();
  expect(screen.queryByText('끝까지 읽었어요')).not.toBeOnTheScreen();
});

test('SOMA-597: 인식기가 스스로 끝나면 그 조각만 올리고 곧바로 다시 듣는다 — 받아쓴 글은 이어 붙는다', async () => {
  await startMonologue();
  const first = recognizer as MonoListener;
  await act(async () => first.onInterim!('그래서 더 말하기 싫었어'));
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어');
  recognizer = null;

  await act(async () => first.onEnd!());
  await waitFor(() => expect(mockStt.start).toHaveBeenCalledTimes(2));
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(1));
  expect(jest.mocked(enqueueLineRecording).mock.calls[0][0]).toEqual(
    expect.objectContaining({ lineId: 'l1', uri: 'file:///turn.wav', transcript: '그래서 더 말하기 싫었어', transcriptSource: 'stt' }),
  );
  await act(async () => (recognizer as MonoListener).onInterim!('네가 그걸'));
  expect(screen.getByText('그래서 더 말하기 싫었어 네가 그걸')).toBeOnTheScreen();
});

test('독백을 읽다 일시정지하면 그때까지의 녹음과 받아쓴 글을 올리고, 지금 문장 앞까지 말한 것을 저장한다', async () => {
  const server = await startMonologue();
  await act(async () => (recognizer as MonoListener).onInterim!('그래서 더 말하기 싫었어 네가'));
  await waitFor(() => expect(screen.getByText('2 / 4문장 · 01:05')).toBeOnTheScreen(), { timeout: 2000 });
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸');

  await fireEvent.press(screen.getByLabelText('일시정지'));

  await waitFor(() => expect(uploaded()).toEqual([['l1', 'file:///turn.wav', '그래서 더 말하기 싫었어 네가 그걸']]));
  expect(mockStt.abort).not.toHaveBeenCalled();
  expect(deleteDeviceFile).not.toHaveBeenCalled();
  await waitFor(() =>
    expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({
      complete: false,
      current_line_id: 'l2',
      line_results: [{ line_id: 'l1', said: '그래서 더 말하기 싫었어' }],
    })),
  );
});

test.each([['「나가기」를 누르면', true], ['iOS 에서 밀어서 나가면', false]])('독백을 읽다 %s 그때까지의 녹음을 올리고 말한 것을 저장한다', async (_how, pressed) => {
  const server = await startMonologue();
  await act(async () => (recognizer as MonoListener).onInterim!('그래서 더 말하기 싫었어 네가'));
  await waitFor(() => expect(screen.getByText('2 / 4문장 · 01:05')).toBeOnTheScreen(), { timeout: 2000 });
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸');

  if (pressed) await fireEvent.press(screen.getByText('나가기'));
  await screen.unmount();

  await waitFor(() => expect(uploaded()).toEqual([['l1', 'file:///turn.wav', '그래서 더 말하기 싫었어 네가 그걸']]));
  expect(mockStt.abort).not.toHaveBeenCalled();
  await waitFor(() =>
    expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({
      current_line_id: 'l2',
      line_results: [{ line_id: 'l1', said: '그래서 더 말하기 싫었어' }],
    })),
  );
});

test('독백의 녹음 조각은 서로 다른 문장에 올라가 앞 조각을 지우지 않는다', async () => {
  await startMonologue();
  for (const [n, text] of ['그래서', '더 말하기', '싫었어'].entries()) {
    const listener = recognizer as MonoListener;
    recognizer = null;
    mockStt.finish.mockResolvedValueOnce(text);
    await act(async () => listener.onEnd!());
    await waitFor(() => expect(mockStt.start).toHaveBeenCalledTimes(n + 2));
  }
  await waitFor(() => expect(uploaded().map(([lineId, , text]) => [lineId, text])).toEqual([['l1', '그래서'], ['l2', '더 말하기'], ['l3', '싫었어']]));
});

test('앞 조각의 받아쓰기가 끝나기 전에 이어서 해도, 끝난 뒤에 새 듣기를 연다', async () => {
  await startMonologue();
  await act(async () => (recognizer as MonoListener).onInterim!('그래서 더'));
  let finish: (text: string) => void = () => undefined;
  mockStt.finish.mockReturnValueOnce(new Promise((resolve) => (finish = resolve)));
  await fireEvent.press(screen.getByLabelText('일시정지'));
  await afterControlsSwap();
  await fireEvent.press(screen.getByText('이어서'));
  expect(mockStt.start).toHaveBeenCalledTimes(1);

  await act(async () => finish('그래서 더 말하기'));
  await waitFor(() => expect(mockStt.start).toHaveBeenCalledTimes(2));
  expect(uploaded()).toEqual([['l1', 'file:///turn.wav', '그래서 더 말하기']]);
});

/** 인식기가 스스로 끝나 녹음기가 이어받은 차례를 침묵으로 끝낸다. */
async function endAfterRecognizerStopped(heard: string) {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  if (heard) await act(async () => listener.onInterim!(heard));
  await act(async () => listener.onEnd!());
  await waitFor(() => expect(mockMic.start).toHaveBeenCalled());
  mockMic.stop.mockResolvedValueOnce({ uri: 'file:///turn.m4a', durationMs: 1500 });
  mockStt.finish.mockResolvedValueOnce(heard);
  const after = mic!;
  mic = null;
  recognizer = null;
  await act(async () => after.onEvent('speech_end'));
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(1));
}

test('인식기가 말을 받아쓴 뒤 스스로 끝났으면 말이 담긴 인식기 파일을 올리고, 그 뒤의 침묵만 담긴 녹음기 파일은 지운다', async () => {
  await endAfterRecognizerStopped('오늘 와 줬구나');
  expect(uploaded()).toEqual([['l2', 'file:///turn.wav', '오늘 와 줬구나']]);
  expect(jest.mocked(deleteDeviceFile).mock.calls).toEqual([['file:///turn.m4a']]);
});

test('인식기가 아무것도 받아쓰지 못하고 끝났으면 이어받은 녹음기 파일을 올리고 인식기 파일은 지운다', async () => {
  await endAfterRecognizerStopped('');
  expect(uploaded()).toEqual([['l2', 'file:///turn.m4a', null]]);
  expect(jest.mocked(deleteDeviceFile).mock.calls).toEqual([['file:///turn.wav']]);
});

test('인식기가 제때 마무리하지 못해도 화면에 보이던 받아쓴 글을 잃지 않는다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘 와 줬구나'));
  mockStt.finish.mockReturnValueOnce(new Promise(() => undefined));
  await act(async () => listener.onEvent('speech_end'));

  await waitFor(() => expect(uploaded()).toEqual([['l2', 'file:///turn.wav', '오늘 와 줬구나']]), { timeout: 3000 });
});

test('이어 한 회차에서 다시 말한 대사는 저장된 녹음보다 큰 시도 번호로 올린다', async () => {
  jest.mocked(recordingAttempts).mockImplementation(() => ({ l2: 2 }));
  await startPlay();
  await speechEnds();
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(1));
  expect(jest.mocked(enqueueLineRecording).mock.calls[0][0]).toEqual(expect.objectContaining({ lineId: 'l2', attemptNo: 3 }));
});

test('받아쓰기가 오류나 빈 결과면 90% 대조 없이 침묵만으로 넘긴다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  // 글이 하나도 안 왔다 — 침묵이면 넘어간다
  await act(async () => listener.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
});

test('인식기가 오류를 냈으면 글이 모자라도 침묵으로 넘기고, 인식기가 끝나면 마이크로 침묵을 이어 잰다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘'));
  mockStt.failed.mockReturnValue(true);
  await act(async () => listener.onEnd!());
  await waitFor(() => expect(mockMic.start).toHaveBeenCalled());
  await act(async () => mic!.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
});

test('인식기가 일부만 받아쓰고 스스로 멈추면 90% 대조 없이 마이크 침묵으로 넘긴다(SOMA-804)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay();
  await waitFor(() => expect(recognizer).not.toBeNull());
  const listener = recognizer!;
  await act(async () => listener.onInterim!('오늘'));
  // 오류는 없고 글도 조금 있다 — 인식기만 스스로 끝났다
  await act(async () => listener.onEnd!());
  await waitFor(() => expect(mockMic.start).toHaveBeenCalled());
  await act(async () => mic!.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
});

test('독백 결과의 다른 대본으로·홈으로 가기는 이미 있는 탭까지 내려간다(SOMA-853)', async () => {
  await startMonologue();
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸 아니까 그래서 더 아팠어');
  await fireEvent.press(screen.getByText('끝내기'));
  expect(await screen.findByText('끝까지 읽었어요')).toBeOnTheScreen();

  await waitFor(() => expect(screen.getByRole('button', { name: '홈으로 가기' })).toBeEnabled(), { timeout: 2000 });
  await fireEvent.press(screen.getByText('다른 대본으로'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
  await fireEvent.press(screen.getByText('홈으로 가기'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
  expect(mockRouter.replace).not.toHaveBeenCalledWith('/(tabs)');
});

test('독백 끝내기는 받아쓴 글을 녹음 전사로 올린다(#853)', async () => {
  await startMonologue();
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸 아니까');
  await fireEvent.press(screen.getByText('끝내기'));
  await waitFor(() => expect(enqueueLineRecording).toHaveBeenCalledTimes(1));
  expect(jest.mocked(enqueueLineRecording).mock.calls[0][0]).toEqual(
    expect.objectContaining({ transcript: '그래서 더 말하기 싫었어 네가 그걸 아니까' }),
  );
});

test('SOMA-1235: 독백 끝내기 — 한 문장도 못 받아쓰면 제목이 「목소리가 잘 안 들렸어요」다', async () => {
  await startMonologue();
  mockStt.finish.mockResolvedValueOnce('');

  await fireEvent.press(screen.getByText('끝내기'));

  expect(await screen.findByText('목소리가 잘 안 들렸어요')).toBeOnTheScreen();
  expect(screen.queryByText('끝까지 읽었어요')).not.toBeOnTheScreen();
  expect(screen.getByText('4문장 중 4문장을 빠뜨렸어요.\n빠진 문장부터 다시 해 볼까요?')).toBeOnTheScreen();
});

test('SOMA-597: 끝내기 — 끝난 뒤 문장별로 맞춰 빠뜨린 문장만 표시하고, 여기부터 다시는 그 문장부터 새 회차를 연다', async () => {
  const server = await startMonologue();
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸 아니까 그래서 더 아팠어');

  await fireEvent.press(screen.getByText('끝내기'));

  expect(await screen.findByText('끝까지 읽었어요')).toBeOnTheScreen();
  expect(screen.getByText('4문장 중 1문장을 빠뜨렸어요.\n빠진 문장부터 다시 해 볼까요?')).toBeOnTheScreen();
  expect(screen.getByText('3. 나도 내가 얼마나 준비했는지 알아.')).toBeOnTheScreen();
  expect(screen.getByText('빠뜨림 · 여기부터 다시')).toBeOnTheScreen();
  expect(screen.getAllByText('맞게 읽음')).toHaveLength(3);
  expect(screen.queryByText('원문과 다르게 말한 대사')).not.toBeOnTheScreen();
  await waitFor(() =>
    expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({
      complete: true,
      line_results: [
        { line_id: 'l1', said: '그래서 더 말하기 싫었어' },
        { line_id: 'l2', said: '네가 그걸 아니까' },
        { line_id: 'l4', said: '그래서 더 아팠어' },
      ],
    })),
  );
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => input.lineId)).toEqual(['l1']);

  await waitFor(() => expect(screen.getByText('빠뜨림 · 여기부터 다시')).toBeEnabled(), { timeout: 2000 });
  await fireEvent.press(screen.getByText('빠뜨림 · 여기부터 다시'));
  await waitFor(() => expect(server.startSession).toHaveBeenCalledWith('s1', expect.objectContaining({ start_line_id: 'l3', end_line_id: 'l4' })));
  expect(mockRouter.replace).toHaveBeenCalledWith('/reading/play');
});

test('SOMA-597: 끝까지 제대로 읽으면 빠뜨린 문장이 없다고 하고 「대사 불일치」를 띄우지 않는다', async () => {
  await startMonologue();
  mockStt.finish.mockResolvedValueOnce('그래서 더 말하기 싫었어 네가 그걸 아니까 나도 내가 얼마나 준비했는지 알아 그래서 더 아팠어');

  await fireEvent.press(screen.getByText('끝내기'));

  expect(await screen.findByText('4문장을 모두 읽었어요.')).toBeOnTheScreen();
  expect(screen.getAllByText('맞게 읽음')).toHaveLength(4);
  expect(screen.queryByText('빠뜨림 · 여기부터 다시')).not.toBeOnTheScreen();
  expect(screen.queryByText('원문과 다르게 말한 대사')).not.toBeOnTheScreen();
});

// SOMA-806 — 같은 배역 연속 대사는 한 카드·한 차례다.
const SAME_ROLE_LINES = [
  ['dialogue', '민재', '오늘 왔구나.'],
  ['dialogue', '민재', '어디 앉을래?'],
  ['direction', '서연이 자리에 앉는다.'],
  ['dialogue', '서연', '응, 늦어서 미안해.'],
  ['dialogue', '서연', '차가 막혔어.'],
  ['dialogue', '민재', '괜찮아.'],
] as Parameters<typeof scriptDetail>[0];
const SAME_ROLE_RANGE = { start_line_id: 'l1', end_line_id: 'l6', current_line_id: 'l1' };

test('SOMA-806: 내 묶음은 한 카드에 줄마다 보이고 한 번에 말하면 넘어가며, 말한 것·진행 저장은 줄별로 간다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const server = await startPlay(SAME_ROLE_RANGE, scriptDetail(SAME_ROLE_LINES));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.getByText('오늘 왔구나.')).toBeOnTheScreen();
  expect(screen.getByText('어디 앉을래?')).toBeOnTheScreen();
  expect(screen.getByText(/^0 \/ 5/)).toBeOnTheScreen();

  mockStt.finish.mockResolvedValueOnce('오늘 왔구나 어디 앉을래');
  await speechEnds(() => recognizer);
  // 상대 묶음은 상대역이 두 줄을 이어 읽고 한 번에 넘어간다.
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
  expect(queue.take.mock.calls.map(([x]) => x.text)).toEqual(['응, 늦어서 미안해.', '차가 막혔어.']);
  expect(screen.getByText(/^4 \/ 5/)).toBeOnTheScreen();

  mockStt.finish.mockResolvedValueOnce('괜찮아');
  await speechEnds(() => recognizer);
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  expect(server.saveProgress.mock.calls.map(([, body]) => body.current_line_id)).toEqual(['l4', null]);
  expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true }));
  expect(savedLines(server)).toEqual({ l1: '오늘 왔구나', l2: '어디 앉을래', l6: '괜찮아' });
  // 녹음은 차례 하나에 파일 하나 — 묶음의 첫 줄에 올린다.
  expect(jest.mocked(enqueueLineRecording).mock.calls.map(([input]) => [input.lineId, input.transcript])).toEqual([
    ['l1', '오늘 왔구나 어디 앉을래'],
    ['l6', '괜찮아'],
  ]);
});

test('SOMA-806: 지나간 묶음을 누르면 묶음 처음부터 다시 한다', async () => {
  await startPlay(SAME_ROLE_RANGE, scriptDetail(SAME_ROLE_LINES));
  await screen.findByText(ME);
  await speechEnds();
  await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());

  await fireEvent.press(screen.getByText('어디 앉을래?'));
  expect(await screen.findByText('「오늘 왔구나.」부터 다시 읽어요')).toBeOnTheScreen();
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.getByText(/^0 \/ 5/)).toBeOnTheScreen();
});

test('SOMA-806: 묶인 대사에서 고치기를 누르면 줄 고치기 페이지 안에서 고칠 줄을 칩으로 고른다', async () => {
  await startPlay(SAME_ROLE_RANGE, scriptDetail(SAME_ROLE_LINES));
  await screen.findByText('듣는 중');

  await fireEvent.press(screen.getByLabelText('줄 고치기'));
  // 고르기 시트 없이 바로 고치기 페이지가 열리고, 맨 위 「고칠 줄」 칩으로 묶인 줄을 고른다(SOMA-821).
  expect(screen.getAllByText('줄 고치기').length).toBeGreaterThan(0);
  expect(screen.getByText('고칠 줄')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText(/^2\. /));
  expect(screen.getByLabelText('글')).toHaveDisplayValue('어디 앉을래?');
  await fireEvent.press(screen.getByText(/^1\. /));
  expect(screen.getByLabelText('글')).toHaveDisplayValue('오늘 왔구나.');
});

test('SOMA-806: 묶인 내 차례는 묶음 줄 전체 글자의 90%를 받아쓴 뒤의 침묵에만 넘긴다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay(SAME_ROLE_RANGE, scriptDetail(SAME_ROLE_LINES));
  await screen.findByText(ME);
  await waitFor(() => expect(recognizer).not.toBeNull());

  // 첫 줄 「오늘 왔구나.」는 다 말했지만 묶음 글자(오늘왔구나어디앉을래 10자)의 절반이다 — 넘어가지 않는다.
  await act(async () => recognizer!.onInterim!('오늘 왔구나'));
  await act(async () => recognizer!.onEvent('speech_end'));
  expect(screen.getByText(ME)).toBeOnTheScreen();
  expect(mockStt.finish).not.toHaveBeenCalled();

  await act(async () => recognizer!.onInterim!('오늘 왔구나 어디 앉을래'));
  await act(async () => recognizer!.onEvent('speech_end'));
  await waitFor(() => expect(mockStt.finish).toHaveBeenCalledTimes(1));
});

test('iOS 는 리딩 중 밀어서 나가기를 막지 않고, 내려갈 때 읽은 데까지 저장한다', async () => {
  const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
  const server = await startPlay();
  await screen.findByText('듣는 중');
  expect(preventRemove).toHaveBeenLastCalledWith(false, expect.any(Function));
  server.saveProgress.mockClear();

  // SDK 58 의 removed 는 화면이 unmount 되고 effect 정리가 끝난 뒤에 온다 — 그 순서대로 내린다.
  await screen.unmount();
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));

  await waitFor(() => expect(server.saveProgress).toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false })));
  expect(server.saveProgress).toHaveBeenCalledTimes(1);
  expect(server.deleteSession).not.toHaveBeenCalled();
  expect(mockRouter.dismissTo).not.toHaveBeenCalled();
});

test('iOS 에서 끝까지 읽은 뒤 화면이 내려가도 진행을 다시 저장하지 않는다', async () => {
  const server = await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();
  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  await waitFor(() => expect(server.saveProgress).toHaveBeenLastCalledWith('r1', expect.objectContaining({ complete: true })));
  const saves = server.saveProgress.mock.calls.length;

  await screen.unmount();
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));
  expect(server.saveProgress).toHaveBeenCalledTimes(saves);
});

test('iOS 에서 「나가기」로 떠난 뒤 화면이 내려가도 진행을 두 번 저장하지 않는다', async () => {
  const server = await startPlay();
  await screen.findByText('듣는 중');
  server.saveProgress.mockClear();

  await fireEvent.press(screen.getByText('나가기'));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  await screen.unmount();
  await act(async () => mockRemoveListeners.forEach((fn) => fn()));

  await waitFor(() => expect(server.saveProgress).toHaveBeenCalledWith('r1', expect.objectContaining({ current_line_id: 'l2', complete: false })));
  expect(server.saveProgress).toHaveBeenCalledTimes(1);
});

test('안드로이드 뒤로 가기(usePreventRemove)도 확인 없이 저장하고 나간다', async () => {
  const os = jest.replaceProperty(Platform, 'OS', 'android');
  const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
  await startPlay();
  await screen.findByText('듣는 중');
  expect(preventRemove).toHaveBeenLastCalledWith(true, expect.any(Function));
  await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
  expect(screen.queryByText('리딩을 멈출까요?')).not.toBeOnTheScreen();
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/detail'));
  os.restore();
});

test('완료 화면은 액티 · 대사 줄 수 줄 아래에 홈으로 가기와 다른 대본으로를 둔다(pen R9.42)', async () => {
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
  await waitFor(() => expect(screen.getByRole('button', { name: '홈으로 가기' })).toBeEnabled(), { timeout: 2000 });
  await fireEvent.press(screen.getByText('다른 대본으로'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
  await fireEvent.press(screen.getByText('홈으로 가기'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
});

test('첫 리딩이면 같은 완료 화면에 칭찬 제목과 「다시 읽기 · 다른 대본으로」, 아래 고정 홈으로 가기를 보이고 평가는 묻지 않는다', async () => {
  await AsyncStorage.removeItem('acttub.reading.firstGuideSeen');
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');
  await speechEnds();

  expect(await screen.findByText(/처음인데 끝까지 읽었어요/)).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '홈으로 가기' })).toBeOnTheScreen();
  expect(screen.getByText('봄날의 대화')).toBeOnTheScreen();
  expect(screen.getByText('민재 · 대사 3개 중 1개')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다시 읽기' })).toBeOnTheScreen();
  expect(screen.getByText('다른 대본으로')).toBeOnTheScreen();
  expect(screen.queryByText('이번 리딩 어땠나요?')).not.toBeOnTheScreen();
  // 탭 묶음을 하나 더 쌓지 않고 이미 있는 홈 탭까지 내려간다(SOMA-853).
  // 처음 끝까지 읽었으면 홈에 가기 전에 불꽃을 먼저 띄우고(11/2 폰 QA), 닫으면 이미 있는 홈 탭까지 내려간다(SOMA-853).
  await pressWhenReady('홈으로 가기');
  expect(await screen.findByText('계속하기')).toBeOnTheScreen();
  expect(mockRouter.dismissTo).not.toHaveBeenCalledWith('/(tabs)');
  await fireEvent.press(screen.getByText('계속하기'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)');
  expect(mockRouter.replace).not.toHaveBeenCalledWith('/(tabs)');
});

test('첫 리딩이면 화면을 덮지 않고 지금 차례에 맞는 말풍선을 하나씩 띄우며, 읽기는 멈추지 않는다(10/29)', async () => {
  await AsyncStorage.removeItem('acttub.reading.firstGuideSeen');
  await startPlay({ start_line_id: 'l5', end_line_id: 'l5' });
  await screen.findByText('듣는 중');

  // 내 차례 — 소리 내어 읽으라는 말풍선 하나만. 예전 버튼 넷 설명 덮개는 없다.
  expect(await screen.findByText(/이제 내 대사를 소리 내어 읽어 보세요/)).toBeOnTheScreen();
  expect(screen.queryByText('알겠어요')).not.toBeOnTheScreen();
  expect(screen.queryByText(/아래 버튼 네 개만 알려 줄게요/)).not.toBeOnTheScreen();

  // 말풍선이 떠 있어도 말이 끝나면 그대로 이어 간다.
  await speechEnds();
  expect(await screen.findByText(/처음인데 끝까지 읽었어요/, {}, { timeout: 4000 })).toBeOnTheScreen();
});

test('첫 리딩 말풍선은 누르면 닫히고 같은 리딩에서 다시 뜨지 않는다', async () => {
  await AsyncStorage.removeItem('acttub.reading.firstGuideSeen');
  await startPlay();
  await screen.findByText('듣는 중');
  const mark = await screen.findByText(/이제 내 대사를 소리 내어 읽어 보세요/);
  await fireEvent.press(mark);
  expect(screen.queryByText(/이제 내 대사를 소리 내어 읽어 보세요/)).not.toBeOnTheScreen();
});

test('첫 리딩으로 시작한 회차는 위 「그만 읽기」로 언제든 끝내고 첫 리딩 끝 화면을 보인다(10/29)', async () => {
  setFirstReadingSession(sessionDetail({}).id);
  try {
    await startPlay();
    await screen.findByText('듣는 중');
    await fireEvent.press(screen.getByText('그만 읽기'));

    expect(await screen.findByText(/첫 리딩을 해 봤어요/)).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '홈으로 가기' })).toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '다시 읽기' })).toBeOnTheScreen();
  } finally {
    setFirstReadingSession(null);
  }
});

test('첫 리딩이 아닌 회차에는 「그만 읽기」를 두지 않는다', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  expect(screen.queryByText('그만 읽기')).not.toBeOnTheScreen();
});

test('다른 대본을 읽어 본 계정(앱을 다시 깐 기존 사용자)에게는 첫 리딩 말풍선 안내를 띄우지 않고 본 것으로 적는다(10/26)', async () => {
  await AsyncStorage.removeItem('acttub.reading.firstGuideSeen');
  jest.mocked(api.listReadingScripts).mockResolvedValue({
    scripts: [{ id: 'other-script', last_practiced_at: '2026-10-16T02:00:00Z' }],
    total_count: 1,
    in_progress_count: 0,
  } as never);
  try {
    await startPlay();
    await screen.findByText('듣는 중');
    await waitFor(async () => expect(await AsyncStorage.getItem('acttub.reading.firstGuideSeen')).toBe('1'));
    await speechEnds();
    await act(async () => {
      await new Promise((r) => setTimeout(r, 300));
    });
    expect(screen.queryByText(/이제 내 대사를 소리 내어 읽어 보세요/)).not.toBeOnTheScreen();
  } finally {
    jest.mocked(api.listReadingScripts).mockReset();
  }
});

// ── 예시 대본의 미리 만든 음성(example-audio) ─────────────────────────────────────────
function exampleAudio(voices: Record<string, string>, lineIds: string[]) {
  return {
    exampleId: 'rooftop',
    voices,
    lines: new Map(lineIds.map((id) => [id, { url: `https://cdn.test/${id}.mp3?sig=1`, durationMs: 1000 }])),
  };
}

test('예시 대본이고 목소리를 안 바꿨으면 모델을 받지도 묻지도 않고 미리 만든 음성으로 상대 대사를 읽는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 민재: 'M1', 서연: 'F1' }, ['l2', 'l4', 'l5']));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(loadExampleAudio).toHaveBeenCalledWith('s1', { fresh: true });
  expect(exampleLineUri).toHaveBeenCalledWith(expect.objectContaining({ exampleId: 'rooftop' }), 'l4');
  expect(tts.play).toHaveBeenCalledWith('file:///example-l4.mp3');
  expect(prefetchExampleLines).toHaveBeenCalledWith(expect.objectContaining({ exampleId: 'rooftop' }), ['l4'], expect.any(Function));
  expect(screen.queryByText('상대역 목소리를 내려받을까요?')).not.toBeOnTheScreen();
  expect(tts.ensureReady).not.toHaveBeenCalled();
  expect(tts.createQueueFor).not.toHaveBeenCalled();
  expect(speakWithDevice).not.toHaveBeenCalled();
});

test('예시 음성이 없는 줄·받지 못한 줄은 모델이 아니라 기기 목소리로 읽는다', async () => {
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 서연: 'F1' }, []));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(tts.play).not.toHaveBeenCalled();
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test('예시 음성을 받다 실패하면 그 줄은 기기 목소리로 읽는다', async () => {
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 서연: 'F1' }, ['l4']));
  jest.mocked(exampleLineUri).mockRejectedValue(new Error('timeout'));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(speakWithDevice).toHaveBeenCalledWith('응, 늦어서 미안해.', 'F1', { locale: 'ko-KR' });
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test('예시 음성이 없고 기기 목소리도 없으면 글로 보인다', async () => {
  jest.mocked(hasDeviceVoice).mockResolvedValue(false);
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 서연: 'F1' }, []));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }));

  expect(await screen.findByText('글로 보기')).toBeOnTheScreen();
  expect(tts.ensureReady).not.toHaveBeenCalled();
});

test('예시 대본이어도 상대역 목소리를 바꿨으면 지금처럼 모델 내려받기를 묻는다', async () => {
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(currentNetworkType).mockResolvedValue('cellular');
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 민재: 'M1', 서연: 'F3' }, ['l4']));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }), { begin: false });

  expect(await screen.findByText('상대역 목소리를 내려받을까요?')).toBeOnTheScreen();
  expect(exampleLineUri).not.toHaveBeenCalled();
});

test('고품질 목소리를 쓰는 사람은 예시 대본이어도 고품질 목소리가 먼저다', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  jest.mocked(loadExampleAudio).mockResolvedValue(exampleAudio({ 서연: 'F1' }, ['l4']));
  await startPlay(PARTNER_FIRST, scriptDetail(TWO_ROLE_LINES, { source: 'sample' }));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(jest.mocked(tts.createQueueFor).mock.calls[0]).toEqual(['s1', expect.any(Function)]);
  expect(exampleLineUri).not.toHaveBeenCalled();
});

test('예시가 아닌 대본(서버 404 → null)은 지금처럼 모델로 읽는다', async () => {
  await startPlay(PARTNER_FIRST);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(loadExampleAudio).toHaveBeenCalledWith('s1', { fresh: true });
  expect(tts.ensureReady).toHaveBeenCalled();
  expect(exampleLineUri).not.toHaveBeenCalled();
});

test('「……」뿐인 상대 줄은 목소리 없이 잠깐 쉬었다가 내 차례로 넘어가고, 미리 만들 목록에도 넣지 않는다(SOMA-962)', async () => {
  const detail = scriptDetail([
    ['scene', '1장 카페'],
    ['dialogue', '민재', '오늘 왔구나.'],
    ['dialogue', '서연', '……'],
    ['dialogue', '민재', '괜찮아.'],
  ]);
  await startPlay({ start_line_id: 'l3', end_line_id: 'l4' }, detail);

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(tts.speak).not.toHaveBeenCalled();
  expect(tts.play).not.toHaveBeenCalled();
  expect(speakWithDevice).not.toHaveBeenCalled();
  for (const [items] of queue.prime.mock.calls) {
    expect((items as { text: string }[]).map((i) => i.text)).not.toContain('……');
  }
});

test('「...」뿐인 내 줄은 마이크를 켜지 않고 잠깐 보여 준 뒤 다음 상대 줄로 넘어간다(SOMA-962)', async () => {
  const detail = scriptDetail([
    ['scene', '1장 카페'],
    ['dialogue', '서연', '왜 말이 없어?'],
    ['dialogue', '민재', '...'],
    ['dialogue', '서연', '대답 좀 해.'],
  ]);
  // 자동 넘김 안내를 이미 본 배우 — [시작] 없이 바로 돈다.
  await AsyncStorage.setItem('acttub.reading.autoAdvanceTipHidden', '1');
  await startPlay({ start_line_id: 'l3', end_line_id: 'l4' }, detail, { begin: false });

  expect(await screen.findByText('리딩 완료', {}, { timeout: 3000 })).toBeOnTheScreen();
  expect(mockMic.start).not.toHaveBeenCalled();
  // 다음 상대 줄은 미리 만든 소리로 읽는다. 「...」는 소리를 만들거나 읽지 않는다.
  const taken = queue.take.mock.calls.map(([item]) => (item as { text: string }).text);
  expect(taken).toEqual(['대답 좀 해.']);
  expect(tts.play).toHaveBeenCalledTimes(1);
  expect(speakWithDevice).not.toHaveBeenCalled();
});

// SOMA-951 — 「?」「!」만 있는 줄은 기호를 소리 내 읽지 않는다.
const MARK_BUNDLE_LINES = [
  ['scene', '1장 카페'],
  ['dialogue', '민재', '오늘 왔구나.'],
  ['dialogue', '서연', '?!'],
  ['dialogue', '서연', '정말이야?'],
  ['dialogue', '민재', '괜찮아.'],
] as Parameters<typeof scriptDetail>[0];

test('SOMA-951: 묶인 상대 대사에 기호만 있는 줄이 섞이면 그 줄은 소리를 만들지도 읽지도 않고 나머지 줄만 읽는다', async () => {
  await startPlay({ start_line_id: 'l3', end_line_id: 'l5' }, scriptDetail(MARK_BUNDLE_LINES));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(screen.getByText('?!')).toBeOnTheScreen();
  const taken = queue.take.mock.calls.map(([item]) => (item as { text: string }).text);
  expect(taken).toEqual(['정말이야?']);
  for (const [items] of queue.prime.mock.calls) {
    expect((items as { text: string }[]).map((i) => i.text)).not.toContain('?!');
  }
  expect(tts.speak).not.toHaveBeenCalledWith('?!', expect.anything(), expect.anything());
});

test('SOMA-951: 기기 목소리도 묶인 대사의 기호만 있는 줄은 읽지 않는다', async () => {
  await markUnsupported('noticed');
  await startPlay({ start_line_id: 'l3', end_line_id: 'l5' }, scriptDetail(MARK_BUNDLE_LINES));

  expect(await screen.findByText(ME)).toBeOnTheScreen();
  expect(jest.mocked(speakWithDevice).mock.calls.map(([text]) => text)).toEqual(['정말이야?']);
});

test('SOMA-951: 기기 목소리에서 「!」뿐인 상대 줄은 목소리 없이 잠깐 쉬었다가 내 차례로 넘어간다', async () => {
  await markUnsupported('noticed');
  const detail = scriptDetail([
    ['scene', '1장 카페'],
    ['dialogue', '민재', '오늘 왔구나.'],
    ['dialogue', '서연', '!'],
    ['dialogue', '민재', '괜찮아.'],
  ]);
  await startPlay({ start_line_id: 'l3', end_line_id: 'l4' }, detail);

  expect(await screen.findByText(ME, {}, { timeout: 3000 })).toBeOnTheScreen();
  expect(screen.getByText('!')).toBeOnTheScreen();
  expect(speakWithDevice).not.toHaveBeenCalled();
});

test('자동 넘김(SOMA-954): 마이크 권한이 없어도 시작하고, 내 차례에는 마이크 없이 기본 2초 쉰 뒤 상대 대사로 넘어간다', async () => {
  jest.mocked(requestMicPermission).mockResolvedValue('blocked');
  await startPlay({ advance: 'timed', record: false }, undefined, { begin: false });

  expect(await screen.findByText('속으로 말해 보세요')).toBeOnTheScreen();
  expect(screen.queryByText('마이크 권한이 필요해요')).not.toBeOnTheScreen();
  expect(mockMic.start).not.toHaveBeenCalled();
  // 쉬는 시간을 고르지 않았으면 기본 2초 쉬고 넘어간다.
  await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '응, 늦어서 미안해.' })), { timeout: 4000 });
  expect(mockMic.start).not.toHaveBeenCalled();
});

test('전체 듣기·자동 넘김 회차는 녹음·음성 인식 권한을 묻지 않는다(11/1 폰에서 권한 창이 세 번 떴다)', async () => {
  await startPlay({ advance: 'timed', record: false }, undefined, { begin: false });
  expect(await screen.findByText('속으로 말해 보세요')).toBeOnTheScreen();
  expect(requestMicPermission).not.toHaveBeenCalled();
  expect(detectSttPolicy).not.toHaveBeenCalled();
});

test('전체 듣기(1.1.1): 내 배역이 없는 회차는 마이크 없이 첫 대사부터 앱이 읽는다', async () => {
  jest.mocked(requestMicPermission).mockResolvedValue('blocked');
  await startPlay({ my_character_ids: [], my_character_names: [], advance: 'manual', record: false }, undefined, { begin: false });

  await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '오늘 왔구나.' })));
  expect(screen.queryByText('마이크 권한이 필요해요')).not.toBeOnTheScreen();
  expect(mockMic.start).not.toHaveBeenCalled();
});

// ── 긴 대사는 지금 읽는 문장만 크게(SOMA-1298, pen soma-121/1045 B안) ───────────────────────────
const LONG_LINE = '너 그거 알아? 나 그날 너 기다리느라 세 시간이나 거기 서 있었어. 비가 오는데 우산도 없이.';
const LONG_SCRIPT = scriptDetail([
  ['dialogue', '민재', LONG_LINE],
  ['dialogue', '서연', '응.'],
]);

/** 대사 영역(스크롤 칸)·카드 머리·잰 대사 높이를 알린다. 잰 칸은 화면 읽기에서 숨겨 둔 복사본이다. */
async function layoutOf(testID: string, height: number) {
  await fireEvent(screen.getByTestId(testID, { includeHiddenElements: true }), 'layout', {
    nativeEvent: { layout: { x: 0, y: 0, width: 320, height } },
  });
}

async function startLongLine(stt: boolean) {
  if (stt) jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay({ start_line_id: 'l1', end_line_id: 'l2', current_line_id: 'l1' }, LONG_SCRIPT);
  expect(await screen.findByText(ME)).toBeOnTheScreen();
}

test('SOMA-1298: 카드가 대사 영역의 60%를 넘으면 지금 문장만 크게, 뒤 문장은 작게 보이고 카드 높이는 영역의 60%로 묶인다', async () => {
  await startLongLine(true);
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);

  expect(screen.queryByText(LONG_LINE)).not.toBeOnTheScreen();
  expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 20, lineHeight: 28, fontWeight: '700' });
  expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 14 });
  expect(screen.getByTestId('reading-line-card')).toHaveStyle({ height: 300 });
  expect(screen.getByText('읽는 문장을 따라 카드 안이 내려가요')).toBeOnTheScreen();
});

test('SOMA-1298: 받아쓴 말이 지금 문장을 다 읽으면 다음 문장으로 저절로 옮기고, 앞 문장은 작게 남는다', async () => {
  await startLongLine(true);
  await waitFor(() => expect(recognizer).not.toBeNull());
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);

  await act(async () => recognizer!.onInterim!('너 그거 알아'));
  await waitFor(() => expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 20, fontWeight: '700' }));
  expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 14 });
  expect(screen.getByTestId('reading-line-card')).toHaveStyle({ height: 300 });
});

test('SOMA-1298: 카드가 60%를 넘지 않으면 대사를 통째로 그대로 보인다', async () => {
  await startLongLine(true);
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 200);

  expect(screen.getByText(LONG_LINE)).toHaveStyle({ fontSize: 20 });
  expect(screen.queryByText('읽는 문장을 따라 카드 안이 내려가요')).not.toBeOnTheScreen();
});

test('SOMA-1298: 받아쓰기가 없어 읽는 위치를 모르면 첫 문장에 두고, 카드를 누르면 다음 문장으로 간다', async () => {
  await startLongLine(false);
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);

  expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 20 });
  expect(screen.getByText('카드를 누르면 다음 문장을 봐요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByTestId('reading-long-window'));
  expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 20, fontWeight: '700' });
});

test('SOMA-1298: 독백도 지금 문장은 크게(20/28 굵게), 나머지는 작게(14) 보인다', async () => {
  await startMonologue();

  expect(screen.getByText('그래서 더 말하기 싫었어.')).toHaveStyle({ fontSize: 20, lineHeight: 28, fontWeight: '700' });
  expect(screen.getByText('네가 그걸 아니까.')).toHaveStyle({ fontSize: 14 });
});

test('SOMA-1298: 독백 말풍선이 대사 영역의 60%를 넘으면 카드 높이를 묶고, 읽는 문장을 따라 카드 안이 옮겨 간다', async () => {
  await startMonologue();
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-mono-measure', 400);

  expect(screen.getByTestId('reading-mono-card')).toHaveStyle({ height: 300 });
  expect(screen.getByText('읽는 문장을 따라 카드 안이 내려가요')).toBeOnTheScreen();
  expect(screen.getByText('그래서 더 말하기 싫었어.')).toHaveStyle({ fontSize: 20, fontWeight: '700' });

  await act(async () => (recognizer as MonoListener).onInterim!('그래서 더 말하기 싫었어 네가 그걸 아니까'));
  await waitFor(() => expect(screen.getByText('3 / 4문장 · 01:05')).toBeOnTheScreen(), { timeout: 2000 });
  // 창은 지금 문장 바로 앞 한 문장부터 — 첫 문장은 창 밖이다.
  expect(screen.queryByText('그래서 더 말하기 싫었어.')).not.toBeOnTheScreen();
  expect(screen.getByText('네가 그걸 아니까.')).toHaveStyle({ fontSize: 14 });
  expect(screen.getByText('나도 내가 얼마나 준비했는지 알아.')).toHaveStyle({ fontSize: 20, fontWeight: '700' });
  expect(screen.getByTestId('reading-mono-card')).toHaveStyle({ height: 300 });
});

test('SOMA-1298: 일시정지 뒤 이어서 하면 줄을 처음부터 다시 하니 긴 대사도 첫 문장부터 크게 보인다', async () => {
  await startLongLine(true);
  await waitFor(() => expect(recognizer).not.toBeNull());
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);
  await act(async () => recognizer!.onInterim!('너 그거 알아'));
  await waitFor(() => expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 14 }));

  await fireEvent.press(screen.getByText('일시정지'));
  await afterControlsSwap();
  await fireEvent.press(screen.getByText('이어서'));
  expect(await screen.findByText('듣는 중')).toBeOnTheScreen();

  await waitFor(() => expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 20, fontWeight: '700' }));
  expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 14 });
});

test('SOMA-1298: 뒤 문장까지 읽은 긴 대사로 [이전]으로 돌아오면 첫 문장부터 다시 크게 보인다', async () => {
  jest.mocked(tts.play).mockImplementation(() => new Promise<void>(() => undefined));
  await startLongLine(true);
  await waitFor(() => expect(recognizer).not.toBeNull());
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);
  await act(async () => recognizer!.onInterim!('너 그거 알아'));
  await waitFor(() => expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 14 }));

  await fireEvent.press(screen.getByText('다음'));
  await waitFor(() => expect(tts.play).toHaveBeenCalled());
  await fireEvent.press(screen.getByLabelText('이전 대사'));
  expect(await screen.findByText(ME)).toBeOnTheScreen();

  await waitFor(() => expect(screen.getByText('너 그거 알아?')).toHaveStyle({ fontSize: 20, fontWeight: '700' }));
  expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 14 });
});

// ── 카드보다 긴 한 문장은 밀어서 끝까지(SOMA-1411) ───────────────────────────────────────────
const SWIPE_HINT = '밀어서 끝까지 볼 수 있어요';
const FOLLOW_HINT = '읽는 문장을 따라 카드 안이 내려가요';
const TAP_HINT = '카드를 누르면 다음 문장을 봐요';
const NO_MARK = '그날 네가 아무 말도 안 하고 문을 닫고 나갔을 때 나는 한참 동안 그 자리에 서서 신발장 앞에 그대로 놓인 네 우산을 보면서 비가 오는데 하는 생각만 자꾸 했어';

/** 긴 대사 창(보이는 칸)의 높이를 200으로, 지금 문장의 자리(위에서 y, 높이 height)를 알린다. 아래 32는 흐림이 덮는다. */
async function layoutLongWindow(now: { y: number; height: number }) {
  await layoutOf('reading-long-scroll', 200);
  await layoutNow(now);
}
async function layoutNow({ y, height }: { y: number; height: number }) {
  await fireEvent(screen.getByTestId('reading-long-now'), 'layout', { nativeEvent: { layout: { x: 0, y, width: 320, height } } });
}
/** 긴 대사 창을 처음으로 되돌린 횟수 — 바깥 대사 목록의 스크롤은 세지 않는다. */
const longScrolls = () => {
  const { mock } = (ScrollView.prototype as unknown as { scrollTo: jest.Mock }).scrollTo;
  return mock.calls.filter((_, i) => (mock.contexts[i] as { props: { testID?: string } }).props.testID === 'reading-long-scroll').map(([to]) => to);
};
async function startLong(script: ReturnType<typeof scriptDetail>, stt = true) {
  if (stt) jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay({ start_line_id: 'l1', end_line_id: 'l2', current_line_id: 'l1' }, script);
  expect(await screen.findByText(ME)).toBeOnTheScreen();
  await layoutOf('reading-flow', 500);
  await layoutOf('reading-card-head', 20);
  await layoutOf('reading-line-measure', 400);
}

describe('카드보다 긴 한 문장은 밀어서 끝까지 본다(SOMA-1411)', () => {
  const ONE = scriptDetail([['dialogue', '민재', NO_MARK], ['dialogue', '서연', '응.']]);

  test('창에 넘치는 한 문장은 창 안을 밀 수 있고 안내가 바뀐다. 카드 높이와 글자 크기는 그대로다', async () => {
    await startLong(ONE);
    await layoutLongWindow({ y: 0, height: 360 });

    const scroll = screen.getByTestId('reading-long-scroll');
    expect(scroll.props.scrollEnabled).toBe(true);
    // Android 는 이 값이 없으면 바깥 대사 목록이 손짓을 가져간다.
    expect(scroll.props.nestedScrollEnabled).toBe(true);
    expect(screen.getByText(SWIPE_HINT)).toBeOnTheScreen();
    expect(screen.queryByText(FOLLOW_HINT)).not.toBeOnTheScreen();
    expect(screen.getByTestId('reading-line-card')).toHaveStyle({ height: 300 });
    expect(screen.getByText(NO_MARK)).toHaveStyle({ fontSize: 20, lineHeight: 28 });
    // 끝까지 밀었을 때 마지막 줄이 흐림(32) 위로 올라온다.
    expect(screen.getByTestId('reading-long-window')).toHaveStyle({ paddingBottom: 32 });
    // 다음 문장이 없어 눌러도 달라지지 않으니 화면 읽기에도 「누르면」이라고 하지 않는다.
    expect(screen.getByTestId('reading-long-window').props.accessibilityHint).toBe(SWIPE_HINT);
  });

  test('문장이 창에 다 보이면 창 안은 밀리지 않고(바깥 목록이 밀린다) 안내도 그대로다', async () => {
    await startLong(LONG_SCRIPT);
    await layoutLongWindow({ y: 0, height: 56 });

    expect(screen.getByTestId('reading-long-scroll').props.scrollEnabled).toBe(false);
    expect(screen.getByText(FOLLOW_HINT)).toBeOnTheScreen();
    expect(screen.queryByText(SWIPE_HINT)).not.toBeOnTheScreen();
    expect(screen.getByTestId('reading-long-window').props.accessibilityHint).toBe(TAP_HINT);
  });

  test('마지막 줄이 아래 흐림에 가리면 넘친 것으로 본다', async () => {
    await startLong(ONE);
    await layoutLongWindow({ y: 0, height: 168 });
    expect(screen.queryByText(SWIPE_HINT)).not.toBeOnTheScreen();
    await layoutNow({ y: 0, height: 169 });
    expect(screen.getByText(SWIPE_HINT)).toBeOnTheScreen();
  });

  test('재기 전에는 안내를 보이지 않고, 문장이 바뀌어도 새로 잴 때까지 앞 안내를 지켜 깜빡이지 않는다', async () => {
    await startLong(LONG_SCRIPT, false);
    expect(screen.getByText(TAP_HINT)).not.toBeVisible();
    await layoutLongWindow({ y: 0, height: 360 });
    expect(screen.getByText(SWIPE_HINT)).toBeVisible();

    await fireEvent.press(screen.getByTestId('reading-long-window'));
    expect(screen.getByText(SWIPE_HINT)).toBeOnTheScreen();
    await layoutNow({ y: 48, height: 56 });
    expect(screen.getByText(TAP_HINT)).toBeOnTheScreen();
  });

  test('다음 문장으로 넘어가면 창을 처음으로 되돌린다', async () => {
    await startLong(LONG_SCRIPT, false);
    await layoutLongWindow({ y: 0, height: 360 });
    const before = longScrolls().length;

    await fireEvent.press(screen.getByTestId('reading-long-window'));

    expect(screen.getByText('나 그날 너 기다리느라 세 시간이나 거기 서 있었어.')).toHaveStyle({ fontSize: 20 });
    expect(longScrolls().slice(before)).toEqual([{ y: 0, animated: false }]);
  });

  test('일시정지 뒤 이어서 하면 줄을 처음부터 다시 하니 창도 처음으로 되돌린다', async () => {
    await startLong(ONE);
    await layoutLongWindow({ y: 0, height: 360 });
    await fireEvent.press(screen.getByText('일시정지'));
    await afterControlsSwap();
    const before = longScrolls().length;

    await fireEvent.press(screen.getByText('이어서'));
    expect(await screen.findByText('듣는 중')).toBeOnTheScreen();

    expect(longScrolls().slice(before)).toEqual([{ y: 0, animated: false }]);
  });

  test('받아쓴 말이 늘어도 같은 문장이면 민 위치를 건드리지 않는다', async () => {
    await startLong(ONE);
    await waitFor(() => expect(recognizer).not.toBeNull());
    await layoutLongWindow({ y: 0, height: 360 });
    const before = longScrolls().length;

    await act(async () => recognizer!.onInterim!('그날 네가 아무 말도'));
    await act(async () => recognizer!.onInterim!('그날 네가 아무 말도 안 하고 문을 닫고'));

    expect(longScrolls()).toHaveLength(before);
  });

  test('민 채로 같은 문장이 짧아져(가리기 등) 창에 다 보이면 처음으로 되돌린다 — 밀린 채 잠기지 않는다', async () => {
    await startLong(ONE);
    await layoutLongWindow({ y: 0, height: 360 });
    const before = longScrolls().length;

    await layoutNow({ y: 0, height: 50 });

    expect(screen.getByTestId('reading-long-scroll').props.scrollEnabled).toBe(false);
    expect(longScrolls().slice(before)).toEqual([{ y: 0, animated: false }]);
  });

  test('독백도 넘치는 문장은 밀어서 보고, 다음 문장으로 가면 처음으로 돌아간다', async () => {
    await startMonologue();
    await layoutOf('reading-flow', 500);
    await layoutOf('reading-card-head', 20);
    await layoutOf('reading-mono-measure', 400);
    await layoutLongWindow({ y: 0, height: 360 });

    expect(screen.getByTestId('reading-long-scroll').props.scrollEnabled).toBe(true);
    expect(screen.getByText(SWIPE_HINT)).toBeOnTheScreen();
    expect(screen.getByTestId('reading-mono-card')).toHaveStyle({ height: 300 });
    const before = longScrolls().length;

    await fireEvent.press(screen.getByTestId('reading-long-window'));
    await waitFor(() => expect(screen.getByText('네가 그걸 아니까.')).toHaveStyle({ fontSize: 20 }));
    expect(longScrolls().slice(before)).toEqual([{ y: 0, animated: false }]);
    await layoutNow({ y: 28, height: 28 });
    expect(screen.getByTestId('reading-long-scroll').props.scrollEnabled).toBe(false);
  });
});

describe('긴 대사 카드는 누를 때만 다음 문장으로 간다(SOMA-1414)', () => {
  /** 손가락이 카드를 누르고 dys 만큼 차례로 움직였다가 마지막 자리에서 떨어진다. 바깥 목록이 손짓을 가져가지 않은 경우다. */
  async function touchCard(...dys: number[]) {
    const card = screen.getByTestId('reading-long-window');
    // 카드는 화면 300~900 자리다 — 손가락이 카드 밖으로 나가면 어차피 누르기가 아니다.
    const target = { measure: (done: (...box: number[]) => void) => done(0, 0, 320, 600, 20, 300) };
    const at = (pageY: number) => ({ persist: () => undefined, currentTarget: target, target, nativeEvent: { pageX: 100, pageY, touches: [], changedTouches: [] } });
    await fireEvent(card, 'touchStart', at(600));
    await fireEvent(card, 'responderGrant', at(600));
    for (const dy of dys) {
      await fireEvent(card, 'touchMove', at(600 + dy));
      await fireEvent(card, 'responderMove', at(600 + dy));
    }
    await fireEvent(card, 'responderRelease', at(600 + dys[dys.length - 1]));
  }
  async function startMonoWindow() {
    await startMonologue();
    await layoutOf('reading-flow', 500);
    await layoutOf('reading-card-head', 20);
    await layoutOf('reading-mono-measure', 400);
    await layoutLongWindow({ y: 0, height: 28 });
  }
  const FIRST = '그래서 더 말하기 싫었어.';
  const SECOND = '네가 그걸 아니까.';

  test.each([['위로', -200], ['아래로', 200]])('독백 카드를 %s 밀면 그 문장에 그대로 있다', async (_way, dy) => {
    await startMonoWindow();
    await touchCard(dy);
    expect(screen.getByText(FIRST)).toHaveStyle({ fontSize: 20 });
    expect(screen.getByText(SECOND)).toHaveStyle({ fontSize: 14 });
  });

  test.each([
    ['밀었다가 제자리로 돌아와 떼도', [-200, 3]],
    ['카드 밖까지 나갔다가 돌아와 떼도', [-450, -100, -98]],
  ])('%s 그 문장에 그대로 있다', async (_way, dys) => {
    await startMonoWindow();
    await touchCard(...dys);
    expect(screen.getByText(FIRST)).toHaveStyle({ fontSize: 20 });
  });

  test('밀고 난 뒤 다시 제자리에서 누르면 다음 문장으로 간다', async () => {
    await startMonoWindow();
    await touchCard(-200);
    await touchCard(0);
    await waitFor(() => expect(screen.getByText(SECOND)).toHaveStyle({ fontSize: 20 }));
  });

  test('손가락이 조금 흔들린 누르기는 다음 문장으로 간다', async () => {
    await startMonoWindow();
    await touchCard(6);
    await waitFor(() => expect(screen.getByText(SECOND)).toHaveStyle({ fontSize: 20 }));
  });

  test('밀고 난 뒤에도 화면 읽기 기능으로 누르면(좌표가 없다) 다음 문장으로 간다', async () => {
    await startMonoWindow();
    await touchCard(-200);
    const card = screen.getByTestId('reading-long-window');
    await fireEvent(card, 'click', { currentTarget: card, target: card, nativeEvent: {}, stopPropagation: () => undefined });
    await waitFor(() => expect(screen.getByText(SECOND)).toHaveStyle({ fontSize: 20 }));
  });
});

describe('「내 대사 AI로」(SOMA-1249)', () => {
  test('대사 카드 안은 상자로 한 번 더 감싸지 않는다 — 간격(gap)·긴 대사 창(flex)·재는 칸 여백이 카드에 바로 걸린다', async () => {
    await startLongLine(true);
    await layoutOf('reading-flow', 500);
    await layoutOf('reading-card-head', 20);
    await layoutOf('reading-line-measure', 400);

    const card = screen.getByTestId('reading-line-card');
    // 카드를 바꿀 때의 깜빡임(opacity)도 카드 자신이 갖는다.
    expect(card).toHaveStyle({ height: 300, gap: 10, opacity: 1 });
    for (const id of ['reading-card-head', 'reading-long-frame', 'reading-line-measure']) {
      expect(screen.getByTestId(id, { includeHiddenElements: true }).parent).toBe(card);
    }
  });

  test('읽는 도중 켜면 지금 내 대사부터 AI가 읽고, 켠 동안은 마이크를 다시 열지 않는다', async () => {
    await startPlay();
    expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
    expect(mockMic.start).toHaveBeenCalledTimes(1);

    await fireEvent.press(screen.getByRole('checkbox', { name: '내 대사 AI로' }));

    expect(logEvent).toHaveBeenCalledWith('reading_ai_mine_toggled', { on: true, at: 'mine', reading_session_id: 'r1' });
    // 내 차례를 닫는 정리가 인식기·마이크를 멈춘다.
    expect(mockStt.abort).toHaveBeenCalled();
    await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '오늘 왔구나.' })));
    await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '괜찮아.' })));
    expect(await screen.findByText('리딩 완료')).toBeOnTheScreen();
    expect(mockMic.start).toHaveBeenCalledTimes(1);
    expect(enqueueLineRecording).not.toHaveBeenCalled();
  });

  describe('지문 읽어 주기(SOMA-1117)와 함께', () => {
    const WITH_DIRECTIONS = scriptDetail([
      ['dialogue', '민재', '오늘 왔구나.'],
      ['direction', '서연이 자리에 앉는다.'],
      ['dialogue', '서연', '응, 늦어서 미안해.'],
      ['direction', '민재가 웃는다.'],
      ['dialogue', '민재', '괜찮아.'],
    ]);
    /** 소리마다 시작과 끝을 적는다 — 순서가 바뀌거나 겹치면 [시작, 끝] 짝이 어긋난다. */
    let sounds: string[] = [];
    const sound = async (text: string) => {
      sounds.push(`▶ ${text}`);
      await new Promise((resolve) => setTimeout(resolve, 300));
      sounds.push(`■ ${text}`);
    };
    const inOrder = (...texts: string[]) => texts.flatMap((text) => [`▶ ${text}`, `■ ${text}`]);

    beforeEach(async () => {
      sounds = [];
      mockBeatMs.value = 60_000;
      await AsyncStorage.setItem('acttub.reading.listenPrefs', JSON.stringify({ advanceMode: 'voice', rate: 1, pauseSec: 2, directionVoice: true }));
      jest.mocked(speakWithDevice).mockImplementation((text) => sound(text));
      queue.take.mockImplementation(async ({ text }: { text: string }) => text);
      jest.mocked(tts.play).mockImplementation((uri) => sound(uri));
    });
    afterEach(() => {
      mockBeatMs.value = 0;
    });

    test('내 대사·지문·상대 대사를 대본 순서대로 하나씩 읽고, 마이크를 다시 열지 않는다', async () => {
      await startPlay({ start_line_id: 'l1', end_line_id: 'l5' }, WITH_DIRECTIONS);
      expect(await screen.findByText('듣는 중')).toBeOnTheScreen();
      await fireEvent.press(screen.getByRole('checkbox', { name: '내 대사 AI로' }));

      expect(await screen.findByText('리딩 완료', {}, { timeout: 8000 })).toBeOnTheScreen();
      expect(sounds).toEqual(inOrder('오늘 왔구나.', '서연이 자리에 앉는다.', '응, 늦어서 미안해.', '민재가 웃는다.', '괜찮아.'));
      expect(mockMic.start).toHaveBeenCalledTimes(1);
    });

    test('내 대사 앞 지문을 읽는 중에 켜면 지문을 끊지 않고 마저 읽은 뒤 내 대사를 읽는다', async () => {
      await startPlay({ start_line_id: 'l3', end_line_id: 'l5' }, WITH_DIRECTIONS);
      await waitFor(() => expect(sounds).toContain('▶ 민재가 웃는다.'), { timeout: 4000 });
      await fireEvent.press(screen.getByRole('checkbox', { name: '내 대사 AI로' }));

      expect(await screen.findByText('리딩 완료', {}, { timeout: 4000 })).toBeOnTheScreen();
      expect(sounds).toEqual(inOrder('서연이 자리에 앉는다.', '응, 늦어서 미안해.', '민재가 웃는다.', '괜찮아.'));
      expect(mockMic.start).not.toHaveBeenCalled();
    });
  });

  test('끄면 지금 AI가 읽는 줄은 마저 읽고, 다음 내 대사부터 다시 마이크로 듣는다', async () => {
    let finishLine: () => void = () => undefined;
    jest.mocked(tts.play).mockImplementationOnce(() => new Promise<void>((r) => (finishLine = r)));
    await startPlay();
    expect(await screen.findByText('듣는 중')).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('checkbox', { name: '내 대사 AI로' }));
    await waitFor(() => expect(queue.take).toHaveBeenCalledWith(expect.objectContaining({ text: '오늘 왔구나.' })));
    expect(screen.getByText('민재 · AI가 읽는 중')).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('checkbox', { name: '내 대사 AI로' }));
    expect(logEvent).toHaveBeenCalledWith('reading_ai_mine_toggled', { on: false, at: 'partner', reading_session_id: 'r1' });
    // 지금 줄은 끊지 않는다 — 다 읽은 뒤 넘어간다.
    expect(screen.getByText('민재 · AI가 읽는 중')).toBeOnTheScreen();
    await act(async () => finishLine());

    await waitFor(() => expect(screen.getByText('괜찮아.')).toBeOnTheScreen());
    expect(await screen.findByText(ME)).toBeOnTheScreen();
    await waitFor(() => expect(mockMic.start).toHaveBeenCalledTimes(2));
    expect(queue.take).not.toHaveBeenCalledWith(expect.objectContaining({ text: '괜찮아.' }));
  });
});

// ── 화면을 옮겨도 그대로여야 하는 것 ─────────────────────────────────────────────
/** 바깥 대사 목록을 옮긴 자리들. */
const flowScrolls = () => {
  const { mock } = (ScrollView.prototype as unknown as { scrollTo: jest.Mock }).scrollTo;
  return mock.calls.filter((_, i) => (mock.contexts[i] as { props: { testID?: string } }).props.testID === 'reading-flow').map(([to]) => to);
};
const layoutAt = (y: number, height = 100) => ({ nativeEvent: { layout: { x: 0, y, width: 320, height } } });

test('받아쓴 글이 늘어 내용이 길어져도 맨 아래로 끌지 않고 지금 대사 카드 위쪽에 맞춘다(SOMA-913)', async () => {
  await startPlay();
  await screen.findByText('듣는 중');
  await fireEvent(screen.getByTestId('reading-line-card'), 'layout', layoutAt(300));
  await fireEvent(screen.getByTestId('reading-flow'), 'contentSizeChange', 320, 900);
  expect(flowScrolls().at(-1)).toEqual({ y: 288, animated: true });
  // 아래 안내가 생겨 칸이 낮아져도 같은 자리에 맞춘다.
  await fireEvent(screen.getByTestId('reading-flow'), 'layout', layoutAt(0, 400));
  expect(flowScrolls().at(-1)).toEqual({ y: 288, animated: false });
});

test('독백은 읽는 문장을 늘 같은 높이에 두고, 내용이 길어진다고 옮기지 않는다(SOMA-934)', async () => {
  await startMonologue();
  await fireEvent(screen.getByTestId('reading-mono-card'), 'layout', layoutAt(200));
  await fireEvent(screen.getByText('그래서 더 말하기 싫었어.'), 'layout', layoutAt(30));
  await fireEvent(screen.getByText('네가 그걸 아니까.'), 'layout', layoutAt(90));
  expect(flowScrolls().at(-1)).toEqual({ y: 200 + 30 - 160, animated: true });
  const before = flowScrolls().length;
  await fireEvent(screen.getByTestId('reading-flow'), 'contentSizeChange', 320, 900);
  expect(flowScrolls()).toHaveLength(before);

  await act(async () => recognizer!.onInterim!('그래서 더 말하기 싫었어'));
  await waitFor(() => expect(flowScrolls().at(-1)).toEqual({ y: 200 + 90 - 160, animated: true }), { timeout: 2000 });
});

test('독백의 지나간 말풍선은 흐리게 남고, 「방금 말한 것」은 대사 목록 밖에 두 줄까지만 보인다(SOMA-934)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const twelve = scriptDetail(Array.from({ length: 12 }, (_, i) => ['dialogue', '민지', `독백 ${i + 1}번 줄이야.`] as ['dialogue', string, string]));
  await startPlay({ start_line_id: 'l1', end_line_id: 'l12', my_character_ids: ['c1'], my_character_names: ['민지'], chunk_lines: 4 }, twelve);
  await waitFor(() => expect(recognizer).not.toBeNull());
  // 말풍선에 담는 줄 수는 회차가 정한다(SOMA-938).
  expect(screen.getByText('독백 4번 줄이야.')).toBeOnTheScreen();
  expect(screen.queryByText('독백 5번 줄이야.')).not.toBeOnTheScreen();

  await act(async () => recognizer!.onInterim!('음 잠깐만'));
  const said = screen.getByText('음 잠깐만');
  expect(said.props.numberOfLines).toBe(2);
  expect(said.props.ellipsizeMode).toBe('head');
  expect(within(screen.getByTestId('reading-flow')).queryByText('음 잠깐만')).toBeNull();

  await fireEvent.press(screen.getByText('다음 대사'));
  expect(await screen.findByText('독백 5번 줄이야.')).toBeOnTheScreen();
  const dimmed = (text: string) => {
    for (let at = screen.getByText(text).parent; at; at = at.parent) if (at.props.style && JSON.stringify(at.props.style).includes('"opacity":0.55')) return true;
    return false;
  };
  expect(dimmed('독백 1번 줄이야.')).toBe(true);
  expect(dimmed('독백 5번 줄이야.')).toBe(false);
});

test('회차의 chunk_lines 로 같은 배역이 이어 말하는 줄을 묶는다(SOMA-938)', async () => {
  const lines = [
    ...Array.from({ length: 5 }, (_, i) => ['dialogue', '민재', `민재 ${i + 1}번 줄.`] as ['dialogue', string, string]),
    ['dialogue', '서연', '서연 대답.'] as ['dialogue', string, string],
  ];
  await startPlay({ start_line_id: 'l1', end_line_id: 'l6', chunk_lines: 3 }, scriptDetail(lines));
  expect(await screen.findByText('민재 3번 줄.')).toBeOnTheScreen();
  expect(screen.queryByText('민재 4번 줄.')).not.toBeOnTheScreen();
});

test('내 줄은 그 줄의 말로 받아쓰고, 상대 줄은 말이 바뀌는 조각마다 그 말로 읽는다(SOMA-751)', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  const detail = scriptDetail([
    ['dialogue', '민재', '3anni ana?'],
    ['dialogue', '서연', '고맙습니다. shukran.'],
  ]);
  Object.assign(detail.lines[0], { lang: 'ar', speech: 'عني أنا؟' });
  Object.assign(detail.lines[1], { lang: 'ar', speech: '\u27E6ko\u27E7고맙습니다. \u27E6ar\u27E7شكراً.' });
  await startPlay({ start_line_id: 'l1', end_line_id: 'l2' }, detail);
  await waitFor(() => expect(mockStt.start).toHaveBeenCalledWith(expect.anything(), { persist: true, locale: 'ar-SA' }));

  await speechEnds(() => recognizer);
  await waitFor(() =>
    expect(queue.take.mock.calls.map(([part]) => part)).toEqual([
      { text: '고맙습니다.', preset: 'F1', lang: 'ko', lineId: 'l2', part: 0 },
      { text: 'شكراً.', preset: 'F1', lang: 'ar', lineId: 'l2', part: 1 },
    ]),
  );
});

test('자동 넘김 판정 기록에는 받아쓴 글도 대사도 넣지 않는다(SOMA-1037)', async () => {
  const listener = await openSttTurn();
  await act(async () => listener.onInterim!('오늘 왔'));
  await act(async () => listener.onEvent('speech_end'));
  await act(async () => listener.onInterim!('오늘 왔구나'));
  await waitFor(() => expect(jest.mocked(logAdvance).mock.calls.map(([stage]) => stage)).toContain('advance_late'), { timeout: 4000 });
  expect(JSON.stringify(jest.mocked(logAdvance).mock.calls)).not.toMatch(/오늘|왔/);
});

test('펼친 줄을 접은 뒤 기다리는 침묵은 서버가 정한 길이다', async () => {
  setAppConfig(parseAppConfig({ reading: { silence_ms: 5000 } }));
  await startPlay();
  await screen.findByText('듣는 중');
  const listener = mic!;
  await fireEvent.press(screen.getByLabelText('대사 보기'));
  await act(async () => listener.onEvent('speech_end'));
  await withFakeTimers(async () => {
    await fireEvent.press(screen.getByText('모든 대사 보기'));
    await tick(4900);
    expect(screen.getByText(ME)).toBeOnTheScreen();
    await tick(200);
  });
  expect(await screen.findByText('서연')).toBeOnTheScreen();
});

test('목소리를 받는 동안의 막대는 화면 읽기에도 몇 퍼센트인지 알린다', async () => {
  let report: (p: Parameters<NonNullable<Parameters<typeof tts.ensureReady>[0]>>[0]) => void = () => undefined;
  jest.mocked(missingModelBytes).mockReturnValue(400 * 1024 * 1024);
  jest.mocked(tts.ensureReady).mockImplementation((onProgress) => {
    report = onProgress!;
    return new Promise<void>(() => undefined);
  });
  await startPlay(PARTNER_FIRST, undefined, { begin: false });
  await waitFor(() => expect(tts.ensureReady).toHaveBeenCalled());
  await act(async () => report({ phase: 'load', done: 1, total: 4 }));
  const bar = screen.container.queryAll((node) => node.props.accessibilityRole === 'progressbar');
  expect(bar.map((node) => node.props.accessibilityValue)).toEqual([{ min: 0, max: 100, now: 20 }]);
});

test('읽은 시간은 멈춘 동안을 빼고 저장한다', async () => {
  const server = await startPlay({ elapsed_seconds: 65 }, undefined, { begin: false });
  await screen.findByText('시작');
  await withFakeTimers(async () => {
    await tick(10_000);
    await fireEvent.press(screen.getByText('시작'));
    await tick(20_000);
    await fireEvent.press(screen.getByText('일시정지'));
    await tick(30_000);
    await fireEvent.press(screen.getByText('이어서'));
    await tick(5_000);
    await fireEvent.press(screen.getByText('일시정지'));
    await tick(1_000);
  });
  const saved = server.saveProgress.mock.calls.map(([, body]) => body.elapsed_seconds);
  expect(saved[0]).toBe(85);
  expect(saved.at(-1)).toBe(90);
});

test('시간이 흐르고 받아쓴 글이 와도 화면 전체를 다시 그리지 않는다', async () => {
  const drawn = jest.spyOn(turnChipModule, 'turnChip');
  const listener = await openSttTurn();
  await withFakeTimers(async () => {
    await act(async () => listener.onInterim!('늦'));
    drawn.mockClear();
    await act(async () => listener.onInterim!('늦어서'));
    expect(screen.getByText('늦어서')).toBeOnTheScreen();
    await tick(1_000);
  });
  expect(drawn).not.toHaveBeenCalled();
  drawn.mockRestore();
});

test('위의 읽은 시간은 1초마다 흐른다', async () => {
  jest.mocked(detectSttPolicy).mockResolvedValue({ kind: 'stt' });
  mockMic.stop.mockResolvedValue(null);
  await startPlay({ start_line_id: 'l1', end_line_id: 'l4', my_character_ids: ['c1'], my_character_names: ['민지'], elapsed_seconds: 65 }, MONO, { begin: false });
  await screen.findByText('시작');
  await withFakeTimers(async () => {
    await fireEvent.press(screen.getByText('시작'));
    await tick(3_000);
    expect(screen.getByText('1 / 4문장 · 01:08')).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('일시정지'));
    await tick(3_000);
    expect(screen.getByText('1 / 4문장 · 01:08')).toBeOnTheScreen();
  });
});
