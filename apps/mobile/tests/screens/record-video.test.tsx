import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import * as ImagePicker from 'expo-image-picker';
import { ExpoSpeechRecognitionModule } from 'expo-speech-recognition';
import { AppState, Linking, Platform } from 'react-native';

import RecordVideoScreen from '@/app/record-video';
import { trackTemporaryDeviceFile } from '@/lib/account-files';
import { logEvent } from '@/lib/analytics';
import { getAppConfig, setAppConfig } from '@/lib/app-config';
import { api } from '@/lib/api';
import { saveRecordingToLibrary } from '@/lib/library/library-runner';
import { VIDEO_MAX_MS } from '@/lib/library/video-checks';
import { takePickedVideo } from '@/lib/practice/picked-video';
import { setRecordScript, takeRecordScript } from '@/lib/practice/record-script';
import { peekRecordedVideo, takeRecordedVideo } from '@/lib/recorded-video';

type Perm = { granted: boolean; canAskAgain: boolean } | null;

const GRANTED = { granted: true, canAskAgain: true };
const DENIED = { granted: false, canAskAgain: true };
const BLOCKED = { granted: false, canAskAgain: false };

const mockRouter = { push: jest.fn(), replace: jest.fn(), back: jest.fn() };
let mockParams: Record<string, string> = {};
let mockCameraReadySignal = true;
let mockUser: { id: string } | null = { id: 'u1' };
let mockCamPerm: Perm = GRANTED;
let mockMicPerm: Perm = GRANTED;
const mockRequestCam = jest.fn();
const mockRequestMic = jest.fn();
const mockCamera = { recordAsync: jest.fn(), stopRecording: jest.fn() };

jest.mock('expo-camera', () => {
  const { forwardRef, useEffect, useImperativeHandle, useState } = require('react');
  const { Text } = require('react-native');
  // 실제 훅처럼 요청 결과로 권한 상태가 바뀐다.
  const permissionHook = (initial: () => unknown, request: () => Promise<unknown>) => () => {
    const [perm, setPerm] = useState(initial);
    const ask = async () => {
      const next = await request();
      setPerm(next);
      return next;
    };
    const read = async () => {
      const next = initial();
      setPerm(next);
      return next;
    };
    return [perm, ask, read];
  };
  const CameraView = forwardRef(({ facing, onCameraReady, videoQuality, videoBitrate }: { facing: string; onCameraReady?: () => void; videoQuality?: string; videoBitrate?: number }, ref: unknown) => {
    useImperativeHandle(ref, () => mockCamera);
    // 실제 카메라처럼 세션이 준비되면 알린다. mockCameraReadySignal 이 false 면 알리지 않는다(iOS 준비 전 셔터 시험).
    useEffect(() => {
      if (mockCameraReadySignal) onCameraReady?.();
    }, [onCameraReady]);
    return (
      <>
        <Text>{`camera:${facing}`}</Text>
        <Text>{`quality:${videoQuality}@${videoBitrate}`}</Text>
      </>
    );
  });
  CameraView.displayName = 'CameraView';
  return {
    CameraView,
    useCameraPermissions: permissionHook(() => mockCamPerm, () => mockRequestCam()),
    useMicrophonePermissions: permissionHook(() => mockMicPerm, () => mockRequestMic()),
  };
});
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useLocalSearchParams: () => mockParams }));
jest.mock('expo-image-picker', () => ({ launchImageLibraryAsync: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: mockUser }) }));
jest.mock('@/lib/api', () => ({ api: { listChallenges: jest.fn(), listVideos: jest.fn(async () => ({ videos: [], next_cursor: null })) } }));
jest.mock('@/lib/account-files', () => ({ trackTemporaryDeviceFile: jest.fn(async () => undefined) }));
jest.mock('@/lib/library/library-runner', () => ({ saveRecordingToLibrary: jest.fn() }));
jest.mock('@/lib/practice/scene-takes', () => ({ recordSceneTake: jest.fn(async () => ({})) }));
// 촬영은 영상 저장에 성공하면 첫 사용을 마친 것이다(SOMA-1292).
jest.mock('@/lib/practice/first-use-graduation', () => ({
  ...jest.requireActual('@/lib/practice/first-use-graduation'),
  markFirstUseDone: jest.fn(async () => undefined),
}));
jest.mock('@/lib/practice/scene-prompt', () => ({
  ...jest.requireActual('@/lib/practice/scene-prompt'),
  loadPromptSize: jest.fn(async () => 'normal'),
  savePromptSize: jest.fn(async () => undefined),
  loadPromptVoice: jest.fn(async () => false),
  savePromptVoice: jest.fn(async () => undefined),
}));
type SpeechHandler = (event?: unknown) => void;
const mockSpeechHandlers: Record<string, SpeechHandler> = {};
jest.mock('expo-speech-recognition', () => ({
  ExpoSpeechRecognitionModule: {
    isRecognitionAvailable: jest.fn(() => true),
    getPermissionsAsync: jest.fn(async () => ({ granted: true, canAskAgain: true })),
    requestPermissionsAsync: jest.fn(async () => ({ granted: true, canAskAgain: true })),
    start: jest.fn(),
    abort: jest.fn(),
  },
  useSpeechRecognitionEvent: (name: string, handler: SpeechHandler) => {
    mockSpeechHandlers[name] = handler;
  },
}));

const launchPicker = ImagePicker.launchImageLibraryAsync as jest.Mock;
const listChallenges = api.listChallenges as jest.Mock;
const saveToLibrary = saveRecordingToLibrary as jest.Mock;
const { markFirstUseDone } = jest.requireMock('@/lib/practice/first-use-graduation') as { markFirstUseDone: jest.Mock };
const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name).map(([, p]) => p);

let finishRecording: (result: { uri?: string } | undefined) => void = () => undefined;
let failRecording: (error: Error) => void = () => undefined;

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = {};
  mockCameraReadySignal = true;
  mockUser = { id: 'u1' };
  mockCamPerm = GRANTED;
  mockMicPerm = GRANTED;
  takeRecordedVideo();
  takePickedVideo();
  mockCamera.recordAsync.mockImplementation(
    () =>
      new Promise((resolve, reject) => {
        finishRecording = resolve;
        failRecording = reject;
      }),
  );
  mockCamera.stopRecording.mockImplementation(() => finishRecording({ uri: 'file:///rec.mov' }));
  saveToLibrary.mockResolvedValue({ kind: 'queued', entry: { id: 'pend1', uri: 'file:///lib/pend1.mov' } });
});

afterEach(() => {
  jest.useRealTimers();
});

async function startRecording() {
  await fireEvent.press(screen.getByLabelText('촬영 시작'));
}

async function stopRecording() {
  await fireEvent.press(screen.getByLabelText('촬영 종료'));
}

async function recordAndStop() {
  await startRecording();
  await stopRecording();
}

