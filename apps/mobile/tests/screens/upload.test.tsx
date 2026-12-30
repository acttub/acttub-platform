import AsyncStorage from '@react-native-async-storage/async-storage';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import * as ImagePicker from 'expo-image-picker';
import { useVideoPlayer } from 'expo-video';

import UploadScreen from '@/app/upload';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { ApiError } from '@/lib/api-request';
import {
  confirmedVideoFor,
  flushLibraryUploads,
  onLibraryChange,
  pendingLibraryUploads,
  removePendingUpload,
  saveRecordingToLibrary,
} from '@/lib/library/library-runner';
import { setPickedVideo, takePickedVideo } from '@/lib/practice/picked-video';
import { setFirstTimeState } from '@/lib/practice/first-time';
import { setContinueOrigin } from '@/lib/practice/session-state';

const mockRouter = { dismissTo: jest.fn(), push: jest.fn(), replace: jest.fn(), back: jest.fn() };
let mockParams: Record<string, string> = {};
let mockFocusEffect: () => void = () => undefined;
const mockPlayer = { pause: jest.fn(), addListener: jest.fn(() => ({ remove: jest.fn() })), loop: true };

const mockScreenGesture: Array<boolean | undefined> = [];
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  const { Text } = require('react-native');
  return {
    Stack: {
      Screen: ({ options }: { options?: { title?: string; gestureEnabled?: boolean; headerRight?: () => React.ReactNode } }) => (
        <>
          {(mockScreenGesture.push(options?.gestureEnabled), null)}
          <Text>{options?.title}</Text>
          {options?.headerRight?.()}
        </>
      ),
    },
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void) => {
      mockFocusEffect = effect;
      useEffect(effect, [effect]);
    },
  };
});
jest.mock('expo-router/react-navigation', () => ({ useIsFocused: () => true, usePreventRemove: jest.fn() }));
jest.mock('expo-video', () => ({
  useVideoPlayer: jest.fn((_source: unknown, setup?: (p: unknown) => void) => {
    setup?.(mockPlayer);
    return mockPlayer;
  }),
  VideoView: () => null,
}));
jest.mock('expo-image-picker', () => ({ launchImageLibraryAsync: jest.fn() }));
jest.mock('@/lib/challenge/share-native', () => ({ saveVideoToLibrary: jest.fn(async () => undefined) }));
import { saveVideoToLibrary } from '@/lib/challenge/share-native';
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: { id: 'u1' } }) }));
jest.mock('@/lib/notifications', () => ({ scheduleUploadLaterReminder: jest.fn().mockResolvedValue('scheduled') }));
import { scheduleUploadLaterReminder } from '@/lib/notifications';
jest.mock('@/lib/api', () => ({
  api: {
    getVideo: jest.fn(), createPractice: jest.fn(), continuePractice: jest.fn(), getPracticeGroup: jest.fn(),
    createVideoIntent: jest.fn(), startUploadToUrl: jest.fn(), completeVideoIntent: jest.fn(),
  },
}));
// 「광고 보고 1회 더」는 광고 단위·플랫폼에 묶여 있어, 광고를 다 본 것처럼 onRewarded 를 부르는 버튼으로 바꾼다.
// 확인창 자체는 tests/components/coaching-limit-sheet.test.tsx 가 본다.
jest.mock('@/components/pro-ui', () => {
  const { Pressable, Text } = require('react-native');
  return {
    ...jest.requireActual('@/components/pro-ui'),
    CoachingLimitSheet: ({ visible, onRewarded }: { visible: boolean; onRewarded?: () => void }) =>
      visible ? (
        <Pressable accessibilityRole="button" onPress={onRewarded}>
          <Text>광고 다 봄</Text>
        </Pressable>
      ) : null,
  };
});
jest.mock('@/lib/library/library-runner', () => {
  const listeners = new Set<() => void>();
  return {
    confirmedVideoFor: jest.fn(() => null),
    flushLibraryUploads: jest.fn(async () => undefined),
    onLibraryChange: jest.fn((fn: () => void) => {
      listeners.add(fn);
      return () => listeners.delete(fn);
    }),
    pendingLibraryUploads: jest.fn(async () => []),
    saveRecordingToLibrary: jest.fn(),
    removePendingUpload: jest.fn(async () => undefined),
    __emit: () => listeners.forEach((fn) => fn()),
  };
});

async function returnWithPicked(video: Parameters<typeof setPickedVideo>[0]) {
  setPickedVideo(video);
  await act(async () => mockFocusEffect());
}

const emitLibraryChange = () => (jest.requireMock('@/lib/library/library-runner') as { __emit: () => void }).__emit();
const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name).map(([, p]) => p);

const serverError = (status: number, code?: string) => new ApiError(status, '서버 오류', code ?? 'unknown_error', code);

const RIGHTS = '본인이 촬영·업로드할 권리가 있고, 영상에 나오는 다른 사람의 촬영·처리 동의를 받았으며, 대본·음원·영상의 저작권과 초상권을 침해하지 않습니다.';

beforeEach(async () => {
  jest.clearAllMocks();
  // 권리 체크 기억(SOMA-984)이 테스트 사이에 남지 않게 비운다.
  await AsyncStorage.clear();
  mockParams = {};
  takePickedVideo();
  setContinueOrigin(null);
  (confirmedVideoFor as jest.Mock).mockReturnValue(null);
  (pendingLibraryUploads as jest.Mock).mockResolvedValue([]);
  (api.getVideo as jest.Mock).mockResolvedValue({ id: 'v1', playback_url: 'https://play/v1' });
  (api.createPractice as jest.Mock).mockResolvedValue({ id: 'p1', ordinal: 1 });
  (api.continuePractice as jest.Mock).mockResolvedValue({ id: 'p2', ordinal: 2 });
});

async function renderWithSavedVideo() {
  setPickedVideo({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: 12_000 });
  await render(<UploadScreen />);
  await waitFor(() => expect(useVideoPlayer).toHaveBeenLastCalledWith('https://play/v1', expect.any(Function)));
}

// 선택 규칙 — 목적을 고른 뒤 「다음」을 눌러야 영상 단계로 넘어간다.
async function toSourceStep(purpose = '평가 받기') {
  await fireEvent.press(screen.getByRole('radio', { name: purpose }));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('영상이 어디 있어요?')).toBeOnTheScreen();
}

// 영상 단계에서 길(지금 찍기·갤러리)을 고르고 권리를 체크한 뒤 「질문 받기」를 누른다.
async function pickSource(name: string) {
  await fireEvent.press(screen.getByRole('radio', { name }));
  await ensureRights();
  await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
}

