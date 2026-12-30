import AsyncStorage from '@react-native-async-storage/async-storage';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { AppState } from 'react-native';

import ReadingRoles from '@/app/reading/roles';
import { api } from '@/lib/api';
import { getCurrent, resetReadingState } from '@/lib/reading/store';
import type { ScriptDetail } from '@/lib/reading/types';
import { assetsPresent } from '@/lib/reading/tts/assets';
import * as engine from '@/lib/reading/tts/engine';
import { _resetVoiceSet, rememberVoiceSet } from '@/lib/reading/voice-set';
import { exampleLineUri, loadExampleAudio } from '@/lib/reading/example-audio-runtime';

import { openFixtureScript, scriptDetail, TWO_ROLE_LINES } from './fixtures';

jest.mock('@react-native-async-storage/async-storage', () => {
  const storage = require('@react-native-async-storage/async-storage/jest/async-storage-mock');
  return { __esModule: true, default: storage };
});
const mockRouter = { replace: jest.fn(), push: jest.fn(), back: jest.fn(), dismissTo: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void | (() => void)) => useEffect(effect, [effect]),
  };
});
jest.mock('@/lib/api', () => ({ API_BASE_URL: 'https://api.test', api: { getCloudVoiceStatus: jest.fn() } }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/reading/tts/engine', () => ({
  prepareInBackground: jest.fn(async () => undefined),
  hold: jest.fn(() => () => undefined),
  stop: jest.fn(),
  play: jest.fn(),
  isReady: jest.fn(),
  ensureReady: jest.fn(),
  preview: jest.fn(),
}));
jest.mock('@/lib/reading/tts/assets', () => ({ activeVariant: () => 'fp32', assetsPresent: jest.fn() }));
jest.mock('@/lib/reading/example-audio-runtime', () => ({ loadExampleAudio: jest.fn(), exampleLineUri: jest.fn() }));

let appStateListeners: ((state: string) => void)[] = [];

beforeEach(async () => {
  jest.clearAllMocks();
  await AsyncStorage.clear();
  _resetVoiceSet();
  mockParams = {};
  appStateListeners = [];
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, fn) => {
    appStateListeners.push(fn as (state: string) => void);
    return { remove: () => (appStateListeners = appStateListeners.filter((l) => l !== fn)) } as never;
  });
  jest.mocked(api.getCloudVoiceStatus).mockRejectedValue(new Error('offline'));
  jest.mocked(engine.isReady).mockReturnValue(true);
  jest.mocked(engine.ensureReady).mockResolvedValue(undefined);
  jest.mocked(engine.preview).mockResolvedValue(undefined);
  jest.mocked(engine.play).mockResolvedValue(undefined);
  jest.mocked(assetsPresent).mockReturnValue(true);
  jest.mocked(loadExampleAudio).mockResolvedValue(null);
  jest.mocked(exampleLineUri).mockImplementation(async (_audio, lineId) => `file:///example-${lineId}.mp3`);
});

async function show(detail = scriptDetail(TWO_ROLE_LINES)) {
  const { server } = await openFixtureScript(detail);
  await render(<ReadingRoles />);
  return server;
}

const previewButtons = () => screen.getAllByLabelText('미리 듣기');
const SAMPLES = 'https://api.test/v2/public/reading/voice-samples';