/** 화면을 옆으로 넘긴다 — 촬영 화면이 받는 PanResponder 에 손가락 한 개의 움직임을 흘려 넣는다. */
async function swipe(dx: number, dy = 0) {
  const surface = screen.container.queryAll((node) => typeof node.props.onMoveShouldSetResponder === 'function')[0];
  const touchHistory = (ts: number, x: number, y: number) => ({
    numberActiveTouches: 1,
    indexOfSingleActiveTouch: 0,
    mostRecentTimeStamp: ts,
    touchBank: [
      {
        touchActive: true,
        startPageX: 200,
        startPageY: 400,
        startTimeStamp: 1,
        currentPageX: x,
        currentPageY: y,
        currentTimeStamp: ts,
        previousPageX: 200,
        previousPageY: 400,
        previousTimeStamp: 1,
      },
    ],
  });
  const event = (ts: number, x: number, y: number) => ({ nativeEvent: { touches: [{}] }, touchHistory: touchHistory(ts, x, y) });
  let claimed = { onTouch: false, onMove: false };
  await act(async () => {
    surface.props.onStartShouldSetResponderCapture(event(1, 200, 400));
    const onTouch = surface.props.onStartShouldSetResponder(event(1, 200, 400));
    surface.props.onMoveShouldSetResponderCapture(event(2, 200 + dx, 400 + dy));
    claimed = { onTouch, onMove: surface.props.onMoveShouldSetResponder(event(2, 200 + dx, 400 + dy)) };
    if (!claimed.onTouch && !claimed.onMove) return;
    surface.props.onResponderGrant(event(2, 200 + dx, 400 + dy));
    surface.props.onResponderMove(event(3, 200 + dx, 400 + dy));
    surface.props.onResponderRelease(event(3, 200 + dx, 400 + dy));
  });
  return claimed;
}

test('올리기 망설임의 10초 촬영(maxSec=10)이면 안내도 10초로 나온다', async () => {
  mockParams = { maxSec: '10' };
  await render(<RecordVideoScreen />);
  expect(await screen.findByText('최대 10초 · 10초가 되면 자동으로 멈춰요')).toBeOnTheScreen();
  expect(screen.queryByText('최대 5분 · 5분이 되면 자동으로 멈춰요')).not.toBeOnTheScreen();
});

test('코칭 촬영에 넘긴 대본이 있으면 카드로 띄우고, 숨김·보기를 오가며, 한 번 쓰면 비운다', async () => {
  mockParams = { mode: 'ai', next: 'upload' };
  setRecordScript({
    title: '네가 좋아하는 케이크',
    lines: [
      { kind: 'scene', speaker: null, text: '카페 앞 골목, 저녁', mine: false },
      { kind: 'dialogue', speaker: '지훈', text: '이 딸기케이크 주려고 잠깐 들른 거야.', mine: true },
    ],
  });
  await render(<RecordVideoScreen />);
  // 처음엔 한 줄씩 보는 프롬프터 — 「대본 전체」를 누르면 예전 전체 카드(제목·장면 줄 포함)로 바뀐다.
  expect(await screen.findByText('지훈 · 내 대사 1/1')).toBeOnTheScreen();
  expect(takeRecordScript()).toBeNull();
  await fireEvent.press(screen.getByLabelText('대본 전체'));
  expect(screen.getByText('대본 · 네가 좋아하는 케이크')).toBeOnTheScreen();
  expect(screen.getByText('카페 앞 골목, 저녁')).toBeOnTheScreen();
  expect(screen.getByText(/이 딸기케이크 주려고 잠깐 들른 거야\./)).toBeOnTheScreen();
  // 대본 켜기·끄기는 글자 붙은 알약이다(SOMA-1188 6-3).
  expect(screen.getByText('대본 숨기기')).toBeOnTheScreen();
  await fireEvent.press(screen.getByLabelText('대본 숨기기'));
  expect(screen.queryByText('대본 · 네가 좋아하는 케이크')).not.toBeOnTheScreen();
  expect(screen.getByText('대본 보기')).toBeOnTheScreen();
  await fireEvent.press(screen.getByLabelText('대본 보기'));
  expect(screen.getByText('대본 · 네가 좋아하는 케이크')).toBeOnTheScreen();
  await fireEvent.press(screen.getByLabelText('한 줄씩'));
  expect(screen.getByText('지훈 · 내 대사 1/1')).toBeOnTheScreen();
});

test('대본으로 찍을 때 녹화 전·녹화 중 모두 닫기가 눌린다 (10/25 iOS QA)', async () => {
  mockParams = { mode: 'ai', next: 'upload' };
  setRecordScript({ title: '옥상, 밤', lines: [{ kind: 'dialogue', speaker: '윤서', text: '나 이제 진짜 갈게.', mine: true }] });
  const first = await render(<RecordVideoScreen />);
  await fireEvent.press(screen.getByLabelText('닫기'));
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
  await first.unmount();

  setRecordScript({ title: '옥상, 밤', lines: [{ kind: 'dialogue', speaker: '윤서', text: '나 이제 진짜 갈게.', mine: true }] });
  await render(<RecordVideoScreen />);
  await startRecording();
  await fireEvent.press(screen.getByLabelText('닫기'));
  expect(mockCamera.stopRecording).toHaveBeenCalledTimes(1);
  expect(mockRouter.back).toHaveBeenCalledTimes(2);
  expect(mockRouter.replace).not.toHaveBeenCalled();
});

test('대본으로 코칭 녹화 중 남은 시간은 「4분 48초 남았어요」처럼 분과 초로 센다(pen P2.14)', async () => {
  jest.useFakeTimers();
  mockParams = { mode: 'ai', next: 'upload' };
  setRecordScript({ title: '옥상, 밤', lines: [{ kind: 'dialogue', speaker: '윤서', text: '나 이제 진짜 갈게.', mine: true }] });
  await render(<RecordVideoScreen />);
  await startRecording();
  await act(async () => {
    jest.advanceTimersByTime(12_000);
  });
  expect(screen.getByText('4분 48초 남았어요')).toBeOnTheScreen();
  jest.useRealTimers();
});