async function ensureRights() {
  if (!screen.getByRole('checkbox').props.accessibilityState?.checked) await fireEvent.press(screen.getByText(RIGHTS));
}

async function checkRightsAndStart() {
  await ensureRights();
  await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
}

// 탭바를 숨긴 첫 사용자만 설정으로 가는 길이 없다 — 연습을 해서 탭바가 보이면 머리의 설정 버튼을 두지 않는다(SOMA-849).
describe('머리 설정 버튼', () => {
  afterEach(() => act(() => setFirstTimeState('unknown')));

  test('첫 사용자라 탭바가 숨으면 설정 버튼을 두고, 누르면 설정으로 간다', async () => {
    setFirstTimeState('first');
    await render(<UploadScreen />);

    await fireEvent.press(screen.getByRole('button', { name: '설정' }));
    expect(mockRouter.push).toHaveBeenCalledWith('/settings');
  });

  test('연습을 해서(또는 아직 몰라서) 탭바가 보이면 설정 버튼이 없다', async () => {
    setFirstTimeState('practiced');
    await render(<UploadScreen />);
    expect(screen.queryByRole('button', { name: '설정' })).not.toBeOnTheScreen();

    await act(async () => setFirstTimeState('unknown'));
    expect(screen.queryByRole('button', { name: '설정' })).not.toBeOnTheScreen();
  });
});

describe('영상을 고르기 전', () => {
  test('막힌 곳 풀기를 고르고 영상 없이 말로를 누르면 막힌 곳 풀기로 바로 말로 코칭을 시작한다(SOMA-1237)', async () => {
    await render(<UploadScreen />);
    await toSourceStep('막힌 곳 풀기');
    await fireEvent.press(screen.getByRole('radio', { name: /영상 없이 말로/ }));
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/coach'));
    expect(api.createPractice).toHaveBeenCalledWith({ request_id: expect.any(String), session_purpose: 'stuck' });
  });

  test('세션 목적부터 묻고, 목적을 고르고 다음을 누르면 영상 고르기로 간다 — 나가면 영상 없이 나갔다고 센다', async () => {
    const view = await render(<UploadScreen />);

    expect(screen.getByText('오늘은 어떤 도움이 필요해요?')).toBeOnTheScreen();
    // 단계는 목적 · 영상 둘이고, 다른 단계 화면처럼 StepHeader(뒤로 · 「1 / 2」 · 진행 막대)로 보인다(SOMA-1065).
    expect(screen.getByText('1 / 2')).toBeOnTheScreen();
    expect(screen.getByRole('progressbar')).toHaveProp('accessibilityValue', { min: 0, max: 2, now: 1 });
    // 첫 항목(평가 받기)을 미리 골라 둔다(UX 가이드 5절, 10/28) — 「다음」이 처음부터 켜져 있다.
    expect(screen.getByRole('radio', { name: '평가 받기' })).toBeSelected();
    await toSourceStep();
    expect(screen.getByText('2 / 2')).toBeOnTheScreen();
    // 영상 단계 맨 아래에 권리 체크와 시작 버튼이 있다 — 영상이 없으면 막혀 있다.
    expect(screen.getByRole('checkbox')).not.toBeChecked();
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    expect(logged('practice_start_blocked')).toEqual([{ reason: 'no_video' }]);
    expect(api.createPractice).not.toHaveBeenCalled();

    await view.unmount();
    expect(logged('practice_upload_exit')).toEqual([
      { stage: 'no_video', source: 'none', rights: 'off', blocked_taps: 1, stay_s: 0 },
    ]);
  });

  test('전에 찍은 영상을 고르면 권리 체크 없이도 목록을 열고, 고른 영상을 들고 돌아온다', async () => {
    await render(<UploadScreen />);
    await toSourceStep();
    await fireEvent.press(screen.getByRole('radio', { name: '전에 찍은 영상' }));
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/past-videos');

    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: 12_000 });
    await waitFor(() => expect(useVideoPlayer).toHaveBeenLastCalledWith('https://play/v1', expect.any(Function)));
    expect(logged('practice_video_picked')).toEqual([expect.objectContaining({ source: 'library' })]);
    expect(takePickedVideo()).toBeNull();
  });

  test('첫 코칭에는 전에 찍은 영상이 없다 — 찍은 것이 아직 없다', async () => {
    mockParams = { first: '1' };
    await render(<UploadScreen />);
    expect(screen.getByRole('radio', { name: '지금 찍기' })).toBeOnTheScreen();
    expect(screen.queryByRole('radio', { name: '전에 찍은 영상' })).not.toBeOnTheScreen();
  });

  test('지금 찍기는 바로 카메라로 간다', async () => {
    await render(<UploadScreen />);
    await toSourceStep();

    await pickSource('지금 찍기');
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/record-video', params: { mode: 'ai' } });
  });

  test('첫 코칭이어도 단계마다 「처음이면 ~를 누르세요」를 반복하지 않고, (10/20 피드백)', async () => {
    await render(<UploadScreen />);
    expect(screen.queryByText('처음이면 「평가 받기」를 누르세요.')).not.toBeOnTheScreen();
    await toSourceStep();
    expect(screen.queryByText('처음이면 「지금 찍기」를 누르세요.')).not.toBeOnTheScreen();
    await pickSource('지금 찍기');
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/record-video', params: { mode: 'ai' } });
    // 영상을 고르고 와도 같은 안내를 반복하지 않는다.
    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: 'file:///v1.mp4', playbackUrl: null, durationMs: 2_000, source: 'record' });
    expect(screen.queryByText('맨 아래 체크를 누른 뒤 「질문 받기」를 누르세요.')).not.toBeOnTheScreen();
  });

  test('머리의 뒤로는 화면 나가기로 보낸다 — 영상 단계면 막아 둔 나가기가 목적 단계로 돌린다', async () => {
    await render(<UploadScreen />);
    await toSourceStep();
    await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
    expect(mockRouter.back).toHaveBeenCalledTimes(1);
  });

  test('영상 없이 뒤로 가면 이유를 묻지 않고 목적 단계로 돌아간다(11/2)', async () => {
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    await render(<UploadScreen />);
    expect(preventRemove).toHaveBeenLastCalledWith(false, expect.any(Function));
    expect(mockScreenGesture[mockScreenGesture.length - 1]).toBe(true);
    await toSourceStep();
    expect(preventRemove).toHaveBeenLastCalledWith(true, expect.any(Function));
    // 뒤로 가기를 JS 가 받는 동안은 iOS 밀어서 나가기를 꺼 아래 화면이 비치지 않게 한다(SOMA-966).
    expect(mockScreenGesture[mockScreenGesture.length - 1]).toBe(false);
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    expect(screen.queryByText('이유에 맞는 방법이 있어요.')).not.toBeOnTheScreen();
    expect(screen.getByText('오늘은 어떤 도움이 필요해요?')).toBeOnTheScreen();
  });

  test('영상 다시 선택에서도 전에 찍은 영상을 고를 수 있다', async () => {
    await renderWithSavedVideo();
    await fireEvent.press(screen.getByText('영상 다시 선택'));
    const dismissed = screen.container.queryAll((node) => typeof node.props.onDismiss === 'function')[0].props.onDismiss as () => void;
    await fireEvent.press(screen.getByRole('button', { name: '전에 찍은 영상' }));
    await act(async () => dismissed());
    await waitFor(() => expect(mockRouter.push).toHaveBeenLastCalledWith('/past-videos'));
  });

  test('고른 영상의 영상 다시 선택을 누르면 시트가 뜨고, 촬영을 고르면 시트가 닫힌 뒤 카메라로 간다', async () => {
    await renderWithSavedVideo();

    await fireEvent.press(screen.getByText('영상 다시 선택'));
    const dismissed = screen.container.queryAll((node) => typeof node.props.onDismiss === 'function')[0].props.onDismiss as () => void;
    await fireEvent.press(screen.getByRole('button', { name: '촬영하기' }));
    expect(mockRouter.push).not.toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai' } });
    await act(async () => dismissed());
    await waitFor(() =>
      expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/record-video', params: { mode: 'ai' } }),
    );
    expect(screen.queryByRole('button', { name: '촬영하기' })).not.toBeOnTheScreen();
  });
});