test('현재 대본이 없으면 내 대본으로 돌아가는 길을 보여 준다', async () => {
  resetReadingState();
  await render(<ReadingRoles />);

  expect(screen.getByText('대본이 없어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('내 대본으로'));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
});

test('배역마다 대사 수와 서버가 정한 목소리를 기기 목소리 이름으로 보이고, 전체 보기로 대본을 연다', async () => {
  await show();

  expect(screen.getByText('배역 2명 · 대사 3개')).toBeOnTheScreen();
  expect(screen.getByText('대사 2개')).toBeOnTheScreen();
  expect(screen.getByText('대사 1개')).toBeOnTheScreen();
  expect(screen.getByText('남성')).toBeOnTheScreen();
  expect(screen.getByText('따뜻한')).toBeOnTheScreen();
  expect(screen.getByText('여성')).toBeOnTheScreen();
  expect(screen.getByText('부드러운')).toBeOnTheScreen();
  expect(engine.prepareInBackground).toHaveBeenCalledTimes(1);

  await fireEvent.press(screen.getByText('전체 보기'));
  expect(mockRouter.push).toHaveBeenCalledWith('/reading/full');
});

test('배역이 잘못 잡혔으면 안내 줄로 대본 전체를, 배역 줄의 수정으로 그 배역 수정 화면을 연다', async () => {
  await show();

  await fireEvent.press(screen.getByText('눌러서 수정해요'));
  expect(mockRouter.push).toHaveBeenCalledWith('/reading/full');

  await fireEvent.press(screen.getByLabelText('서연 배역 수정'));
  expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/reading/role-edit', params: { id: 'c2' } });
});

test('목소리 메뉴에서 고르면 그 목소리로 미리 들려주고, 저장하면 바꾼 배역만 서버에 보낸 뒤 돌아간다', async () => {
  const server = await show();

  await fireEvent.press(screen.getByText('따뜻한'));
  expect(screen.getByText('남성 목소리')).toBeOnTheScreen();
  expect(screen.getByText('추천')).toBeOnTheScreen();
  for (const name of ['묵직한', '담백한', '활기찬']) expect(screen.getByText(name)).toBeOnTheScreen();
  expect(screen.getAllByText('밝은')).toHaveLength(1);
  await fireEvent.press(screen.getByText('활기찬'));
  await waitFor(() => expect(engine.preview).toHaveBeenCalledWith('M5'));
  expect(screen.queryByText('남성 목소리')).not.toBeOnTheScreen();
  expect(screen.getByText('활기찬')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('저장'));
  await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
  expect(server.patch).toHaveBeenCalledWith('s1', { characters: [{ id: 'c1', voice_preset: 'M5' }] });
});

test('남녀를 누르면 그 성별의 추천 목소리로 바뀌어 미리 들려주고, 그 목소리를 저장한다(10-27)', async () => {
  const server = await show();

  await fireEvent.press(screen.getByLabelText('남성 목소리, 눌러서 바꾸기'));
  await waitFor(() => expect(engine.preview).toHaveBeenCalledWith('F2'));
  expect(screen.getAllByText('여성')).toHaveLength(2);
  expect(screen.getByText('명랑한')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('저장'));
  await waitFor(() => expect(server.patch).toHaveBeenCalledWith('s1', { characters: [{ id: 'c1', voice_preset: 'F2' }] }));
});

test('바꾼 것이 없으면 서버에 보내지 않고 돌아간다', async () => {
  const server = await show();

  await fireEvent.press(screen.getByText('저장'));
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
  expect(server.patch).not.toHaveBeenCalled();
});

test('대본 넣기에서 왔으면 저장 뒤 대본 상세로 간다', async () => {
  mockParams = { from: 'new' };
  await show();

  await fireEvent.press(screen.getByText('저장'));
  expect(mockRouter.replace).toHaveBeenCalledWith('/reading/detail');
  expect(mockRouter.push).not.toHaveBeenCalled();
});

test('저장에 실패하면 알리고 고른 목소리를 그대로 두어 다시 저장할 수 있다', async () => {
  const server = await show();
  server.patch.mockRejectedValueOnce(new Error('offline'));
  await fireEvent.press(screen.getByText('부드러운'));
  await fireEvent.press(screen.getByText('차분한'));

  await fireEvent.press(screen.getByText('저장'));
  expect(await screen.findByText('목소리를 저장하지 못했어요')).toBeOnTheScreen();
  expect(screen.getByText('고른 목소리는 그대로 두었으니 다시 저장해 주세요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('확인'));
  expect(screen.getByText('차분한')).toBeOnTheScreen();

  await fireEvent.press(screen.getByText('저장'));
  await waitFor(() => expect(mockRouter.back).toHaveBeenCalledTimes(1));
  expect(server.patch).toHaveBeenLastCalledWith('s1', { characters: [{ id: 'c1', voice_preset: 'M1' }, { id: 'c2', voice_preset: 'F5' }] });
  expect(screen.getByText('따뜻한')).toBeOnTheScreen();
});

test('저장하는 동안은 버튼이 저장 중으로 바뀐다', async () => {
  const server = await show();
  let answer: () => void = () => undefined;
  server.patch.mockImplementation(() => new Promise((resolve) => (answer = () => resolve(scriptDetail(TWO_ROLE_LINES)))));
  await fireEvent.press(screen.getByText('따뜻한'));
  await fireEvent.press(screen.getByText('담백한'));

  const saving = fireEvent.press(screen.getByText('저장'));
  expect(await screen.findByText('저장하는 중…')).toBeOnTheScreen();
  await act(async () => answer());
  await saving;
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
});

test('미리 듣기를 누르면 듣는 중으로 바뀌고, 다시 누르면 멈춘다', async () => {
  let finish: () => void = () => undefined;
  jest.mocked(engine.preview).mockImplementation(() => new Promise<void>((resolve) => (finish = resolve)));
  await show();

  await fireEvent.press(previewButtons()[0]);
  expect(await screen.findByText('미리 듣는 중…')).toBeOnTheScreen();
  expect(engine.preview).toHaveBeenCalledWith('M1');

  await fireEvent.press(previewButtons()[0]);
  expect(screen.queryByText('미리 듣는 중…')).not.toBeOnTheScreen();
  await act(async () => finish());
  expect(screen.getByText('대사 2개')).toBeOnTheScreen();
});

test('미리 듣기가 끝나면 듣는 중 표시를 지운다', async () => {
  await show();

  await fireEvent.press(previewButtons()[1]);
  await waitFor(() => expect(engine.preview).toHaveBeenCalledWith('F1'));
  expect(screen.queryByText('미리 듣는 중…')).not.toBeOnTheScreen();
});

test('목소리 모델이 아직 없으면 내려받지 않고 그 자리의 기기 샘플로 미리 듣는다', async () => {
  jest.mocked(engine.isReady).mockReturnValue(false);
  jest.mocked(assetsPresent).mockReturnValue(false);
  await show();

  await fireEvent.press(previewButtons()[0]);
  await waitFor(() => expect(engine.play).toHaveBeenCalledWith(`${SAMPLES}/supertonic-M4.mp3`));
  expect(engine.ensureReady).not.toHaveBeenCalled();
  expect(engine.preview).not.toHaveBeenCalled();
});

test('모델이 없고 기기 샘플도 틀지 못하면 준비되지 않았다고 알린다', async () => {
  jest.mocked(engine.isReady).mockReturnValue(false);
  jest.mocked(assetsPresent).mockReturnValue(false);
  jest.mocked(engine.play).mockRejectedValue(new Error('offline'));
  await show();

  await fireEvent.press(previewButtons()[0]);
  expect(await screen.findByText('음성 엔진이 준비되지 않았어요. 잠시 후 다시 들어 보세요.')).toBeOnTheScreen();
  expect(engine.ensureReady).not.toHaveBeenCalled();
});

test('서버가 준 목록이 있으면 그 이름으로 보이고 그 샘플로 미리 듣는다', async () => {
  const slots = (g: 'F' | 'M') =>
    [1, 2, 3, 4, 5].map((n) => ({ preset: `${g}${n}`, name: { ko: `서버 ${g}${n}` }, sample_url: `https://cdn.test/${g}${n}.mp3`, device_style: `${g}${n}` }));
  rememberVoiceSet({ engine: 'device', female: slots('F'), male: slots('M') });
  jest.mocked(engine.isReady).mockReturnValue(false);
  jest.mocked(assetsPresent).mockReturnValue(false);
  await show();

  expect(screen.getByText('서버 M1')).toBeOnTheScreen();
  expect(screen.getByText('서버 F1')).toBeOnTheScreen();
  await fireEvent.press(previewButtons()[1]);
  await waitFor(() => expect(engine.play).toHaveBeenCalledWith('https://cdn.test/F1.mp3'));
});

test('미리 듣기를 못 하면 준비되지 않았다고 알린다', async () => {
  jest.mocked(engine.ensureReady).mockRejectedValue(new Error('bad model'));
  await show();

  await fireEvent.press(previewButtons()[0]);
  expect(await screen.findByText('음성 엔진이 준비되지 않았어요. 잠시 후 다시 들어 보세요.')).toBeOnTheScreen();
});

test('고품질 목소리를 쓰는 중이면(이 대본의 첫 리딩 여부까지 물어) 고품질 목록의 이름으로 보이고 그 자리의 고품질 샘플로 미리 듣는다', async () => {
  await AsyncStorage.setItem('acttub.cloudVoice', 'on');
  jest.mocked(api.getCloudVoiceStatus).mockResolvedValue({ available: true, free_until: null, consent: 'granted', daily_limit: 10, daily_used: 0 });
  await show();

  expect(await screen.findByText('담백한')).toBeOnTheScreen();
  expect(screen.getByText('단정한')).toBeOnTheScreen();
  expect(api.getCloudVoiceStatus).toHaveBeenCalledWith({ scriptId: getCurrent()?.id });
  // 기기 목소리 모델을 새로 받지 않는다.
  await expect(jest.mocked(engine.prepareInBackground).mock.calls[0][0]).resolves.toBe(false);
  await fireEvent.press(previewButtons()[1]);
  await waitFor(() => expect(engine.play).toHaveBeenCalledWith(`${SAMPLES}/gemini-kore.m4a`));
  expect(engine.preview).not.toHaveBeenCalled();
});

test('앞 미리 듣기를 기다리는 사이 다른 배역을 누르면 앞 것은 틀지 않는다', async () => {
  let readyFirst: () => void = () => undefined;
  jest.mocked(engine.ensureReady).mockImplementationOnce(() => new Promise<void>((resolve) => (readyFirst = resolve)));
  jest.mocked(engine.preview).mockImplementation(() => new Promise<void>(() => undefined));
  await show();

  await fireEvent.press(previewButtons()[0]);
  await fireEvent.press(previewButtons()[1]);
  await act(async () => readyFirst());

  expect(jest.mocked(engine.preview).mock.calls).toEqual([['F1']]);
  expect(screen.getByText('미리 듣는 중…')).toBeOnTheScreen();
});

test('앱을 내리면 미리 듣기를 멈춘다', async () => {
  jest.mocked(engine.preview).mockImplementation(() => new Promise<void>(() => undefined));
  await show();
  await fireEvent.press(previewButtons()[0]);
  expect(await screen.findByText('미리 듣는 중…')).toBeOnTheScreen();

  jest.mocked(engine.stop).mockClear();
  await act(async () => appStateListeners.forEach((l) => l('active')));
  expect(screen.getByText('미리 듣는 중…')).toBeOnTheScreen();
  expect(engine.stop).not.toHaveBeenCalled();
  await act(async () => appStateListeners.forEach((l) => l('background')));
  expect(screen.queryByText('미리 듣는 중…')).not.toBeOnTheScreen();
  expect(engine.stop).toHaveBeenCalledTimes(1);
});

test.each(['inactive', 'background'])('미리 듣기 준비 중 앱이 %s가 되면 늦게 준비된 소리를 틀지 않는다', async (state) => {
  let ready: () => void = () => undefined;
  jest.mocked(engine.ensureReady).mockImplementationOnce(() => new Promise<void>((resolve) => (ready = resolve)));
  await show();
  await fireEvent.press(previewButtons()[0]);
  await waitFor(() => expect(engine.ensureReady).toHaveBeenCalled());
  jest.mocked(engine.stop).mockClear();

  await act(async () => appStateListeners.forEach((listener) => listener(state)));
  expect(engine.stop).toHaveBeenCalledTimes(1);
  expect(screen.queryByText('미리 듣는 중…')).not.toBeOnTheScreen();
  await act(async () => ready());
  expect(engine.preview).not.toHaveBeenCalled();
  expect(engine.play).not.toHaveBeenCalled();
});

test('자동 목소리를 받을 수 없는 배역은 미리 듣기를 하지 않는다', async () => {
  const detail = scriptDetail(TWO_ROLE_LINES);
  detail.characters[0] = { ...detail.characters[0], voice: 'custom' };
  await show(detail);

  expect(screen.getByText('-')).toBeOnTheScreen();
  await fireEvent.press(previewButtons()[0]);
  expect(screen.queryByText('미리 듣는 중…')).not.toBeOnTheScreen();
  expect(engine.preview).not.toHaveBeenCalled();
});

test('목소리 버튼을 다시 누르면 고르지 않고 메뉴가 닫힌다', async () => {
  await show();
  await fireEvent.press(screen.getByText('따뜻한'));
  expect(screen.getByText('남성 목소리')).toBeOnTheScreen();

  await fireEvent.press(screen.getAllByText('따뜻한')[0]);
  expect(screen.queryByText('남성 목소리')).not.toBeOnTheScreen();
  expect(engine.preview).not.toHaveBeenCalled();
});

// ── 예시 대본(example-audio) ──────────────────────────────────────────────
const SAMPLE = () => scriptDetail(TWO_ROLE_LINES, { source: 'sample' });
const EXAMPLE = {
  exampleId: 'rooftop',
  voices: { 민재: 'M1', 서연: 'F1' },
  lines: new Map([['l4', { url: 'https://cdn.test/l4.mp3', durationMs: 1000 }], ['l5', { url: 'https://cdn.test/l5.mp3', durationMs: 1000 }]]),
};

test('예시에서 온 대본(sample)은 목소리 모델을 미리 받지 않는다', async () => {
  await show(SAMPLE());

  expect(screen.getByText('따뜻한')).toBeOnTheScreen();
  expect(engine.prepareInBackground).not.toHaveBeenCalled();
});

test('예시 대본이고 모델이 없으면 예시 목소리 그대로인 배역은 그 배역의 첫 대사 음성으로 미리 듣는다', async () => {
  jest.mocked(engine.isReady).mockReturnValue(false);
  jest.mocked(assetsPresent).mockReturnValue(false);
  jest.mocked(loadExampleAudio).mockResolvedValue(EXAMPLE);
  await show(SAMPLE());

  await fireEvent.press(previewButtons()[0]);
  // 민재의 대사는 l2·l5 — 음성이 있는 첫 줄은 l5.
  await waitFor(() => expect(engine.play).toHaveBeenCalledWith('file:///example-l5.mp3'));
  expect(exampleLineUri).toHaveBeenCalledWith(EXAMPLE, 'l5');
  expect(engine.ensureReady).not.toHaveBeenCalled();
  expect(screen.queryByText('음성 엔진이 준비되지 않았어요. 잠시 후 다시 들어 보세요.')).not.toBeOnTheScreen();
});

test('예시 대본이어도 예시 목소리와 다른 목소리를 고르면 그 자리의 기기 샘플로 듣고 모델을 받지 않는다', async () => {
  jest.mocked(engine.isReady).mockReturnValue(false);
  jest.mocked(assetsPresent).mockReturnValue(false);
  jest.mocked(loadExampleAudio).mockResolvedValue(EXAMPLE);
  await show(SAMPLE());

  await fireEvent.press(screen.getByText('따뜻한'));
  await fireEvent.press(screen.getByText('밝은'));
  await waitFor(() => expect(engine.play).toHaveBeenCalledWith(`${SAMPLES}/supertonic-M1.mp3`));
  expect(exampleLineUri).not.toHaveBeenCalled();
  expect(engine.ensureReady).not.toHaveBeenCalled();
});

describe('막 넣은 대본은 배역의 성별이 몇 초 뒤에 채워진다', () => {
  /** 서버가 성별(gender)로 정한 자동 목소리(voice)를 배역마다 준다. */
  const cast = (gender: 'm' | 'f' | null, ...voices: string[]): ScriptDetail => {
    const detail = scriptDetail(TWO_ROLE_LINES);
    return { ...detail, characters: detail.characters.map((c, i) => ({ ...c, gender, voice: voices[i] })) };
  };
  const pass = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));
  const genders = () => screen.getAllByLabelText(/성 목소리, 눌러서 바꾸기$/).map((node) => node.props.accessibilityLabel.slice(0, 2));

  beforeEach(() => {
    mockParams = { from: 'new' };
    jest.useFakeTimers();
  });
  afterEach(() => jest.useRealTimers());

  test('채워지면 연습 때 읽을 목소리로 바꿔 보이고 더 읽지 않는다', async () => {
    const server = await show(cast(null, 'F1', 'M1'));
    expect(genders()).toEqual(['여성', '남성']);
    await pass(2_000);
    expect(server.get).toHaveBeenCalledTimes(1);
    expect(genders()).toEqual(['여성', '남성']);

    server.get.mockResolvedValue(cast('f', 'F1', 'F2'));
    await pass(2_000);
    expect(genders()).toEqual(['여성', '여성']);
    expect(getCurrent()?.characters.map((c) => c.voice)).toEqual(['F1', 'F2']);
    await pass(60_000);
    expect(server.get).toHaveBeenCalledTimes(2);
  });

  test('끝내 채워지지 않거나 읽지 못하면 다섯 번까지만 읽고 지금 목소리로 둔다', async () => {
    const server = await show(cast(null, 'F1', 'M1'));
    server.get.mockRejectedValueOnce(new Error('offline'));
    for (let i = 0; i < 20; i += 1) await pass(2_000);
    expect(server.get).toHaveBeenCalledTimes(5);
    expect(genders()).toEqual(['여성', '남성']);
  });

  test('그 전에 고른 목소리는 그대로 두고 나머지만 바꾼다', async () => {
    const server = await show(cast(null, 'F1', 'M1'));
    await fireEvent.press(screen.getByLabelText('남성 목소리, 눌러서 바꾸기'));
    expect(genders()).toEqual(['여성', '여성']);

    server.get.mockResolvedValue(cast('m', 'M1', 'M2'));
    await pass(2_000);
    expect(genders()).toEqual(['남성', '여성']);
    await fireEvent.press(screen.getByText('저장'));
    expect(server.patch).toHaveBeenCalledWith('s1', { characters: [{ id: 'c2', voice_preset: 'F2' }] });
  });

  test('목소리 메뉴를 연 동안은 바꾸지 않고, 닫으면 다시 기다린다', async () => {
    const server = await show(cast(null, 'F1', 'M1'));
    server.get.mockResolvedValue(cast('f', 'F1', 'F2'));
    await fireEvent.press(screen.getByText('따뜻한'));
    await pass(10_000);
    expect(server.get).not.toHaveBeenCalled();
    expect(screen.getByText('남성 목소리')).toBeOnTheScreen();

    await fireEvent.press(screen.getAllByText('따뜻한')[0]);
    await pass(2_000);
    expect(genders()).toEqual(['여성', '여성']);
  });

  test.each<[string, Record<string, string>, Partial<ScriptDetail>]>([
    ['대본 넣기에서 오지 않은 대본', {}, {}],
    ['예시 대본', { from: 'new' }, { source: 'sample' }],
    ['성별이 이미 있는 대본', { from: 'new' }, { characters: cast('f', 'F1', 'F2').characters }],
  ])('%s은 다시 읽지 않는다', async (_name, params, over) => {
    mockParams = params;
    const server = await show({ ...cast(null, 'F1', 'M1'), ...over });
    await pass(60_000);
    expect(server.get).not.toHaveBeenCalled();
  });
});