describe('카메라·마이크 권한', () => {
  test('들어오자마자 권한을 묻고, 둘 다 허용하면 촬영 화면이 된다', async () => {
    mockCamPerm = DENIED;
    mockMicPerm = DENIED;
    mockRequestCam.mockResolvedValue(GRANTED);
    mockRequestMic.mockResolvedValue(GRANTED);

    await render(<RecordVideoScreen />);

    expect(await screen.findByLabelText('촬영 시작')).toBeOnTheScreen();
    expect(screen.getByText('최대 5분 · 5분이 되면 자동으로 멈춰요')).toBeOnTheScreen();
    expect(mockRequestCam).toHaveBeenCalledTimes(1);
    expect(mockRequestMic).toHaveBeenCalledTimes(1);
  });

  test('거절하면 화면 안에서 다시 묻고, 그때 허용하면 촬영 화면이 된다', async () => {
    mockCamPerm = DENIED;
    mockMicPerm = DENIED;
    mockRequestCam.mockResolvedValueOnce(DENIED).mockResolvedValueOnce(GRANTED);
    mockRequestMic.mockResolvedValueOnce(DENIED).mockResolvedValueOnce(GRANTED);

    await render(<RecordVideoScreen />);

    expect(await screen.findByText('카메라와 마이크가 필요해요')).toBeOnTheScreen();
    expect(screen.getByText('연기 영상을 앱에서 바로 찍으려면 카메라·마이크 권한을 켜 주세요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '카메라·마이크 허용하기' }));

    expect(await screen.findByLabelText('촬영 시작')).toBeOnTheScreen();
    expect(mockRequestCam).toHaveBeenCalledTimes(2);
  });

  test('다시 물을 수 없게 거절했으면 설정을 연다 — 이미 허용한 마이크는 다시 묻지 않는다', async () => {
    mockCamPerm = BLOCKED;
    mockMicPerm = GRANTED;
    mockRequestCam.mockResolvedValue(BLOCKED);
    const openSettings = jest.spyOn(Linking, 'openSettings').mockResolvedValue(undefined);

    await render(<RecordVideoScreen />);
    await fireEvent.press(await screen.findByRole('button', { name: '설정 열기' }));

    expect(openSettings).toHaveBeenCalledTimes(1);
    expect(mockRequestCam).toHaveBeenCalledTimes(1);
    expect(mockRequestMic).not.toHaveBeenCalled();
    expect(screen.queryByLabelText('촬영 시작')).not.toBeOnTheScreen();
  });

  test('거절 고정 뒤 요청이 끝나지 않아도 1초 뒤 설정 열기 띠를 보인다 (10/24 안드로이드 폰)', async () => {
    jest.useFakeTimers();
    mockCamPerm = BLOCKED;
    mockMicPerm = BLOCKED;
    mockRequestCam.mockReturnValue(new Promise(() => undefined));

    await render(<RecordVideoScreen />);
    expect(screen.queryByRole('button', { name: '설정 열기' })).not.toBeOnTheScreen();
    await act(async () => {
      jest.advanceTimersByTime(1_000);
    });

    expect(screen.getByRole('button', { name: '설정 열기' })).toBeOnTheScreen();
    jest.useRealTimers();
  });

  test('거절 고정 뒤 앱으로 돌아오면 다시 묻지 않고 권한만 다시 읽는다 — 설정에서 켰으면 촬영 화면이 된다', async () => {
    const handlers: ((state: string) => void)[] = [];
    const original = AppState.addEventListener;
    AppState.addEventListener = ((_: string, fn: (state: string) => void) => {
      handlers.push(fn);
      return { remove: () => undefined };
    }) as never;
    mockCamPerm = BLOCKED;
    mockMicPerm = BLOCKED;
    mockRequestCam.mockResolvedValue(BLOCKED);
    mockRequestMic.mockResolvedValue(BLOCKED);

    await render(<RecordVideoScreen />);
    await screen.findByRole('button', { name: '설정 열기' });
    const asked = mockRequestCam.mock.calls.length;

    mockCamPerm = GRANTED;
    mockMicPerm = GRANTED;
    await act(async () => {
      handlers.forEach((fn) => fn('active'));
    });

    expect(mockRequestCam.mock.calls.length).toBe(asked);
    expect(await screen.findByLabelText('촬영 시작')).toBeOnTheScreen();
    AppState.addEventListener = original;
  });

  test('카메라만 허용돼 있으면 마이크만 묻는다', async () => {
    mockCamPerm = GRANTED;
    mockMicPerm = DENIED;
    mockRequestMic.mockResolvedValue(GRANTED);

    await render(<RecordVideoScreen />);

    expect(await screen.findByLabelText('촬영 시작')).toBeOnTheScreen();
    expect(mockRequestMic).toHaveBeenCalledTimes(1);
    expect(mockRequestCam).not.toHaveBeenCalled();
  });

  test('권한 상태를 아직 못 읽었으면 묻지 않고 닫기만 보인다', async () => {
    mockCamPerm = null;
    mockMicPerm = null;

    await render(<RecordVideoScreen />);

    expect(screen.queryByText('카메라와 마이크가 필요해요')).not.toBeOnTheScreen();
    expect(mockRequestCam).not.toHaveBeenCalled();
    await fireEvent.press(screen.getByRole('button', { name: '닫기' }));
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
  });
});

describe('기본 촬영 화면', () => {
  test('카메라 전환은 앞뒤를 오가고, 녹화 중에는 전환을 숨긴 채 빨간 시간 알약과 남은 시간을 센다', async () => {
    jest.useFakeTimers();
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);

    expect(screen.getByText('camera:back')).toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('카메라 전환'));
    expect(screen.getByText('camera:front')).toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('카메라 전환'));
    expect(screen.getByText('camera:back')).toBeOnTheScreen();

    // 1080p 기본값이면 2분 촬영본이 100MiB 를 넘어 줄이기가 실패하면 못 올렸다(SOMA-737 후속, 11/4 S23 리뷰).
    expect(screen.getByText('quality:720p@2000000')).toBeOnTheScreen();
    await startRecording();
    // iOS 는 코덱을 정해야 비트레이트가 먹는다.
    expect(VIDEO_MAX_MS).toBe(300_000);
    expect(mockCamera.recordAsync).toHaveBeenCalledWith({ maxDuration: 300, codec: 'avc1' });
    expect(screen.getByText('0:00 / 5:00')).toBeOnTheScreen();
    expect(screen.getByText('5분 남았어요')).toBeOnTheScreen();
    expect(screen.queryByLabelText('카메라 전환')).not.toBeOnTheScreen();
    expect(screen.getByLabelText('닫기')).toBeOnTheScreen();

    await act(async () => {
      jest.advanceTimersByTime(63_000);
    });
    expect(screen.getByText('1:03 / 5:00')).toBeOnTheScreen();
    expect(screen.getByText('3분 57초 남았어요')).toBeOnTheScreen();
  });

  test('카메라가 준비되기 전에는 셔터를 받지 않고, 준비 신호가 안 와도 1.5초 뒤에는 찍을 수 있다 (iOS 제보)', async () => {
    jest.useFakeTimers();
    mockCameraReadySignal = false;
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('촬영 시작'));
    expect(mockCamera.recordAsync).not.toHaveBeenCalled();
    await act(async () => {
      jest.advanceTimersByTime(1_600);
    });
    await fireEvent.press(screen.getByLabelText('촬영 시작'));
    expect(mockCamera.recordAsync).toHaveBeenCalledTimes(1);
  });

  test('멈춤을 눌러도 녹화가 끝나지 않으면 4초 뒤 화면을 풀어 닫기와 다시 찍기가 되게 한다 (iOS 제보)', async () => {
    jest.useFakeTimers();
    mockCamera.stopRecording.mockImplementation(() => undefined);
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);

    await startRecording();
    await stopRecording();
    await act(async () => {
      jest.advanceTimersByTime(4_100);
    });
    expect(await screen.findByText('촬영이 제대로 시작되지 않았어요')).toBeOnTheScreen();
    expect(screen.getByLabelText('닫기')).toBeOnTheScreen();
    expect(mockRouter.back).not.toHaveBeenCalled();
  });

  test('닫기를 누르면 찍지 않고 돌아간다', async () => {
    await render(<RecordVideoScreen />);
    await fireEvent.press(screen.getByLabelText('닫기'));
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
    expect(peekRecordedVideo()).toBeNull();
  });

  test('녹화 중에 닫으면 녹화를 멈추고 찍던 것은 버린 채 돌아간다 (10/25 iOS QA)', async () => {
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);
    await startRecording();
    await fireEvent.press(screen.getByLabelText('닫기'));
    expect(mockCamera.stopRecording).toHaveBeenCalledTimes(1);
    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(peekRecordedVideo()).toBeNull();
    expect(saveToLibrary).not.toHaveBeenCalled();
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('멈춘 뒤 녹화가 늦게 끝나는 동안에도 닫기가 눌린다 (10/25 iOS QA)', async () => {
    mockCamera.stopRecording.mockImplementation(() => undefined);
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);
    await recordAndStop();
    await fireEvent.press(screen.getByLabelText('닫기'));
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
    // 그 뒤에 녹화가 끝나도 저장하거나 다른 화면으로 가지 않는다.
    await act(async () => finishRecording({ uri: 'file:///late.mov' }));
    expect(peekRecordedVideo()).toBeNull();
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
  });

  test('준비 화면의 촬영 버튼에서 왔으면 보관함에 넣고 그 준비 화면으로 돌아간다', async () => {
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(trackTemporaryDeviceFile).toHaveBeenCalledWith('file:///rec.mov');
    expect(saveToLibrary).toHaveBeenCalledWith(expect.objectContaining({ uri: 'file:///rec.mov', owner: 'u1' }));
    expect(takePickedVideo()).toEqual(
      expect.objectContaining({ videoId: null, pendingId: 'pend1', uri: 'file:///lib/pend1.mov', playbackUrl: null, source: 'record' }),
    );
    expect(peekRecordedVideo()).toBeNull();
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('새 연습에서 얼굴 가리기를 켜고 왔으면 올릴 때 함께 알린다', async () => {
    mockParams = { mode: 'ai', faceMosaic: '1' };
    await render(<RecordVideoScreen />);
    await recordAndStop();
    await waitFor(() => expect(saveToLibrary).toHaveBeenCalledWith(expect.objectContaining({ faceMosaic: true })));
  });

  test('하단 탭에서 곧장 왔으면 보관함에 넣고 새 준비 화면을 연다', async () => {
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    expect(screen.getByText('옆으로 넘겨 용도를 바꿔요')).toBeOnTheScreen();
    await recordAndStop();

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(takePickedVideo()?.pendingId).toBe('pend1');
    // 코칭을 받지 않아도 영상을 저장했으면 첫 촬영을 마친 것이다(SOMA-1292).
    expect(markFirstUseDone).toHaveBeenCalledWith('shoot', 'u1');
  });

  test('코칭 탭 「지금 찍어서 코칭 받기」(next=upload)에서 왔으면 용도 줄 없이 찍고, 새 준비 화면을 연다', async () => {
    mockParams = { mode: 'ai', next: 'upload' };
    await render(<RecordVideoScreen />);

    expect(screen.queryByText('옆으로 넘겨 용도를 바꿔요')).not.toBeOnTheScreen();
    await recordAndStop();

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(mockRouter.back).not.toHaveBeenCalled();
    expect(takePickedVideo()?.pendingId).toBe('pend1');
  });

  test('보관함이 받지 않으면 이유를 알리고, 준비 화면에는 영상을 넘기지 않는다', async () => {
    saveToLibrary.mockResolvedValue({ kind: 'rejected', code: 'video_empty' });
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    expect(await screen.findByText('영상을 읽지 못했어요')).toBeOnTheScreen();
    expect(screen.getByText('다른 영상을 골라 주세요.')).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    await fireEvent.press(screen.getByText('확인'));

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(takePickedVideo()).toBeNull();
    // 저장에 실패한 촬영은 첫 사용을 마친 것으로 보지 않는다(SOMA-1292).
    expect(markFirstUseDone).not.toHaveBeenCalled();
  });

  test('기본 촬영은 보관함에 넣고 이전 화면으로 돌아간다', async () => {
    mockParams = { mode: 'plain' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(peekRecordedVideo()).toBeNull();
    expect(markFirstUseDone).toHaveBeenCalledWith('shoot', 'u1');
  });

  test('로그인 정보가 없으면 기본 촬영은 보관함에 넣지 않고 돌아간다', async () => {
    mockUser = null;
    mockParams = { mode: 'plain' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(saveToLibrary).not.toHaveBeenCalled();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(markFirstUseDone).not.toHaveBeenCalled();
  });

  test('로그인 정보가 없으면 AI 코칭 촬영은 영상 없이 새 준비 화면을 연다', async () => {
    mockUser = null;
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(saveToLibrary).not.toHaveBeenCalled();
    expect(takePickedVideo()).toBeNull();
    expect(peekRecordedVideo()).toBeNull();
  });

  test('용도 없이 열렸으면 찍은 영상을 핸드오프에 남기고 돌아간다', async () => {
    await render(<RecordVideoScreen />);

    await recordAndStop();

    expect(mockRouter.back).toHaveBeenCalledTimes(1);
    expect(peekRecordedVideo()).toEqual(expect.objectContaining({ uri: 'file:///rec.mov' }));
    expect(peekRecordedVideo()?.name).toMatch(/^recording-\d+\.mov$/);
  });

  test('녹화가 결과 없이 끝나거나 실패하면 아무것도 남기지 않고 돌아간다', async () => {
    mockParams = { mode: 'plain' };
    const first = await render(<RecordVideoScreen />);
    await startRecording();
    await act(async () => finishRecording(undefined));
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
    await first.unmount();

    await render(<RecordVideoScreen />);
    await startRecording();
    await act(async () => failRecording(new Error('camera busy')));
    expect(mockRouter.back).toHaveBeenCalledTimes(2);
    expect(peekRecordedVideo()).toBeNull();
    expect(saveToLibrary).not.toHaveBeenCalled();
    // 뒤로 나가는 화면은 다시 그리지 않는다(안드로이드에서 사라지는 화면을 그리면 꺼진다).
    expect(screen.queryByLabelText('촬영 시작')).not.toBeOnTheScreen();
  });

  test('촬영한 길이를 보관함에 함께 넘긴다', async () => {
    jest.useFakeTimers();
    mockParams = { mode: 'plain' };
    await render(<RecordVideoScreen />);

    await startRecording();
    await act(async () => {
      jest.advanceTimersByTime(7_000);
    });
    await stopRecording();
    await act(async () => {
      await Promise.resolve();
    });

    expect(saveToLibrary).toHaveBeenCalledWith({ uri: 'file:///rec.mov', durationMs: 7_000, owner: 'u1', faceMosaic: false });
  });
});

describe('모든 촬영의 앨범 버튼', () => {
  test('AI 코칭 촬영에도 앨범이 있고, 고른 영상은 보관함에 넣어 그 준비 화면으로 돌아간다', async () => {
    mockParams = { mode: 'ai' };
    launchPicker.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///clip.mp4', duration: 42_000, fileName: 'clip.mp4' }] });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(saveToLibrary).toHaveBeenCalledWith({ uri: 'file:///clip.mp4', durationMs: 42_000, owner: 'u1', faceMosaic: false });
    expect(takePickedVideo()).toEqual(expect.objectContaining({ pendingId: 'pend1', uri: 'file:///lib/pend1.mov', durationMs: 42_000 }));
  });

  test('너무 긴 영상을 고르면 「영상이 너무 길어요」 알림을 띄운다', async () => {
    mockParams = { mode: 'plain' };
    saveToLibrary.mockResolvedValue({ kind: 'rejected', code: 'video_too_long' });
    launchPicker.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///long.mp4', duration: 400_000, fileName: 'long.mp4' }] });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));

    expect(await screen.findByText('영상이 너무 길어요')).toBeOnTheScreen();
    expect(screen.getByText('5분까지 올릴 수 있어요. 더 짧은 영상을 골라 주세요.')).toBeOnTheScreen();
  });

  test('앨범 버튼은 보관함의 가장 최근 영상 첫 장면을 보이고, 첫 장면이 없으면 아이콘이다', async () => {
    const listVideos = api.listVideos as jest.Mock;
    const video = (id: string, poster: string | null, purged: string | null = null) => ({ id, poster_url: poster, purged_at: purged });
    listVideos.mockResolvedValueOnce({
      videos: [video('v0', null), video('v1', 'https://cdn/x/old.jpg', '2026-10-01'), video('v2', 'https://cdn/p/new.jpg?sig=1')],
      next_cursor: null,
    });
    mockParams = { mode: 'ai' };
    const first = await render(<RecordVideoScreen />);
    const thumbs = (uri: string) => screen.container.queryAll((n) => JSON.stringify(n.props.source ?? null).includes(uri));

    await waitFor(() => expect(thumbs('https://cdn/p/new.jpg?sig=1').length).toBeGreaterThan(0));
    expect(thumbs('https://cdn/x/old.jpg')).toEqual([]);
    await first.unmount();

    listVideos.mockRejectedValueOnce(new Error('offline'));
    await render(<RecordVideoScreen />);
    await waitFor(() => expect(listVideos).toHaveBeenCalledTimes(2));
    expect(thumbs('https://cdn/')).toEqual([]);
  });

  test('AI 코칭 대기엔 시간 알약이 없고, 녹화를 시작하면 빨간 알약이 뜨며 앨범은 눌리지 않는다', async () => {
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);
    expect(screen.queryByText('0:00 / 5:00')).not.toBeOnTheScreen();

    await startRecording();

    expect(screen.getByText('0:00 / 5:00')).toBeOnTheScreen();
    expect(screen.queryByLabelText('앨범에서 고르기')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('앨범에서 고르기', { includeHiddenElements: true }));
    expect(launchPicker).not.toHaveBeenCalled();
  });
});

describe('챌린지 촬영', () => {
  const CHALLENGE = { mode: 'challenge', challengeId: 'c1', line: '나는 아직 끝나지 않았어', work: '봄날' };

  test('이미 권한이 있으면 팝업 없이 들어온 것으로 한 번 센다', async () => {
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    expect(logged('challenge_permission_result')).toEqual([{ camera: 'granted', microphone: 'granted', prompted: 'no' }]);
    expect(mockRequestCam).not.toHaveBeenCalled();
  });

  test('팝업으로 허용받았으면 그 결과만 센다', async () => {
    mockParams = CHALLENGE;
    mockCamPerm = DENIED;
    mockMicPerm = DENIED;
    mockRequestCam.mockResolvedValue(GRANTED);
    mockRequestMic.mockResolvedValue(GRANTED);

    await render(<RecordVideoScreen />);

    expect(await screen.findByLabelText('촬영 시작')).toBeOnTheScreen();
    expect(logged('challenge_permission_result')).toEqual([{ camera: 'granted', microphone: 'granted', prompted: 'yes' }]);
  });

  test('대사 카드를 띄우고, 숨김과 보기를 오가며, 카메라를 전환한다', async () => {
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    expect(screen.getByText('오늘의 대사 · 《봄날》')).toBeOnTheScreen();
    expect(screen.getByText('나는 아직 끝나지 않았어')).toBeOnTheScreen();
    expect(screen.getByText('0:00 / 1:00')).toBeOnTheScreen();
    expect(screen.getByText('최대 60초 · 찍은 뒤 공유할지, 저장만 할지 고를 수 있어요')).toBeOnTheScreen();

    await fireEvent.press(screen.getByLabelText('대사 숨김'));
    expect(screen.queryByText('나는 아직 끝나지 않았어')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('대사 보기'));
    expect(screen.getByText('나는 아직 끝나지 않았어')).toBeOnTheScreen();

    // 챌린지는 전면 카메라로 시작한다(11/2 폰 QA).
    expect(screen.getByText('camera:front')).toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('카메라 전환'));
    expect(screen.getByText('camera:back')).toBeOnTheScreen();
    await fireEvent.press(screen.getByLabelText('카메라 전환'));
    expect(screen.getByText('camera:front')).toBeOnTheScreen();
  });

  test('작품명이 없으면 라벨만, 대사가 없으면 카드 없이 보인다', async () => {
    mockParams = { mode: 'challenge', challengeId: 'c1', line: '대사 한 줄' };
    const first = await render(<RecordVideoScreen />);
    expect(screen.getByText('오늘의 대사')).toBeOnTheScreen();
    await first.unmount();

    mockParams = { mode: 'challenge', challengeId: 'c1' };
    await render(<RecordVideoScreen />);
    expect(screen.queryByText('오늘의 대사')).not.toBeOnTheScreen();
    expect(screen.getByText('0:00 / 1:00')).toBeOnTheScreen();
  });

  test('챌린지 길이 설정이 늦게 오면 다시 그릴 때 표시와 카메라 상한에 함께 반영한다', async () => {
    const before = getAppConfig();
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);
    expect(screen.getByText('0:00 / 1:00')).toBeOnTheScreen();
    try {
      setAppConfig({ ...before, challenge: { ...before.challenge, entryMaxSeconds: 45 } });
      await fireEvent.press(screen.getByLabelText('카메라 전환'));
      expect(screen.getByText('0:00 / 0:45')).toBeOnTheScreen();
      await startRecording();
      expect(mockCamera.recordAsync).toHaveBeenCalledWith({ maxDuration: 45, codec: 'avc1' });
      await stopRecording();
    } finally {
      setAppConfig(before);
    }
  });

  test('60초 상한으로 찍고 남은 초를 센 뒤, 챌린지 올리기로 간다', async () => {
    jest.useFakeTimers();
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    await startRecording();
    expect(mockCamera.recordAsync).toHaveBeenCalledWith({ maxDuration: 60, codec: 'avc1' });
    expect(screen.getByText('1분 남았어요')).toBeOnTheScreen();
    expect(screen.queryByLabelText('카메라 전환')).not.toBeOnTheScreen();
    await act(async () => {
      jest.advanceTimersByTime(2_000);
    });
    expect(screen.getByText('58초 남았어요')).toBeOnTheScreen();
    expect(screen.getByText('0:02 / 1:00')).toBeOnTheScreen();

    await stopRecording();

    expect(logged('challenge_video_source')).toEqual([{ source: 'camera', result: 'selected' }]);
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/challenge-upload',
      params: { challengeId: 'c1', line: '나는 아직 끝나지 않았어', work: '봄날' },
    });
    expect(peekRecordedVideo()?.uri).toBe('file:///rec.mov');
  });

  test('챌린지 올리기로 넘어간 뒤에는 떠나는 촬영 화면을 다시 그리지 않는다 (안드로이드 꺼짐 방지)', async () => {
    jest.useFakeTimers();
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    await startRecording();
    await act(async () => {
      jest.advanceTimersByTime(2_000);
    });
    await stopRecording();

    expect(mockRouter.replace).toHaveBeenCalledTimes(1);
    // 녹화 표시를 그대로 두고(카메라 전환이 다시 나타나지 않음), 남은 시간도 더 세지 않는다.
    expect(screen.queryByLabelText('카메라 전환')).not.toBeOnTheScreen();
    await act(async () => {
      jest.advanceTimersByTime(3_000);
    });
    expect(screen.getByText('58초 남았어요')).toBeOnTheScreen();
  });

  test('챌린지 대사 없이 챌린지 촬영을 마치면 대사 고르기로 간다', async () => {
    mockParams = { mode: 'challenge' };
    await render(<RecordVideoScreen />);

    await recordAndStop();

    expect(mockRouter.replace).toHaveBeenCalledWith('/line-pick');
  });

  test('녹화가 결과 없이 끝나거나 실패하면 실패로 세고 돌아간다', async () => {
    mockParams = CHALLENGE;
    const first = await render(<RecordVideoScreen />);
    await startRecording();
    await act(async () => finishRecording({}));
    await first.unmount();

    await render(<RecordVideoScreen />);
    await startRecording();
    await act(async () => failRecording(new Error('camera busy')));

    expect(logged('challenge_video_source')).toEqual([
      { source: 'camera', result: 'failed' },
      { source: 'camera', result: 'failed' },
    ]);
    expect(mockRouter.back).toHaveBeenCalledTimes(2);
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  test('닫기는 찍지 않고 돌아간다', async () => {
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);
    const buttons = screen.getAllByRole('button');
    await fireEvent.press(buttons[0]);
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
  });

  test('녹화 중에 닫으면 멈추고 돌아가며, 버린 녹화는 촬영 결과로 세지 않는다 (10/25 iOS QA)', async () => {
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);
    await startRecording();
    await fireEvent.press(screen.getByLabelText('닫기'));
    await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
    expect(mockCamera.stopRecording).toHaveBeenCalledTimes(1);
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(logged('challenge_video_source')).toEqual([]);
  });

  test('업로드에서 고르지 않고 닫으면 취소로 세고 화면에 머문다', async () => {
    mockParams = CHALLENGE;
    launchPicker.mockResolvedValue({ canceled: true, assets: null });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));

    expect(launchPicker).toHaveBeenCalledWith({ mediaTypes: ['videos'], allowsEditing: false, preferredAssetRepresentationMode: 'current' });
    expect(logged('challenge_video_source')).toEqual([{ source: 'gallery', result: 'cancelled' }]);
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(peekRecordedVideo()).toBeNull();
  });

  test('업로드에서 고른 영상은 길이·이름을 정리해 챌린지 올리기로 넘긴다', async () => {
    mockParams = CHALLENGE;
    launchPicker.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///clip.mp4', duration: 12_345.6, fileName: 'clip.mp4' }] });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));

    expect(logged('challenge_video_source')).toEqual([{ source: 'gallery', result: 'selected' }]);
    expect(trackTemporaryDeviceFile).toHaveBeenCalledWith('file:///clip.mp4');
    expect(peekRecordedVideo()).toEqual({ uri: 'file:///clip.mp4', durationMs: 12_346, name: 'clip.mp4', source: 'gallery' });
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/challenge-upload',
      params: { challengeId: 'c1', line: '나는 아직 끝나지 않았어', work: '봄날' },
    });
  });

  test('길이·이름이 없는 영상은 길이 없이 기본 이름으로 넘기고, 두 번 골라도 한 번만 넘긴다', async () => {
    mockParams = CHALLENGE;
    launchPicker.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///clip2.mp4', duration: null, fileName: null }] });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));
    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));

    expect(peekRecordedVideo()?.durationMs).toBeNull();
    expect(peekRecordedVideo()?.name).toMatch(/^video-\d+\.mp4$/);
    expect(mockRouter.replace).toHaveBeenCalledTimes(1);
  });

  test('업로드에서 이미 골랐으면 이어서 끝난 녹화는 다시 넘기지 않는다', async () => {
    mockParams = CHALLENGE;
    launchPicker.mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///clip.mp4', duration: 5_000, fileName: 'clip.mp4' }] });
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByLabelText('앨범에서 고르기'));
    await recordAndStop();

    expect(peekRecordedVideo()?.uri).toBe('file:///clip.mp4');
    expect(mockRouter.replace).toHaveBeenCalledTimes(1);
    expect(trackTemporaryDeviceFile).toHaveBeenCalledTimes(1);
  });

  test('3초 미만 촬영본을 올리기 화면이 막을 수 있게 찍은 길이를 넘긴다', async () => {
    jest.useFakeTimers();
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    await startRecording();
    await act(async () => {
      jest.advanceTimersByTime(2_000);
    });
    await stopRecording();

    expect(peekRecordedVideo()?.durationMs).toBe(2_000);
  });

  test('상한에서 네이티브가 멈추면 카메라가 켜지는 지연이 있어도 길이를 상한으로 넘긴다', async () => {
    jest.useFakeTimers();
    mockParams = CHALLENGE;
    await render(<RecordVideoScreen />);

    await startRecording();
    await act(async () => {
      jest.advanceTimersByTime(60_400);
    });
    await act(async () => finishRecording({ uri: 'file:///rec.mov' }));

    expect(peekRecordedVideo()?.durationMs).toBe(60_000);
  });
});