describe('첫 코칭(코칭 탭 「처음」에서 옴, SOMA-984)', () => {
  test('영상 없이 말로를 고르면 권리 체크 없이 목적을 다시 묻지 않고 바로 말로 코칭을 시작한다 — 평가 받기는 고민 상담으로(SOMA-1237)', async () => {
    mockParams = { first: '1' };
    const view = await render(<UploadScreen />);
    expect(screen.getByRole('checkbox')).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('radio', { name: /영상 없이 말로/ }));
    expect(screen.queryByRole('checkbox')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/coach'));
    expect(api.createPractice).toHaveBeenCalledWith({ request_id: expect.any(String), session_purpose: 'concern' });
    await view.unmount();
    expect(logged('practice_upload_exit')).toEqual([]);
  });

  test('목적을 묻지 않고 영상 고르기부터 열고, 단계 표시가 없다', async () => {
    mockParams = { first: '1' };
    await render(<UploadScreen />);
    expect(screen.getByText('영상이 어디 있어요?')).toBeOnTheScreen();
    expect(screen.queryByText('오늘은 어떤 도움이 필요해요?')).not.toBeOnTheScreen();
    expect(screen.queryByRole('progressbar')).not.toBeOnTheScreen();
  });

  test('영상을 골라도 연습 제목 팝업 없이 기본 목적(평가 받기)으로 시작한다', async () => {
    mockParams = { first: '1' };
    await renderWithSavedVideo();
    await checkRightsAndStart();
    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    expect(screen.queryByText('연습 제목')).not.toBeOnTheScreen();
    const body = (api.createPractice as jest.Mock).mock.calls[0][0];
    expect(body).not.toHaveProperty('title');
    expect(body).toMatchObject({ video_id: 'v1', blockage: { category: '그 외', detail: '그 외', note: null } });
  });

  test('영상 없이 뒤로 가면 망설임 페이지를 묻지 않고 화면을 닫게 둔다(11/2)', async () => {
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    mockParams = { first: '1' };
    await render(<UploadScreen />);
    expect(preventRemove).toHaveBeenLastCalledWith(false, expect.any(Function));
    expect(screen.queryByText('이유에 맞는 방법이 있어요.')).not.toBeOnTheScreen();
  });

  test('기기에 남은 권리 동의가 늦게 와도 직접 푼 체크는 덮지 않는다', async () => {
    let resolve!: (v: string) => void;
    jest.mocked(AsyncStorage.getItem).mockReturnValueOnce(new Promise((r) => { resolve = r; }));
    await render(<UploadScreen />);
    await toSourceStep();
    await fireEvent.press(screen.getByText(RIGHTS));
    await fireEvent.press(screen.getByText(RIGHTS));
    await act(async () => resolve('1'));
    expect(screen.getByRole('checkbox')).not.toBeChecked();
  });

  test('한 번 동의하고 시작하면 다음 새 연습은 권리 체크가 켜진 채로 열린다', async () => {
    const first = await render(<UploadScreen />);
    await toSourceStep();
    expect(screen.getByRole('checkbox')).not.toBeChecked();
    await first.unmount();

    await renderWithSavedVideo();
    await checkRightsAndStart();
    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    await waitFor(async () => expect(await AsyncStorage.getItem('acttub.practice.rightsAgreed:u1')).toBe('1'));
    await screen.unmount();

    await render(<UploadScreen />);
    await toSourceStep();
    await waitFor(() => expect(screen.getByRole('checkbox')).toBeChecked());
  });
});

describe('영상 없이 말로 시작이 막힐 때(SOMA-1237)', () => {
  async function pressTalk(purpose: string) {
    const view = await render(<UploadScreen />);
    await toSourceStep(purpose);
    await fireEvent.press(screen.getByRole('radio', { name: /영상 없이 말로/ }));
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    return view;
  }
  const sentBodies = () => (api.createPractice as jest.Mock).mock.calls.map(([body]) => body);

  test('무료 한도면 한도 확인창을 띄우고, 광고로 1회를 받으면 같은 요청 id로 다시 시작한다', async () => {
    (api.createPractice as jest.Mock)
      .mockRejectedValueOnce(serverError(429, 'free_daily_coaching_limit'))
      .mockResolvedValueOnce({ id: 'p1', root_id: 'p1', ordinal: 1 });
    await pressTalk('인물 이해하기');

    await fireEvent.press(await screen.findByRole('button', { name: '광고 다 봄' }));
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/coach'));
    const [first, second] = sentBodies();
    expect(second).toEqual(first);
    expect(first).toEqual({ request_id: expect.any(String), session_purpose: 'character' });
    expect(screen.queryByRole('button', { name: '광고 다 봄' })).not.toBeOnTheScreen();
  });

  test('연결이 끊기면 알리고, 다시 누르면 같은 요청 id로 보낸다', async () => {
    (api.createPractice as jest.Mock)
      .mockRejectedValueOnce(serverError(503))
      .mockResolvedValueOnce({ id: 'p1', root_id: 'p1', ordinal: 1 });
    await pressTalk('평가 받기');

    expect(await screen.findByText('연결이 끊겼어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith('/coach'));
    const [first, second] = sentBodies();
    expect(second).toEqual(first);
    expect(first.session_purpose).toBe('concern');
  });

  test('그 밖의 실패는 다시 누르라고 알리고 머문다', async () => {
    (api.createPractice as jest.Mock).mockRejectedValue(serverError(400, 'bad_request'));
    await pressTalk('인물 이해하기');

    expect(await screen.findByText('코칭을 시작하지 못했어요. 다시 눌러 주세요.')).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '질문 받기' })).toBeOnTheScreen();
  });

  test('영상으로 시작하다 무료 한도에 걸려도 광고 뒤 같은 영상·요청 id로 다시 시작한다', async () => {
    (api.createPractice as jest.Mock)
      .mockRejectedValueOnce(serverError(429, 'free_daily_coaching_limit'))
      .mockResolvedValueOnce({ id: 'p1', ordinal: 1 });
    await renderWithSavedVideo();
    await checkRightsAndStart();

    await fireEvent.press(await screen.findByRole('button', { name: '광고 다 봄' }));
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalled());
    const [first, second] = sentBodies();
    expect(second).toEqual(first);
    expect(first.video_id).toBe('v1');
  });
});

describe('갤러리에서 고르기', () => {
  async function pickFromGallery() {
    await toSourceStep();
    await pickSource('갤러리에서 고르기');
    await waitFor(() => expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalled());
  }

  test('고른 영상을 보관함 큐에 넣고, 올라가는 동안 질문 받기를 막고 업로드를 다시 민다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({
      canceled: false,
      assets: [{ uri: 'file:///g.mov', duration: 42_000.4 }],
    });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({
      kind: 'queued',
      entry: { id: 'pend-1', uri: 'file:///doc/g.mov' },
    });
    await render(<UploadScreen />);
    await pickFromGallery();

    // 영상 옆 상태와 질문 받기 버튼이 함께 「올리는 중…」이다.
    expect(await screen.findAllByText('올리는 중…')).toHaveLength(2);
    expect(saveRecordingToLibrary).toHaveBeenCalledWith({ uri: 'file:///g.mov', durationMs: 42_000, owner: 'u1', faceMosaic: false });
    // 이 화면은 보관함에 넣기만 한다. 자리 받기·파일 올리기·마무리는 큐가 한다.
    expect(api.createVideoIntent).not.toHaveBeenCalled();
    expect(api.startUploadToUrl).not.toHaveBeenCalled();
    expect(api.completeVideoIntent).not.toHaveBeenCalled();
    expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalledWith({ mediaTypes: ['videos'], allowsEditing: false, preferredAssetRepresentationMode: 'current' });
    expect(useVideoPlayer).toHaveBeenLastCalledWith('file:///doc/g.mov', expect.any(Function));
    expect(mockPlayer.pause).toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '올리는 중…' })).toBeOnTheScreen();
    expect(screen.getByText('영상을 아직 올리는 중이에요. 잠시 뒤에 다시 눌러 주세요.')).toBeOnTheScreen();
    expect(logged('practice_video_picked')).toEqual([{ source: 'gallery', needs_upload: 'yes', length: '30_60s' }]);

    // 권리 체크를 풀고 누르면 막힌 이유를 세고 업로드를 다시 민다.
    await fireEvent.press(screen.getByText(RIGHTS));
    await fireEvent.press(screen.getByRole('button', { name: '올리는 중…' }));
    expect(flushLibraryUploads).toHaveBeenCalledWith('u1');
    expect(logged('practice_start_blocked')).toEqual([{ reason: 'uploading' }]);
    expect(api.createPractice).not.toHaveBeenCalled();
    // 체크한 채 누르면 「영상을 올리고 있어요」 한 장으로 기다린다.
    await fireEvent.press(screen.getByText(RIGHTS));
    await fireEvent.press(screen.getByRole('button', { name: '올리는 중…' }));
    expect(await screen.findByText('영상을 올리고 있어요')).toBeOnTheScreen();
    expect(screen.getByText('영상 길이에 따라 1분쯤 걸려요.')).toBeOnTheScreen();
    expect(screen.getByText('화면을 나가도 영상은 계속 올라가요')).toBeOnTheScreen();
    expect(screen.getByText('홈에서 올라가는 모습을 이어서 볼 수 있어요.')).toBeOnTheScreen();
    // 머리의 뒤로 말고는 버튼 없이, 업로드 진행 막대 없이 기다린다. 올리던 영상을 버리는 길도 없다(10-27).
    expect(screen.queryAllByRole('button').map((b) => b.props.accessibilityLabel)).toEqual(['뒤로']);
    expect(screen.getAllByRole('progressbar')).toHaveLength(1);
    // 뒤로 가면 기다리는 업로드로 남기고 홈으로 간다(기다리는 업로드 카드가 홈에 있다) — 탭 묶음을 하나 더 쌓지 않는다(SOMA-853).
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    expect(preventRemove).toHaveBeenLastCalledWith(true, expect.any(Function));
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)'));
    expect(JSON.parse((await AsyncStorage.getItem('acttub.waitingUpload:u1')) as string)).toMatchObject({ owner: 'u1', pendingId: 'pend-1', blockage: { category: '그 외' } });
    expect(removePendingUpload).not.toHaveBeenCalled();
  });

  test('올리기가 끊겨 실패 한 장이 뜨면 「나중에 할게요」는 영상을 버리지 않고 뒤로 가기와 같이 홈으로 나간다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov' }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'queued', entry: { id: 'pend-1', uri: 'file:///doc/g.mov' } });
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([{ id: 'pend-1', status: 'queued', lastError: 'NetworkError' }]);
    await render(<UploadScreen />);
    await pickFromGallery();
    await fireEvent.press(await screen.findByRole('button', { name: '다시 올리기' }));
    expect(flushLibraryUploads).toHaveBeenCalledWith('u1');

    expect(await screen.findByText('영상을 다 올리지 못했어요')).toBeOnTheScreen();
    expect(screen.getAllByRole('button').map((b) => b.props.accessibilityLabel)).toEqual(['뒤로', '나중에 할게요', '다시 올리기']);
    await fireEvent.press(screen.getByText('나중에 할게요'));
    await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)'));
    expect(removePendingUpload).not.toHaveBeenCalled();
  });

  test('기다리던 영상이 너무 크면 「다시 올리기」 대신 다른 영상을 고르게 한다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov' }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'queued', entry: { id: 'pend-1', uri: 'file:///doc/g.mov' } });
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([{ id: 'pend-1', status: 'queued', lastError: 'NetworkError' }]);
    await render(<UploadScreen />);
    await pickFromGallery();
    await fireEvent.press(await screen.findByRole('button', { name: '다시 올리기' }));
    expect(await screen.findByText('영상을 다 올리지 못했어요')).toBeOnTheScreen();
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([{ id: 'pend-1', status: 'failed', lastError: 'video_too_large' }]);
    await act(async () => emitLibraryChange());

    expect(await screen.findByText('다른 영상 고르기')).toBeOnTheScreen();
    expect(screen.queryByText('다시 올리기')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByText('다른 영상 고르기'));
    await waitFor(() => expect(removePendingUpload).toHaveBeenCalledWith('pend-1'));
    expect(screen.queryByText('영상을 올리고 있어요')).not.toBeOnTheScreen();
  });

  test('올리기가 멈췄으면 까닭과 함께 버튼이 「다시 올리기」가 된다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov' }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'queued', entry: { id: 'pend-1', uri: 'file:///doc/g.mov' } });
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([{ id: 'pend-1', status: 'queued', lastError: 'NetworkError' }]);
    await render(<UploadScreen />);
    await pickFromGallery();

    expect(await screen.findByRole('button', { name: '다시 올리기' })).toBeOnTheScreen();
    expect(screen.getByText('올리기 실패')).toBeOnTheScreen();
    expect(pendingLibraryUploads).toHaveBeenCalledWith('u1');
  });

  test('올리기 상태를 못 읽어도 올리는 중으로 둔다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov' }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'queued', entry: { id: 'pend-1', uri: 'file:///doc/g.mov' } });
    (pendingLibraryUploads as jest.Mock).mockRejectedValue(new Error('storage'));
    await render(<UploadScreen />);
    await pickFromGallery();

    expect(await screen.findByText('영상을 아직 올리는 중이에요. 잠시 뒤에 다시 눌러 주세요.')).toBeOnTheScreen();
  });

  test('올리던 영상이 확정되면 질문 받기를 열고 기다린 시간을 센다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov' }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'queued', entry: { id: 'pend-1', uri: 'file:///doc/g.mov' } });
    await render(<UploadScreen />);
    await pickFromGallery();
    await screen.findByRole('button', { name: '올리는 중…' });

    (confirmedVideoFor as jest.Mock).mockImplementation((id: string) => (id === 'pend-1' ? 'v9' : null));
    await act(async () => emitLibraryChange());

    expect(await screen.findByText('저장했어요')).toBeOnTheScreen();
    expect(logged('practice_video_ready')).toEqual([{ source: 'gallery', wait_s: 0 }]);
    await checkRightsAndStart();
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'p1' } }));
    expect((api.createPractice as jest.Mock).mock.calls[0][0].video_id).toBe('v9');
  });

  test('너무 긴 영상은 큐에 넣지 않고 알린다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: false, assets: [{ uri: 'file:///g.mov', duration: 400_000 }] });
    (saveRecordingToLibrary as jest.Mock).mockResolvedValue({ kind: 'rejected', code: 'video_too_long' });
    await render(<UploadScreen />);
    await pickFromGallery();

    expect(await screen.findByText('5분까지 올릴 수 있어요. 더 짧은 영상을 골라 주세요.')).toBeOnTheScreen();
    // 영상 고르기 단계에 그대로 머문다.
    expect(screen.getByText('영상이 어디 있어요?')).toBeOnTheScreen();
    expect(logged('practice_video_picked')).toEqual([]);
  });

  test('선택 창을 닫으면 아무것도 바뀌지 않는다', async () => {
    (ImagePicker.launchImageLibraryAsync as jest.Mock).mockResolvedValue({ canceled: true, assets: [] });
    await render(<UploadScreen />);
    await pickFromGallery();

    expect(saveRecordingToLibrary).not.toHaveBeenCalled();
    expect(screen.getByText('영상이 어디 있어요?')).toBeOnTheScreen();
    expect(logged('practice_video_picked')).toEqual([]);
  });
});