describe('용도 고르기(하단 탭에서 곧장 연 촬영)', () => {
  test('용도를 고르지 않았으면 AI 코칭이 골라져 있고, 그냥 촬영을 누르면 찍은 뒤 영상 화면으로 간다', async () => {
    mockParams = { picker: '1' };
    await render(<RecordVideoScreen />);

    expect(screen.getByRole('tab', { name: 'AI 코칭', selected: true })).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('tab', { name: 'AI 코칭' }));
    await fireEvent.press(screen.getByRole('tab', { name: '그냥 촬영' }));
    expect(screen.getByRole('tab', { name: '그냥 촬영', selected: true })).toBeOnTheScreen();

    await recordAndStop();

    await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(listChallenges).not.toHaveBeenCalled();
  });

  test('오늘의 대사를 고르면 그날의 챌린지를 불러오는 동안 안내하고, 대사 카드를 띄운다', async () => {
    let resolveList: (value: unknown) => void = () => undefined;
    listChallenges.mockImplementation(() => new Promise((resolve) => (resolveList = resolve)));
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByRole('tab', { name: '오늘의 대사' }));
    expect(screen.getByText('오늘의 대사를 불러오는 중이에요')).toBeOnTheScreen();
    expect(listChallenges).toHaveBeenCalledWith({ tab: 'popular' });

    await swipe(-120);
    expect(listChallenges).toHaveBeenCalledTimes(1);

    await act(async () => resolveList({ featured: { id: 'c9', line: '오늘 대사', work: '작품' } }));

    expect(screen.getByText('오늘 대사')).toBeOnTheScreen();
    expect(screen.getByText('오늘의 대사 · 《작품》')).toBeOnTheScreen();
    expect(screen.queryByText('오늘의 대사를 불러오는 중이에요')).not.toBeOnTheScreen();

    await recordAndStop();
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/challenge-upload',
      params: { challengeId: 'c9', line: '오늘 대사', work: '작품' },
    });
  });

  test('오늘의 대사가 없거나 못 불러오면 지금 용도에 머문다', async () => {
    listChallenges.mockResolvedValueOnce({ featured: null }).mockRejectedValueOnce(new Error('down'));
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByRole('tab', { name: '오늘의 대사' }));
    expect(screen.getByRole('tab', { name: 'AI 코칭', selected: true })).toBeOnTheScreen();
    expect(screen.queryByText('오늘의 대사를 불러오는 중이에요')).not.toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('tab', { name: '오늘의 대사' }));
    expect(screen.getByRole('tab', { name: 'AI 코칭', selected: true })).toBeOnTheScreen();
    expect(listChallenges).toHaveBeenCalledTimes(2);
  });

  test('오늘의 대사가 없으면 챌린지 탭에서 고르라고 안내한다', async () => {
    listChallenges.mockResolvedValue({ featured: null });
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    await fireEvent.press(screen.getByRole('tab', { name: '오늘의 대사' }));

    expect(await screen.findByText('오늘의 대사가 아직 없어요')).toBeOnTheScreen();
    expect(screen.getByText('챌린지 탭에서 대사를 골라 주세요.')).toBeOnTheScreen();
  });

  test('화면을 왼쪽으로 충분히 넘기면 다음 용도로, 오른쪽으로 넘기면 이전 용도로 간다', async () => {
    mockParams = { picker: '1', challengeId: 'c1', line: '대사', work: '작품' };
    await render(<RecordVideoScreen />);

    await swipe(-30);
    expect(screen.getByRole('tab', { name: 'AI 코칭', selected: true })).toBeOnTheScreen();

    await swipe(-120);
    expect(screen.getByRole('tab', { name: '오늘의 대사', selected: true })).toBeOnTheScreen();
    expect(screen.getByText('대사')).toBeOnTheScreen();

    await swipe(120);
    expect(screen.getByRole('tab', { name: 'AI 코칭', selected: true })).toBeOnTheScreen();
    expect(listChallenges).not.toHaveBeenCalled();
  });

  test('닿으면 넘기기 자리가 받고, 움직임은 가로로 충분히 움직였을 때만 가로챈다', async () => {
    listChallenges.mockResolvedValue({ featured: null });
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);

    expect(await swipe(10, 300)).toEqual({ onTouch: true, onMove: false });
    expect(await swipe(30, 100)).toEqual({ onTouch: true, onMove: false });
    expect(await swipe(-120, 10)).toEqual({ onTouch: true, onMove: true });
  });

  test('녹화 중에도 용도 줄과 안내 자리가 남는다(SOMA-737 — 치우면 셔터가 내려간다)', async () => {
    mockParams = { mode: 'ai', picker: '1' };
    await render(<RecordVideoScreen />);
    expect(screen.getByText('옆으로 넘겨 용도를 바꿔요')).toBeOnTheScreen();

    await startRecording();

    expect(screen.getByText('5분 남았어요')).toBeOnTheScreen();
    expect(screen.getAllByRole('tab', { includeHiddenElements: true })).toHaveLength(3);
  });

  test('녹화 중에는 넘겨도 용도가 바뀌지 않는다', async () => {
    mockParams = { mode: 'ai', picker: '1', challengeId: 'c1', line: '대사', work: '작품' };
    await render(<RecordVideoScreen />);

    await startRecording();
    await swipe(-120);
    await stopRecording();

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/upload'));
    expect(screen.queryByText('대사')).not.toBeOnTheScreen();
  });

  test('하단 탭에서 오지 않았으면 넘기기를 받지 않는다', async () => {
    mockParams = { mode: 'ai' };
    await render(<RecordVideoScreen />);

    expect(await swipe(-120)).toEqual({ onTouch: false, onMove: false });
    expect(screen.queryByRole('tab')).not.toBeOnTheScreen();
  });
});