describe('보관함에서 고른 영상으로 시작', () => {
  test('재생 주소를 받아 미리보기를 채우고, 권리를 체크하면 회차를 만들어 액티 화면(분석 대기)으로 간다', async () => {
    await renderWithSavedVideo();

    expect(screen.getByText('저장했어요')).toBeOnTheScreen();
    expect(api.getVideo).toHaveBeenCalledWith('v1');
    expect(logged('practice_video_picked')).toEqual([{ source: 'library', needs_upload: 'no', length: '10_30s' }]);

    await fireEvent.press(screen.getByText('영상 다시 선택'));
    expect(screen.queryByRole('button', { name: '보관함에서 고르기' })).not.toBeOnTheScreen();
    expect(screen.getByText('권리 확인에 체크해주세요')).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('button', { name: '질문 받기' }));
    expect(logged('practice_start_blocked')).toEqual([{ reason: 'rights' }]);

    // 장면 칸(상황·인물·원하는 것)은 없다 — 영상과 권리 체크만으로 시작한다(SOMA-778).
    expect(screen.queryAllByPlaceholderText(/^예: /)).toHaveLength(0);
    await checkRightsAndStart();

    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'p1' } }));
    expect(logged('practice_rights_toggle')).toEqual([{ checked: 'on' }]);
    expect(api.createPractice).toHaveBeenCalledWith({
      request_id: expect.any(String),
      video_id: 'v1',
      scene: { situation: '', character: '', goal: '' },
      blockage: { category: '그 외', detail: '그 외', note: null },
    });
    expect(logged('practice_start')).toEqual([{ ordinal: 1, continued: false }]);
  });

  test('막힌 곳 풀기로 영상을 고르면 표현으로 보내고 404 뒤에도 같은 요청 번호를 쓴다', async () => {
    (api.createPractice as jest.Mock).mockRejectedValueOnce(serverError(404));
    await render(<UploadScreen />);
    await toSourceStep('막힌 곳 풀기');
    await returnWithPicked({ videoId: 'v2', pendingId: null, uri: 'file:///v2.mp4', playbackUrl: null, durationMs: 8_000 });
    await checkRightsAndStart();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    await checkRightsAndStart();
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledTimes(1));
    const [[first], [retry]] = (api.createPractice as jest.Mock).mock.calls;
    expect(first).toMatchObject({ request_id: expect.any(String), video_id: 'v2', blockage: { category: '표현' } });
    expect(retry).toEqual(first);
  });

  test('세션 목적을 고르면 그 갈래로 막힌 곳을 보낸다 — 돌아가 다른 목적을 누르면 바꾼다', async () => {
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    await render(<UploadScreen />);
    await toSourceStep('막힌 곳 풀기');
    // 뒤로 가서 다른 목적을 고른다 — 고른 것만 선택돼 있다.
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    expect(screen.getByRole('radio', { name: '막힌 곳 풀기' })).toBeSelected();
    await toSourceStep('인물 이해하기');
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    expect(screen.getByRole('radio', { name: '인물 이해하기' })).toBeSelected();
    expect(screen.getByRole('radio', { name: '막힌 곳 풀기' })).not.toBeSelected();
    await toSourceStep('인물 이해하기');
    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: 'file:///v1.mp4', playbackUrl: null, durationMs: 2_000 });

    await checkRightsAndStart();
    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    expect((api.createPractice as jest.Mock).mock.calls[0][0].blockage).toMatchObject({ category: '분석', note: null });
  });

  test('보내는 동안 입력을 잠그고 두 번 눌러도 한 번만 보낸다', async () => {
    let resolve: (v: unknown) => void = () => undefined;
    (api.createPractice as jest.Mock).mockReturnValue(new Promise((r) => (resolve = r)));
    await renderWithSavedVideo();
    await fireEvent.press(screen.getByText(RIGHTS));
    const submit = screen.getByRole('button', { name: '질문 받기' });
    await fireEvent.press(submit);
    await fireEvent.press(submit);

    expect(await screen.findByText('보내는 중이에요. 잠시만 기다려 주세요.')).toBeOnTheScreen();
    expect(screen.getByRole('checkbox')).toBeDisabled();
    expect(api.createPractice).toHaveBeenCalledTimes(1);

    await act(async () => resolve({ id: 'p1', ordinal: 3 }));
    // 화면은 떠날 표시를 먼저 그리고 다음 틱에 옮긴다(leaveThen) — 옮김은 기다려서 본다.
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'p1' } }));
  });

  test('재생 주소를 기다려도 고른 영상이 보이고, 다음 영상을 고르면 앞의 늦은 응답은 버린다', async () => {
    let resolve!: (v: unknown) => void;
    (api.getVideo as jest.Mock).mockReturnValueOnce(new Promise((r) => { resolve = r; }));
    setPickedVideo({ videoId: 'slow', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    await render(<UploadScreen />);
    expect(api.getVideo).toHaveBeenCalledWith('slow');
    expect(useVideoPlayer).toHaveBeenLastCalledWith(null, expect.any(Function));
    expect(screen.getByText('저장했어요')).toBeOnTheScreen();
    expect(screen.getByText('영상 다시 선택')).toBeOnTheScreen();
    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    await act(async () => resolve({ id: 'slow', playback_url: 'https://play/slow' }));
    expect(useVideoPlayer).toHaveBeenLastCalledWith('https://play/v1', expect.any(Function));
    expect(useVideoPlayer).not.toHaveBeenCalledWith('https://play/slow', expect.any(Function));
  });

  test('목록에서 고른 영상의 재생 주소가 없으면 미리보기를 비운 채로 둔다', async () => {
    (api.getVideo as jest.Mock).mockResolvedValue({ id: 'v1', playback_url: null });
    setPickedVideo({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    await render(<UploadScreen />);
    await waitFor(() => expect(api.getVideo).toHaveBeenCalledWith('v1'));
    expect(useVideoPlayer).toHaveBeenLastCalledWith(null, expect.any(Function));
    expect(screen.getByText('저장했어요')).toBeOnTheScreen();
  });

  test('상세를 못 받아도 화면은 그대로다', async () => {
    (api.getVideo as jest.Mock).mockRejectedValue(new Error('down'));
    setPickedVideo({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    await render(<UploadScreen />);
    await waitFor(() => expect(api.getVideo).toHaveBeenCalled());
    expect(screen.getByText('저장했어요')).toBeOnTheScreen();
  });

  test('같은 영상을 다시 고르면 만료될 수 있는 재생 주소를 새로 받는다', async () => {
    await renderWithSavedVideo();
    (api.getVideo as jest.Mock).mockResolvedValueOnce({ id: 'v1', playback_url: 'https://play/new' });
    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: 12_000 });
    expect(api.getVideo).toHaveBeenCalledTimes(2);
    expect(useVideoPlayer).toHaveBeenLastCalledWith('https://play/new', expect.any(Function));
  });

  test('다른 영상의 상세가 늦게 오면 덮어쓰지 않는다', async () => {
    (api.getVideo as jest.Mock).mockResolvedValue({ id: 'other', playback_url: 'https://play/other' });
    setPickedVideo({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    await render(<UploadScreen />);
    await waitFor(() => expect(api.getVideo).toHaveBeenCalled());
    expect(useVideoPlayer).not.toHaveBeenCalledWith('https://play/other', expect.any(Function));
  });

  test('화면을 떠나면 상세 응답을 버린다', async () => {
    let resolve: (v: unknown) => void = () => undefined;
    (api.getVideo as jest.Mock).mockReturnValue(new Promise((r) => (resolve = r)));
    setPickedVideo({ videoId: 'v1', pendingId: null, uri: null, playbackUrl: null, durationMs: null });
    const view = await render(<UploadScreen />);
    await view.unmount();
    await act(async () => resolve({ id: 'v1', playback_url: 'https://play/v1' }));
    expect(useVideoPlayer).not.toHaveBeenCalledWith('https://play/v1', expect.any(Function));
  });
});

describe('시작이 실패하면', () => {
  test.each([
    ['영상이 이미 지워짐', serverError(422, 'video_not_ready'), '영상이 지워져 쓸 수 없어요. 다른 영상으로 새로 시작해 주세요.'],
    ['오늘 분석을 다 씀', serverError(429, 'guest_daily_analysis_limit'), '오늘 분석을 다 썼어요. 내일 다시 할 수 있어요.'],
    ['연결이 끊김', serverError(503), '연결이 끊겼어요. 잠시 뒤 다시 시도해 주세요.'],
    ['그 밖의 서버 오류', new ApiError(400, '잘못된 요청이에요'), '잘못된 요청이에요'],
  ])('%s: 알맞은 문구를 보여 주고 머문다', async (_name, error, message) => {
    (api.createPractice as jest.Mock).mockRejectedValue(error);
    await renderWithSavedVideo();
    await checkRightsAndStart();

    expect(await screen.findByText(message)).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '질문 받기' })).toBeOnTheScreen();
  });
});

describe('보내기 전에 화면이 먼저 막는 길이', () => {
  test('리딩에서 넘겨받은 장면이 300자를 넘으면 보내지 않는다', async () => {
    setContinueOrigin({ kind: 'reading', scene: { situation: '', character: '가'.repeat(301), goal: '' } });
    await renderWithSavedVideo();
    await checkRightsAndStart();

    expect(await screen.findByText('상황·인물·목표는 각각 300자까지 쓸 수 있어요.')).toBeOnTheScreen();
    expect(api.createPractice).not.toHaveBeenCalled();
  });

  test('준비 화면에 장면·연습 제목 칸이 없고, 영상을 고르면 가운데 팝업으로 연습 제목을 한 번 묻는다', async () => {
    await renderWithSavedVideo();
    expect(screen.queryByText('상황')).not.toBeOnTheScreen();
    expect(screen.queryByText('원하는 것')).not.toBeOnTheScreen();
    // 팝업은 촬영·사진 선택 창이 닫힌 뒤에 뜬다.
    expect(await screen.findByText('연습 제목')).toBeOnTheScreen();
    expect(screen.getByPlaceholderText('예: 카페 이별 장면 2차')).toBeOnTheScreen();
    expect(screen.getByText('비워 두면 노트 첫 줄이 제목이 돼요')).toBeOnTheScreen();
    await fireEvent.changeText(screen.getByPlaceholderText('예: 카페 이별 장면 2차'), '  카페 이별 장면 2차 ');
    await fireEvent.press(screen.getByRole('button', { name: '저장' }));
    await waitFor(() => expect(screen.queryByText('연습 제목')).not.toBeOnTheScreen());
    await checkRightsAndStart();

    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    expect((api.createPractice as jest.Mock).mock.calls[0][0]).toMatchObject({ title: '카페 이별 장면 2차' });
  });

  test('제목 팝업을 건너뛰면 시작 본문에 title 이 실리지 않는다', async () => {
    await renderWithSavedVideo();
    expect(await screen.findByText('연습 제목')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '건너뛰기' }));
    await waitFor(() => expect(screen.queryByText('연습 제목')).not.toBeOnTheScreen());
    await checkRightsAndStart();

    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    expect((api.createPractice as jest.Mock).mock.calls[0][0]).not.toHaveProperty('title');
  });
});

describe('다음 테이크', () => {
  test('리딩에서 넘어오면 대본의 장면을 화면 없이 그대로 실어 새 연습을 만든다', async () => {
    setContinueOrigin({ kind: 'reading', scene: { situation: '카페', character: '서연', goal: '붙잡지 않게' } });
    await renderWithSavedVideo();

    expect(screen.getByText('새 연습')).toBeOnTheScreen();
    expect(screen.queryByText('카페')).not.toBeOnTheScreen();
    await checkRightsAndStart();

    await waitFor(() => expect(api.createPractice).toHaveBeenCalled());
    expect((api.createPractice as jest.Mock).mock.calls[0][0].scene).toEqual({ situation: '카페', character: '서연', goal: '붙잡지 않게' });
  });

  test('기록에서 이어오면 남아 있던 영상을 버리고 영상 고르기부터 한다', async () => {
    setPickedVideo({ videoId: 'stale', pendingId: null, uri: 'file:///stale.mp4', playbackUrl: null, durationMs: null });
    setContinueOrigin({ kind: 'group', rootId: 'r1', practiceId: 'p0' });
    await render(<UploadScreen />);

    expect(screen.getByText('다음 테이크 찍기')).toBeOnTheScreen();
    expect(useVideoPlayer).not.toHaveBeenCalledWith('file:///stale.mp4', expect.any(Function));
    await toSourceStep();
    // 다음 테이크는 영상으로 잇는 일이라 영상 없이 말로는 두지 않는다(SOMA-1237).
    expect(screen.queryByRole('radio', { name: /영상 없이 말로/ })).not.toBeOnTheScreen();
  });

  async function startNextTake() {
    setContinueOrigin({ kind: 'group', rootId: 'r1', practiceId: 'p0' });
    (api.continuePractice as jest.Mock).mockRejectedValue(serverError(409, 'practice_in_progress'));
    await render(<UploadScreen />);
    await returnWithPicked({ videoId: 'v1', pendingId: null, uri: 'file:///v1.mp4', playbackUrl: null, durationMs: 2_000, source: 'record' });
    await checkRightsAndStart();
  }

  test('이어 가려던 묶음에 진행 중 회차가 있으면 알리고 그 회차의 액티 화면으로 보낸다', async () => {
    (api.getPracticeGroup as jest.Mock).mockResolvedValue({ root_id: 'r1', in_progress_practice_id: 'open-r1' });
    await startNextTake();

    expect(await screen.findByText('진행 중인 연습이 있어요')).toBeOnTheScreen();
    expect(api.getPracticeGroup).toHaveBeenCalledWith('r1');
    await waitFor(() => expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/coach', params: { practiceId: 'open-r1' } }));
  });

  test('진행 중이라는데 그 회차를 찾지 못하면 먼저 마치라고 알린다', async () => {
    (api.getPracticeGroup as jest.Mock).mockRejectedValue(new Error('down'));
    await startNextTake();

    expect(await screen.findByText('먼저 하던 연습을 마치거나 그만둔 뒤에 새 연습을 시작할 수 있어요.')).toBeOnTheScreen();
    expect(mockRouter.replace).not.toHaveBeenCalled();
  });
});

test('보관함 변경 구독은 화면을 떠나면 푼다', async () => {
  setPickedVideo({ videoId: null, pendingId: 'pend-1', uri: 'file:///p.mov', playbackUrl: null, durationMs: null });
  const view = await render(<UploadScreen />);
  const subscribed = (onLibraryChange as jest.Mock).mock.results.length;
  expect(subscribed).toBeGreaterThan(0);
  await view.unmount();
  (confirmedVideoFor as jest.Mock).mockReturnValue('v1');
  emitLibraryChange();
  expect(logged('practice_video_ready')).toEqual([]);
});

describe('영상 업로드를 망설일 때', () => {
  // 11/2 폰 QA — 나가려는 사람에게 묻지 않는다. 망설임 페이지는 영상 단계의 링크로만 연다.
  async function openReasons() {
    await render(<UploadScreen />);
    await toSourceStep();
    await fireEvent.press(screen.getByRole('link', { name: '영상 올리기가 망설여지나요?' }));
    expect(screen.getByText('이유에 맞는 방법이 있어요.')).toBeOnTheScreen();
  }

  test('영상 단계에서 뒤로 가면 망설임 페이지 없이 바로 목적 단계로 간다(11/2)', async () => {
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    await render(<UploadScreen />);
    await toSourceStep();
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    expect(screen.queryByText('이유에 맞는 방법이 있어요.')).not.toBeOnTheScreen();
    expect(screen.getByText('오늘은 어떤 도움이 필요해요?')).toBeOnTheScreen();
  });

  test('얼굴·영상 걱정 → 다음 → 올리기 옵션 → 이대로 올리기로 영상 단계에 돌아온다', async () => {
    await openReasons();
    await fireEvent.press(screen.getByRole('radio', { name: '얼굴·영상이 남는 게 걱정돼요' }));
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    expect(logged('practice_upload_decline_route')).toEqual([{ reason: 'face', destination: 'face' }]);
    expect(screen.getByText('이렇게 올려 볼까요?')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '이대로 올리기' }));
    expect(screen.queryByText('이렇게 올려 볼까요?')).not.toBeOnTheScreen();
    // 망설임 페이지가 닫혔다 — 영상 단계 위 링크(같은 문구, 한 줄)만 남는다.
    expect(screen.queryByText('이유에 맞는 방법이 있어요.')).not.toBeOnTheScreen();
    expect(screen.getByText('하나 고르고 「질문 받기」를 누르세요.')).toBeOnTheScreen();
  });

  test('영상 단계 위 「영상 올리기가 망설여지나요?」 링크로 열고, 닫으면 영상 단계에 머문다(pen P3.1)', async () => {
    const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
    await render(<UploadScreen />);
    await toSourceStep();
    await fireEvent.press(screen.getByRole('link', { name: '영상 올리기가 망설여지나요?' }));
    expect(screen.getByText('이유에 맞는 방법이 있어요.')).toBeOnTheScreen();
    await act(async () => preventRemove.mock.calls[preventRemove.mock.calls.length - 1][1]());
    expect(screen.queryByText('이유에 맞는 방법이 있어요.')).not.toBeOnTheScreen();
    expect(screen.getByText('영상이 어디 있어요?')).toBeOnTheScreen();
  });

  test('길게 찍기 부담돼요 → 10초 촬영으로 간다', async () => {
    await openReasons();
    await fireEvent.press(screen.getByRole('radio', { name: '길게 찍기 부담돼요' }));
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai', maxSec: '10' } }));
  });

  test('지금은 못 찍어요 → 알림을 예약하고 홈으로 간다', async () => {
    await openReasons();
    await fireEvent.press(screen.getByRole('radio', { name: '지금은 못 찍어요' }));
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/(tabs)'));
    expect(scheduleUploadLaterReminder).toHaveBeenCalled();
  });

});