describe('장면 촬영(연습 탭 「촬영하기」) — 대본 보기 프롬프터', () => {
  const { recordSceneTake } = jest.requireMock('@/lib/practice/scene-takes') as { recordSceneTake: jest.Mock };
  const { savePromptSize } = jest.requireMock('@/lib/practice/scene-prompt') as { savePromptSize: jest.Mock };
  const SCENE = {
    title: '햄릿',
    scriptId: 's1',
    role: '햄릿',
    lines: [
      { kind: 'scene' as const, speaker: null, text: '1막 성벽', mine: false },
      { kind: 'dialogue' as const, speaker: '오필리아', text: '왕자님, 안녕하세요.', mine: false },
      { kind: 'dialogue' as const, speaker: '햄릿', text: '사느냐 죽느냐.', mine: true },
      { kind: 'direction' as const, speaker: null, text: '고개를 든다', mine: false },
      { kind: 'dialogue' as const, speaker: '햄릿', text: '그것이 문제로다.', mine: true },
    ],
  };
  const openScene = async () => {
    mockParams = { mode: 'scene', from: 'card' };
    setRecordScript(SCENE);
    await render(<RecordVideoScreen />);
  };

  test('앞 줄·지금 내 대사·다음 줄을 보이고, 「다음 ›」「‹ 이전」으로 넘긴다', async () => {
    await openScene();
    expect(await screen.findByText('햄릿 · 내 대사 1/2')).toBeOnTheScreen();
    expect(screen.getByText('사느냐 죽느냐.')).toBeOnTheScreen();
    expect(screen.getByText(/왕자님, 안녕하세요\./)).toBeOnTheScreen();
    expect(screen.getByText('(고개를 든다)')).toBeOnTheScreen();
    expect(screen.getByLabelText('‹ 이전')).toBeDisabled();

    await fireEvent.press(screen.getByLabelText('다음 ›'));
    expect(screen.getByText('햄릿 · 내 대사 2/2')).toBeOnTheScreen();
    expect(screen.getByText('그것이 문제로다.')).toBeOnTheScreen();
    expect(screen.getByLabelText('다음 ›')).toBeDisabled();
    expect(logged('scene_prompt_next')).toEqual([{ how: 'button' }]);

    await fireEvent.press(screen.getByLabelText('‹ 이전'));
    expect(screen.getByText('햄릿 · 내 대사 1/2')).toBeOnTheScreen();
  });

  test('카메라 미리보기를 누르면 녹화 중에도 다음 내 대사로 넘어간다', async () => {
    await openScene();
    expect(await screen.findByText('화면을 누르면 다음 대사로 넘어가요')).toBeOnTheScreen();
    await startRecording();
    expect(logged('scene_record_start')).toEqual([{ from: 'card' }]);
    expect(await swipe(0)).toEqual({ onTouch: true, onMove: false });
    expect(screen.getByText('햄릿 · 내 대사 2/2')).toBeOnTheScreen();
    expect(logged('scene_prompt_next')).toEqual([{ how: 'tap' }]);
  });

  test('대본을 숨기면 프롬프터와 넘기기 버튼이 사라지고, 글자 크기는 작게·보통·크게를 돌며 기기에 남긴다', async () => {
    await openScene();
    await fireEvent.press(await screen.findByLabelText('글자 크기 바꾸기, 지금 보통'));
    expect(savePromptSize).toHaveBeenLastCalledWith('large');
    await fireEvent.press(screen.getByLabelText('글자 크기 바꾸기, 지금 크게'));
    expect(savePromptSize).toHaveBeenLastCalledWith('small');
    expect(screen.getByLabelText('글자 크기 바꾸기, 지금 작게')).toBeOnTheScreen();

    await fireEvent.press(screen.getByLabelText('대본 숨기기'));
    expect(screen.queryByTestId('record-prompter')).not.toBeOnTheScreen();
    expect(screen.queryByLabelText('다음 ›')).not.toBeOnTheScreen();
  });

  test('셔터 아래 줄에 「장면 촬영」이 먼저 보이고 처음 고른 값이다 — 오늘의 대사는 없다', async () => {
    await openScene();
    expect(await screen.findByRole('tab', { name: '장면 촬영', selected: true })).toBeOnTheScreen();
    expect(screen.queryByRole('tab', { name: '오늘의 대사' })).not.toBeOnTheScreen();
  });

  test('찍고 나면 보관함에 넣고 그 대본에 찍은 장면을 남긴 뒤 결과 화면으로 간다', async () => {
    await openScene();
    await recordAndStop();
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
    expect(saveToLibrary).toHaveBeenCalledTimes(1);
    expect(recordSceneTake).toHaveBeenCalledWith('u1', 's1', { pendingId: 'pend1', durationMs: expect.any(Number) });
    expect(mockRouter.replace).toHaveBeenCalledWith({
      pathname: '/scene-take',
      params: expect.objectContaining({ pendingId: 'pend1', uri: 'file:///lib/pend1.mov' }),
    });
    expect(logged('scene_record_done')).toHaveLength(1);
    expect(markFirstUseDone).toHaveBeenCalledWith('shoot', 'u1');
    // 결과 화면의 「다시 찍기」가 쓰도록 대본을 다시 얹어 둔다.
    expect(takeRecordScript()?.scriptId).toBe('s1');
  });

  test('대본 없이 mode=scene 으로 오면 그냥 촬영으로 찍는다', async () => {
    mockParams = { mode: 'scene' };
    await render(<RecordVideoScreen />);
    await recordAndStop();
    await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });

  describe('말하면 넘기기', () => {
    const recognizer = jest.mocked(ExpoSpeechRecognitionModule);
    const { loadPromptVoice, savePromptVoice } = jest.requireMock('@/lib/practice/scene-prompt') as { loadPromptVoice: jest.Mock; savePromptVoice: jest.Mock };
    const FAIL = '이 기기에서는 말로 넘기기가 안 돼요. 화면을 눌러 넘겨 주세요';
    const emit = (name: string, event?: unknown) => act(async () => mockSpeechHandlers[name]?.(event));
    const said = (transcript: string, isFinal = false) => emit('result', { isFinal, results: [{ transcript, confidence: 1, segments: [] }] });
    const wait = (ms: number) => act(async () => void jest.advanceTimersByTime(ms));
    const openWithVoice = async () => {
      loadPromptVoice.mockResolvedValueOnce(true);
      await openScene();
      expect(await screen.findByLabelText('말하면 넘기기 · 켬')).toBeOnTheScreen();
    };

    beforeEach(() => {
      recognizer.start.mockImplementation(() => undefined);
    });
    afterEach(() => {
      jest.restoreAllMocks();
    });

    test('기본은 꺼짐 — 녹화해도 인식기를 켜지 않는다', async () => {
      await openScene();
      expect(await screen.findByLabelText('말하면 넘기기 · 끔')).toBeOnTheScreen();
      await startRecording();
      expect(recognizer.start).not.toHaveBeenCalled();
      expect(screen.queryByTestId('record-voice-progress', { includeHiddenElements: true })).not.toBeOnTheScreen();
    });

    test('켜면 기기에 남기고, 녹화가 시작된 뒤에만 듣고 녹화를 멈추면 곧바로 멈춘다', async () => {
      await openScene();
      await fireEvent.press(await screen.findByLabelText('말하면 넘기기 · 끔'));
      expect(await screen.findByLabelText('말하면 넘기기 · 켬')).toBeOnTheScreen();
      expect(savePromptVoice).toHaveBeenLastCalledWith(true);
      expect(recognizer.start).not.toHaveBeenCalled();

      await startRecording();
      expect(recognizer.start).toHaveBeenCalledTimes(1);
      expect(recognizer.start).toHaveBeenCalledWith(
        expect.objectContaining({
          continuous: true,
          interimResults: true,
          iosCategory: { category: 'playAndRecord', categoryOptions: ['defaultToSpeaker', 'mixWithOthers'], mode: 'videoRecording' },
        }),
      );
      expect(recognizer.start.mock.calls[0][0]).not.toHaveProperty('recordingOptions');
      expect(screen.getByTestId('record-voice-progress', { includeHiddenElements: true })).toBeOnTheScreen();

      await stopRecording();
      expect(recognizer.abort).toHaveBeenCalled();
    });

    test('줄의 말(lang)이 있으면 그 말로 알아듣는다', async () => {
      loadPromptVoice.mockResolvedValueOnce(true);
      mockParams = { mode: 'scene', from: 'card' };
      setRecordScript({ ...SCENE, lines: [{ kind: 'dialogue', speaker: '햄릿', text: 'To be or not to be', mine: true, lang: 'en' }] });
      await render(<RecordVideoScreen />);
      await screen.findByLabelText('말하면 넘기기 · 켬');
      await startRecording();
      expect(recognizer.start).toHaveBeenCalledWith(expect.objectContaining({ lang: 'en-US' }));
    });

    test('지금 대사를 기준만큼 말하고 조용하면 다음 내 대사로 넘긴다 — 모자라면 기다린다', async () => {
      await openWithVoice();
      jest.useFakeTimers();
      await startRecording();

      await said('사느냐');
      await wait(5000);
      expect(screen.getByText('햄릿 · 내 대사 1/2')).toBeOnTheScreen();

      await said('사느냐 죽느냐');
      await wait(1000);
      // 새 글이 오면 처음부터 다시 잰다.
      await said('사느냐 죽느냐.', true);
      await wait(1000);
      expect(screen.getByText('햄릿 · 내 대사 1/2')).toBeOnTheScreen();
      await wait(1000);
      expect(screen.getByText('햄릿 · 내 대사 2/2')).toBeOnTheScreen();
      expect(logged('scene_prompt_next')).toEqual([{ how: 'voice' }]);

      // 다음 줄은 그 줄부터 다시 센다 — 앞 줄 글로 넘어가지 않는다.
      await said('사느냐 죽느냐. 그것이');
      await wait(3000);
      expect(screen.getByText('그것이 문제로다.')).toBeOnTheScreen();
      expect(logged('scene_prompt_next')).toEqual([{ how: 'voice' }]);
    });

    test('인식기 시작이 실패하면 끄고 한 줄 알리며, 화면 누르기는 그대로 넘긴다', async () => {
      await openWithVoice();
      recognizer.start.mockImplementation(() => {
        throw new Error('busy');
      });
      await startRecording();
      expect(await screen.findByText(FAIL)).toBeOnTheScreen();
      expect(screen.getByLabelText('말하면 넘기기 · 끔')).toBeOnTheScreen();
      expect(savePromptVoice).toHaveBeenLastCalledWith(false);
      expect(logged('scene_prompt_voice_off')).toEqual([expect.objectContaining({ code: 'start_failed' })]);

      expect(await swipe(0)).toEqual({ onTouch: true, onMove: false });
      expect(screen.getByText('햄릿 · 내 대사 2/2')).toBeOnTheScreen();
      expect(mockCamera.stopRecording).not.toHaveBeenCalled();
    });

    test('말 없음은 다시 듣고, 그 밖의 오류는 끄고 알린다', async () => {
      await openWithVoice();
      await startRecording();
      await emit('error', { error: 'no-speech' });
      await emit('end');
      expect(recognizer.start).toHaveBeenCalledTimes(2);
      expect(screen.queryByText(FAIL)).not.toBeOnTheScreen();

      await emit('error', { error: 'audio-capture', message: 'busy' });
      expect(await screen.findByText(FAIL)).toBeOnTheScreen();
      expect(recognizer.abort).toHaveBeenCalled();
      expect(screen.getByLabelText('말하면 넘기기 · 끔')).toBeOnTheScreen();
    });

    test('안드로이드에서 녹화 중 8초 동안 결과가 하나도 없으면 끄고 알린다 — 녹화는 계속된다', async () => {
      jest.replaceProperty(Platform, 'OS', 'android');
      await openWithVoice();
      jest.useFakeTimers();
      await startRecording();
      await wait(7900);
      expect(screen.queryByText(FAIL)).not.toBeOnTheScreen();
      await wait(200);
      expect(screen.getByText(FAIL)).toBeOnTheScreen();
      expect(logged('scene_prompt_voice_off')).toEqual([expect.objectContaining({ code: 'no_result', platform: 'android' })]);
      expect(screen.getByLabelText('촬영 종료')).toBeOnTheScreen();
    });

    test('인식기를 쓸 수 없는 기기면 켜지지 않고 알린다', async () => {
      recognizer.isRecognitionAvailable.mockReturnValueOnce(false);
      await openScene();
      await fireEvent.press(await screen.findByLabelText('말하면 넘기기 · 끔'));
      expect(await screen.findByText(FAIL)).toBeOnTheScreen();
      expect(screen.getByLabelText('말하면 넘기기 · 끔')).toBeOnTheScreen();
    });
  });
});