// 압축이 실패해 원본도 못 올린 앱 촬영본을 「다른 영상 고르기」로 버리면 다시 찍어야 했다(11/4 S23 리뷰 「영상 몇 개 날리고」).
describe('압축 실패 뒤 다른 영상 고르기', () => {
  const failedEntry = (id: string) => ({ id, owner: 'u1', status: 'failed', lastError: 'compress_failed' });

  test('앱에서 찍은 영상은 사진첩에 남긴 뒤 대기 업로드를 지운다', async () => {
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([failedEntry('p-rec')]);
    await render(<UploadScreen />);
    await toSourceStep();
    await returnWithPicked({ videoId: null, pendingId: 'p-rec', uri: 'file:///docs/archive/rec.mp4', playbackUrl: null, durationMs: 100_000, source: 'record' });

    await waitFor(() => expect(screen.getByText('영상을 준비하지 못했어요')).toBeOnTheScreen());
    await fireEvent.press(screen.getByText('다른 영상 고르기'));

    await waitFor(() => expect(removePendingUpload).toHaveBeenCalledWith('p-rec'));
    expect(saveVideoToLibrary).toHaveBeenCalledWith('file:///docs/archive/rec.mp4');
    expect((saveVideoToLibrary as jest.Mock).mock.invocationCallOrder[0]).toBeLessThan(
      (removePendingUpload as jest.Mock).mock.invocationCallOrder[0],
    );
    expect(await screen.findByText('찍은 영상은 사진첩에 남겼어요')).toBeOnTheScreen();
  });

  test('갤러리에서 고른 영상은 사진첩에 이미 있으니 다시 저장하지 않는다', async () => {
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([failedEntry('p-gal')]);
    await render(<UploadScreen />);
    await toSourceStep();
    await returnWithPicked({ videoId: null, pendingId: 'p-gal', uri: 'file:///docs/archive/gal.mp4', playbackUrl: null, durationMs: 100_000 });

    await waitFor(() => expect(screen.getByText('영상을 준비하지 못했어요')).toBeOnTheScreen());
    await fireEvent.press(screen.getByText('다른 영상 고르기'));

    await waitFor(() => expect(removePendingUpload).toHaveBeenCalledWith('p-gal'));
    expect(saveVideoToLibrary).not.toHaveBeenCalled();
  });

  test('사진첩 저장이 막혀도 대기 업로드는 지우고 고르기로 돌아간다', async () => {
    (saveVideoToLibrary as jest.Mock).mockRejectedValueOnce(new Error('permission_denied'));
    (pendingLibraryUploads as jest.Mock).mockResolvedValue([failedEntry('p-deny')]);
    await render(<UploadScreen />);
    await toSourceStep();
    await returnWithPicked({ videoId: null, pendingId: 'p-deny', uri: 'file:///docs/archive/deny.mp4', playbackUrl: null, durationMs: 100_000, source: 'record' });

    await waitFor(() => expect(screen.getByText('영상을 준비하지 못했어요')).toBeOnTheScreen());
    await fireEvent.press(screen.getByText('다른 영상 고르기'));

    await waitFor(() => expect(removePendingUpload).toHaveBeenCalledWith('p-deny'));
    expect(screen.queryByText('찍은 영상은 사진첩에 남겼어요')).not.toBeOnTheScreen();
  });
});
