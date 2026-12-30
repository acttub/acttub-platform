import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import { AppState, type AppStateStatus } from 'react-native';

import ScriptCocreateScreen from '@/app/script-cocreate';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { getAppConfig, setAppConfig } from '@/lib/app-config';
import { setFirstUseOwner } from '@/lib/practice/first-use-graduation';
import { ApiError } from '@/lib/api-request';
import { setContinueOrigin } from '@/lib/practice/session-state';
import type { SampleScript } from '@/lib/script-cocreate';

const mockParams: { mode?: string; start?: string } = {};
const mockRouter = { dismissTo: jest.fn(), push: jest.fn(), replace: jest.fn(), back: jest.fn() };

const mockScreenOptions: Array<{ gestureEnabled?: boolean }> = [];
const mockFocus: { run?: () => void } = {};
jest.mock('expo-router', () => ({
  useRouter: () => mockRouter,
  useFocusEffect: (effect: () => void | (() => void)) => {
    mockFocus.run = () => void effect();
    require('react').useEffect(effect, [effect]);
  },
  useLocalSearchParams: () => mockParams,
  Stack: { Screen: ({ options }: { options?: { gestureEnabled?: boolean } }) => { if (options) mockScreenOptions.push(options); return null; } },
}));
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('expo-router/react-navigation', () => ({ usePreventRemove: jest.fn(), useNavigation: () => ({ dispatch: jest.fn() }) }));
jest.mock('@/lib/auth', () => ({
  useAuth: () => ({
    profile: { me: { profile: { experience: 'exam_prep', age: 19, gender: 'male', goal: 'audition' } } },
  }),
}));
jest.mock('@/lib/api', () => ({
  api: {
    listReadingScripts: jest.fn(),
    createSampleScript: jest.fn(),
    getSampleScript: jest.fn(),
    reviseSampleScript: jest.fn(),
    restoreSampleScript: jest.fn(),
    saveSampleScript: jest.fn(),
  },
}));
jest.mock('@/lib/reading/store', () => ({ loadIntoCurrent: jest.fn(), rememberMyRoles: jest.fn(async () => undefined) }));
jest.mock('@/lib/practice/session-state', () => ({ setContinueOrigin: jest.fn() }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

const createSampleScript = api.createSampleScript as jest.Mock;
const reviseSampleScript = api.reviseSampleScript as jest.Mock;
const restoreSampleScript = api.restoreSampleScript as jest.Mock;
const saveSampleScript = api.saveSampleScript as jest.Mock;
const getSampleScript = api.getSampleScript as jest.Mock;

function sample(overrides: Partial<SampleScript> = {}): SampleScript {
  return {
    id: 's1',
    version: 1,
    version_count: 1,
    title: '잠긴 서랍',
    scene: '거실, 밤',
    characters: [{ name: '도윤', gender: 'm', age_band: 'young', mine: true }],
    lines: [
      { kind: 'scene', character: null, text: '거실, 밤' },
      { kind: 'dialogue', character: '도윤', text: '휴지통에 있는 거, 내 원서 맞죠.' },
      { kind: 'direction', character: null, text: '아버지가 등을 돌린다' },
    ],
    design: { relation: '아버지와 아들, 존댓말', incident: '아버지가 원서를 버렸다', prop: '열쇠', my_objective: '원서를 돌려받는다', other_reason: '', turn_action: '' },
    emotion: '분노',
    situation: '아버지가 내 원서를 버렸어요',
    character_count: 1,
    length_minutes: 1,
    estimated_seconds: 58,
    revisions_used: 0,
    revisions_left: 3,
    note: null,
    script_id: null,
    created_at: '2026-10-22T00:00:00Z',
    ...overrides,
  };
}

const appListeners: Array<(state: AppStateStatus) => void> = [];

beforeEach(() => {
  jest.clearAllMocks();
  setFirstUseOwner('script-user');
  (api.listReadingScripts as jest.Mock).mockResolvedValue({ scripts: [{ status: 'completed' }] });
  appListeners.length = 0;
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, listener) => {
    appListeners.push(listener);
    return { remove: () => undefined } as ReturnType<typeof AppState.addEventListener>;
  });
  delete mockParams.mode;
  delete mockParams.start;
  (api.getSampleScript as jest.Mock).mockResolvedValue(sample());
});

afterEach(() => setFirstUseOwner(null));

async function reachDirection(rendered = false) {
  if (!rendered) await render(<ScriptCocreateScreen />);
  expect(screen.getByText('어떤 감정을 연기해 볼래요?')).toBeOnTheScreen();
  // pen P14.1 — 감정은 고르기만 하고 「다음」을 눌러야 상황으로 간다. 고르기 전에는 「다음」이 막혀 있다.
  expect(screen.getByRole('button', { name: '다음' })).toBeDisabled();
  await fireEvent.press(screen.getByText('분노'));
  expect(screen.getByText('어떤 감정을 연기해 볼래요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('어떤 상황이면 좋겠어요?')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('어떤 상황이면 좋겠어요?'), '아버지가 내 원서를 버렸어요');
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('몇 명이 나오고,\n어떤 대본이면 좋겠어요?')).toBeOnTheScreen();
}

test('뒤늦게 받은 감정·상황 설정을 다시 그릴 때 읽는다', async () => {
  const before = getAppConfig();
  try {
    await render(<ScriptCocreateScreen />);
    setAppConfig({ ...before, cocreate: { emotions: ['기다림'], situations: ['두 번째 만남'] } });
    await fireEvent.press(screen.getByText('분노'));
    expect(screen.getByRole('radio', { name: '기다림' })).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    expect(screen.getByRole('radio', { name: '두 번째 만남' })).toBeOnTheScreen();
    setAppConfig(before);
    await fireEvent.changeText(screen.getByLabelText('어떤 상황이면 좋겠어요?'), '재회');
    expect(screen.getByRole('radio', { name: '오랜만의 재회' })).toBeOnTheScreen();
  } finally {
    setAppConfig(before);
  }
});

test('상황 입력칸에 초점이 있는 동안 다음을 누르면 방향 입력칸이 그 초점을 잇는다', async () => {
  await render(<ScriptCocreateScreen />);
  await fireEvent.press(screen.getByText('서운함'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  const situation = screen.getByLabelText('어떤 상황이면 좋겠어요?');
  await fireEvent(situation, 'focus');
  await fireEvent.changeText(situation, '대본 연습 중');
  expect(situation).toHaveStyle({ borderWidth: 1.5 });
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  const direction = screen.getByLabelText('몇 명이 나오고,\n어떤 대본이면 좋겠어요?');
  expect(direction).toHaveStyle({ borderWidth: 1.5 });
  await fireEvent(direction, 'blur');
  expect(direction).toHaveStyle({ borderWidth: 1 });
});

test('pen P14.1·P14.2 — 감정은 서운함부터, 상황은 오랜만의 재회·이별·오디션 직전·가족 다툼·고백·사과, 방향 단계는 인원 먼저와 고른 것 알약', async () => {
  await render(<ScriptCocreateScreen />);
  const emotions = screen.getAllByRole('radio').map((node) => node.props.accessibilityLabel);
  expect(emotions).toEqual(['서운함', '설렘', '분노', '슬픔', '긴장', '담담함', '잘 모르겠어요']);
  await fireEvent.press(screen.getByText('서운함'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  const situations = screen.getAllByRole('radio').map((node) => node.props.accessibilityLabel);
  expect(situations).toEqual(['오랜만의 재회', '이별', '오디션 직전', '가족 다툼', '고백', '사과', '아무거나 좋아요']);
  await fireEvent.press(screen.getByText('오랜만의 재회'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('몇 명이 나와요?')).toBeOnTheScreen();
  expect(screen.getByPlaceholderText('예: 상대가 끝까지 차갑게 굴었으면 좋겠어요')).toBeOnTheScreen();
  expect(screen.getByTestId('cocreate-picked')).toHaveTextContent(/서운함.*오랜만의 재회/);
});

test('감정 → 상황 → 방향을 묻고 프로필 경력과 함께 독백 1분을 만든 뒤, 넓은 대본과 수정·확정 두 버튼을 보인다', async () => {
  createSampleScript.mockResolvedValue(sample());
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));

  expect(createSampleScript).toHaveBeenCalledWith(expect.objectContaining({
    experience: 'exam',
    age: 19,
    gender: 'male',
    goal: 'audition',
    emotion: '분노',
    situation: '아버지가 내 원서를 버렸어요',
    direction: null,
    character_count: 1,
    length_minutes: 1,
  }));
  expect(await screen.findByText('잠긴 서랍')).toBeOnTheScreen();
  expect(screen.getByText('도윤 · 독백 · 약 1분')).toBeOnTheScreen();
  expect(screen.getByText('휴지통에 있는 거, 내 원서 맞죠.')).toBeOnTheScreen();
  expect(screen.getByText('(아버지가 등을 돌린다)')).toBeOnTheScreen();
  // 오늘 남은 수를 주지 않는 옛 서버면 횟수를 적지 않는다(SOMA-1412).
  expect(screen.getByRole('button', { name: '다시 만들기' })).toBeEnabled();
  expect(screen.queryByText(/번 남음/)).toBeNull();
  expect(screen.getByRole('button', { name: '감정 더 세게' })).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '수정하기' })).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '이 대본으로 확정' })).toBeOnTheScreen();
});

test('만들기에 실패하면 방향 화면으로 돌아와 이유를 보인다 — 뒤로는 앞 단계로 간다', async () => {
  createSampleScript.mockRejectedValue(new ApiError(429, 'limit', 'sample_script_daily_limit'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('radio', { name: '2명' }));
  await fireEvent.press(screen.getByRole('radio', { name: '약 3분' }));
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));

  expect(createSampleScript).toHaveBeenCalledWith(expect.objectContaining({ character_count: 2, length_minutes: 3 }));
  expect(await screen.findByText('오늘은 대본을 충분히 만들었어요. 내일 다시 만들어 주세요.')).toBeOnTheScreen();
  expect(screen.getByText('대본을 만들지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(screen.getByText('어떤 상황이면 좋겠어요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(screen.getByText('어떤 감정을 연기해 볼래요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('무료 하루 한도(free_sample_script_daily_limit)면 실패 화면이 한도를 알리고 다시 만들기 대신 [Pro로 하루 20번]이 Pro 안내로 간다', async () => {
  createSampleScript.mockRejectedValue(new ApiError(429, 'limit', 'free_sample_script_daily_limit'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));

  expect(await screen.findByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByText('내일 다시 무료로 만들 수 있어요.')).toBeOnTheScreen();
  expect(screen.queryByText('대본을 만들지 못했어요')).toBeNull();
  expect(screen.queryByRole('button', { name: '다시 만들기' })).toBeNull();
  expect(screen.getByRole('button', { name: '내 대본 넣기' })).toBeOnTheScreen();
  expect(logEvent).toHaveBeenCalledWith('free_limit_shown', { kind: 'sample_script', from: 'cocreate' });

  await fireEvent.press(screen.getByRole('button', { name: 'Pro로 하루 20번' }));
  expect(logEvent).toHaveBeenCalledWith('free_limit_action', { kind: 'sample_script', action: 'pro' });
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/pro', params: { from: 'sample_script' } });
  expect(createSampleScript).toHaveBeenCalledTimes(1);
});

test('수정하기 — 바꾼 것이 없으면 적용을 누를 수 없고, 고치면 새 버전과 남은 횟수를 보이며 이전 버전으로 되돌릴 수 있다', async () => {
  createSampleScript.mockResolvedValue(sample());
  reviseSampleScript.mockResolvedValue(sample({ version: 2, version_count: 2, revisions_used: 1, revisions_left: 2, title: '고친 서랍', note: '마지막 대사를 담담하게 바꿨어요.' }));
  restoreSampleScript.mockResolvedValue(sample({ version: 1, version_count: 2, revisions_used: 1, revisions_left: 2 }));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '수정하기' }));

  expect(screen.getByText('무료 3번 중 3번 남음')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '수정 적용' })).toBeDisabled();
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '마지막 대사만 담담하게');
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));

  expect(reviseSampleScript).toHaveBeenCalledWith('s1', { base_version: 1, text: '마지막 대사만 담담하게' });
  expect(await screen.findByText('고친 서랍')).toBeOnTheScreen();
  expect(screen.getByText('마지막 대사를 담담하게 바꿨어요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  expect(screen.getByText('무료 3번 중 2번 남음')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));

  await fireEvent.press(screen.getByRole('button', { name: '이전 버전으로 되돌리기' }));
  expect(restoreSampleScript).toHaveBeenCalledWith('s1', 1);
  expect(await screen.findByText('잠긴 서랍')).toBeOnTheScreen();
});

test('수정이 실패하면 수정 화면에 남아 이유를 보이고, 무료 수정을 다 쓰면 수정하기를 막고 안내만 한다', async () => {
  createSampleScript.mockResolvedValue(sample());
  reviseSampleScript.mockRejectedValueOnce(new ApiError(502, 'failed', 'sample_script_revision_failed'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '수정하기' }));
  await fireEvent.press(screen.getByRole('radio', { name: '2명' }));
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));

  expect(reviseSampleScript).toHaveBeenCalledWith('s1', { base_version: 1, character_count: 2 });
  expect(await screen.findByText('고치지 못했어요. 원래 대본은 그대로예요.')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));

  reviseSampleScript.mockResolvedValueOnce(sample({ version: 2, revisions_used: 3, revisions_left: 0 }));
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '더 짧게');
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));
  expect(await screen.findByText('무료 수정 3번을 다 썼어요. 이 대본으로 확정하거나 새로 만들어 주세요.')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '수정하기' })).toBeDisabled();
});

test('오늘 더 고칠 수 없으면 지금 대본으로 확정할 수 있다고 알린다', async () => {
  createSampleScript.mockResolvedValue(sample());
  reviseSampleScript.mockRejectedValueOnce(new ApiError(429, 'limited', 'sample_script_daily_limit'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '수정하기' }));
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '더 짧게');
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));

  expect(await screen.findByText('오늘은 더 고칠 수 없어요. 이 대본으로 확정하거나 내일 다시 고쳐 주세요.')).toBeOnTheScreen();
});

test('확정하면 내 대본에 저장하고, 지금 찍을래요는 장면 칸을 채워 찍는 법으로, 나중에 찍을게요는 돌아간다', async () => {
  createSampleScript.mockResolvedValue(sample());
  saveSampleScript.mockResolvedValue({ id: 's1', script_id: 'script-1' });
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '이 대본으로 확정' }));

  expect(saveSampleScript).toHaveBeenCalledWith('s1');
  expect(await screen.findByText('내 대본에 저장했어요')).toBeOnTheScreen();
  expect(require('@/lib/reading/store').rememberMyRoles).toHaveBeenCalledWith('script-1', ['도윤']);
  await fireEvent.press(screen.getByRole('button', { name: '지금 찍을래요' }));
  expect(setContinueOrigin).toHaveBeenCalledWith({
    kind: 'reading',
    scene: { situation: '잠긴 서랍 · 거실, 밤 · 아버지가 원서를 버렸다', character: '도윤 (아버지와 아들, 존댓말)', goal: '원서를 돌려받는다' },
  });
  expect(mockRouter.replace).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  await fireEvent.press(screen.getByRole('button', { name: '나중에 찍을게요' }));
  expect(mockRouter.back).toHaveBeenCalled();
});

test('저장한 화면에 대본이 그대로 보이고, 리딩에서 읽어 보기는 그 대본을 리딩 화면으로 연다', async () => {
  createSampleScript.mockResolvedValue(sample());
  saveSampleScript.mockResolvedValue({ id: 's1', script_id: 'script-1' });
  const { loadIntoCurrent } = require('@/lib/reading/store');
  loadIntoCurrent.mockResolvedValue({ id: 'script-1' });
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '이 대본으로 확정' }));

  expect(await screen.findByText('내 대본에 저장했어요')).toBeOnTheScreen();
  expect(screen.getByText('잠긴 서랍')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '리딩에서 읽어 보기' }));
  expect(loadIntoCurrent).toHaveBeenCalledWith('script-1');
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
    expect(mockRouter.push).toHaveBeenCalledWith('/reading/detail');
});

test('확정이 실패하면 결과 화면에 이유를 보인다', async () => {
  createSampleScript.mockResolvedValue(sample());
  saveSampleScript.mockRejectedValue(new ApiError(422, 'limit', 'script_limit'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '이 대본으로 확정' }));
  expect(await screen.findByText('내 대본이 가득 찼어요. 리딩에서 안 쓰는 대본을 지운 뒤 다시 확정해 주세요.')).toBeOnTheScreen();
  expect(jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'free_limit_shown')).toEqual([]);
});

test('확정이 무료 대본 한도에 걸리면 한도 문구를 보이고 free_limit_shown 을 한 번 남긴다(11/27)', async () => {
  createSampleScript.mockResolvedValue(sample());
  saveSampleScript.mockRejectedValue(new ApiError(403, 'limit', 'free_script_limit'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '이 대본으로 확정' }));
  expect(await screen.findByText('무료는 대본 3개까지 보관해요')).toBeOnTheScreen();
  expect(jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'free_limit_shown')).toEqual([
    ['free_limit_shown', { kind: 'script', from: 'cocreate' }],
  ]);
});

test('생성 응답 유실 뒤 같은 입력 재시도는 request_id 유지, 입력 변경은 새 id', async () => {
  createSampleScript.mockRejectedValue(new Error('network'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await screen.findByText('대본을 만들지 못했어요');
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
  await screen.findByText('대본을 만들지 못했어요');
  expect(createSampleScript.mock.calls[1][0].request_id).toBe(createSampleScript.mock.calls[0][0].request_id);
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  await fireEvent.press(screen.getByRole('radio', { name: '약 3분' }));
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  expect(createSampleScript.mock.calls[2][0].request_id).not.toBe(createSampleScript.mock.calls[0][0].request_id);
});

test('서버 수정 성공 후 응답 유실은 GET 최신 결과로 복구하고 추가 수정을 보내지 않는다', async () => {
  createSampleScript.mockResolvedValue(sample());
  reviseSampleScript.mockRejectedValue(new Error('response lost'));
  (api.getSampleScript as jest.Mock).mockResolvedValue(sample({ version: 2, version_count: 2, revisions_used: 1, revisions_left: 2, title: '복구된 서랍' }));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '수정하기' }));
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '담담하게');
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));
  expect(await screen.findByText('복구된 서랍')).toBeOnTheScreen();
  expect(reviseSampleScript).toHaveBeenCalledTimes(1);
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  reviseSampleScript.mockResolvedValueOnce(sample({ version: 3, version_count: 3 }));
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '짧게');
  await fireEvent.press(screen.getByRole('button', { name: '수정 적용' }));
  expect(reviseSampleScript.mock.calls[1][1].base_version).toBe(2);
});

 test('리딩은 2명으로 만들고 확정한 대본의 상세로 간다', async () => {
  mockParams.mode = 'reading';
  createSampleScript.mockResolvedValue(sample({ character_count: 2 }));
  saveSampleScript.mockResolvedValue({ script_id: 'reading-1' });
  const { loadIntoCurrent } = require('@/lib/reading/store');
  loadIntoCurrent.mockResolvedValue({ characters: [{}, {}] });
  await render(<ScriptCocreateScreen />);
  await fireEvent.press(screen.getByText('새로 만들기'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  await reachDirection(true);
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  expect(createSampleScript).toHaveBeenCalledWith(expect.objectContaining({ character_count: 2 }));
  await fireEvent.press(await screen.findByRole('button', { name: '이 대본으로 확정' }));
  expect(loadIntoCurrent).toHaveBeenCalledWith('reading-1');
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
    expect(mockRouter.push).toHaveBeenCalledWith('/reading/detail');
  expect(setContinueOrigin).not.toHaveBeenCalled();
});

test('실패 화면 — 다시 만들기는 같은 요청 id로 다시 부르고, 내 대본 넣기는 reading/new 로 간다', async () => {
  createSampleScript.mockRejectedValueOnce(new ApiError(422, 'x', 'unknown')).mockResolvedValueOnce(sample());
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  expect(await screen.findByText('대본을 만들지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
  expect(await screen.findByText('잠긴 서랍')).toBeOnTheScreen();
  const [first, second] = createSampleScript.mock.calls;
  expect(second[0].request_id).toBe(first[0].request_id);
});

/** 대본 하나를 만들어 결과 화면까지 간다. 다음 만들기 응답은 부르는 쪽이 정한다. */
async function reachResult(overrides: Partial<SampleScript> = {}) {
  createSampleScript.mockResolvedValueOnce(sample(overrides));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await screen.findByText('잠긴 서랍');
}

test('저장하는 동안 첫 리딩임을 알게 되면 확인한 값으로 배역 고르기를 연다', async () => {
  setFirstUseOwner('new-reader');
  mockParams.mode = 'reading';
  mockParams.start = 'make';
  let finishLookup!: (value: unknown) => void;
  let finishSave!: (value: unknown) => void;
  (api.listReadingScripts as jest.Mock).mockReturnValueOnce(new Promise((resolve) => { finishLookup = resolve; }));
  saveSampleScript.mockReturnValueOnce(new Promise((resolve) => { finishSave = resolve; }));
  require('@/lib/reading/store').loadIntoCurrent.mockResolvedValueOnce({ id: 'r1' });
  await reachResult();
  void fireEvent.press(screen.getByRole('button', { name: '이 대본으로 확정' }));
  await waitFor(() => expect(saveSampleScript).toHaveBeenCalled());
  await act(async () => finishLookup({ scripts: [] }));
  await act(async () => finishSave({ script_id: 'r1' }));
  await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/reading/range', params: { first: '1' } }));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading');
  expect(mockRouter.push).toHaveBeenCalledTimes(1);
});

test('다시 만들기가 무료 하루 한도에 막히면 만든 대본을 그대로 두고 한도와 Pro 길을 보이며, 고치기와 확정은 된다(SOMA-1412)', async () => {
  await reachResult();
  createSampleScript.mockRejectedValue(new ApiError(429, 'limit', 'free_sample_script_daily_limit'));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));

  expect(await screen.findByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByText('내일 다시 무료로 만들 수 있어요.')).toBeOnTheScreen();
  expect(screen.getByText('휴지통에 있는 거, 내 원서 맞죠.')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: /다시 만들기/ })).toBeDisabled();
  expect(screen.getByRole('button', { name: '수정하기' })).toBeEnabled();
  expect(jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'free_limit_shown')).toEqual([
    ['free_limit_shown', { kind: 'sample_script', from: 'cocreate' }],
  ]);

  await fireEvent.press(screen.getByRole('button', { name: 'Pro로 하루 20번' }));
  expect(logEvent).toHaveBeenCalledWith('free_limit_action', { kind: 'sample_script', action: 'pro' });
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/pro', params: { from: 'sample_script' } });

  saveSampleScript.mockResolvedValue({ id: 's1', script_id: 'script-1' });
  await fireEvent.press(screen.getByRole('button', { name: '이 대본으로 확정' }));
  expect(saveSampleScript).toHaveBeenCalledWith('s1');
  expect(await screen.findByText('내 대본에 저장했어요')).toBeOnTheScreen();
});

test('서버가 준 오늘 남은 수를 다시 만들기에 적고, 0이면 누르기 전에 한도와 Pro 길을 알린다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 1, free_limited: true });
  expect(screen.queryByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeNull();
  createSampleScript.mockResolvedValueOnce(sample({ id: 's2', title: '셋째 서랍', daily_left: 0, free_limited: true }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 1번 남음' }));

  expect(await screen.findByText('셋째 서랍')).toBeOnTheScreen();
  expect(screen.getByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: 'Pro로 하루 20번' })).toBeEnabled();
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 0번 남음' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '이 대본으로 확정' })).toBeEnabled();
  expect(jest.mocked(logEvent).mock.calls.filter(([name]) => name === 'free_limit_shown')).toEqual([
    ['free_limit_shown', { kind: 'sample_script', from: 'cocreate' }],
  ]);
});

test('Pro 회원에게는 무료 횟수를 적지 않고, 하루 한도를 다 쓰면 Pro 안내 없이 내일 만들라고만 한다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 1, free_limited: false });
  expect(screen.queryByText(/무료 .*남음/)).toBeNull();
  createSampleScript.mockResolvedValueOnce(sample({ id: 's2', title: '스무째 서랍', daily_left: 0, free_limited: false }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));

  expect(await screen.findByText('스무째 서랍')).toBeOnTheScreen();
  expect(screen.getByText('오늘은 대본을 충분히 만들었어요. 내일 다시 만들어 주세요.')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다시 만들기' })).toBeDisabled();
  expect(screen.queryByRole('button', { name: 'Pro로 하루 20번' })).toBeNull();
  expect(logEvent).not.toHaveBeenCalledWith('free_limit_shown', expect.anything());
});

test('다른 기기에서 먼저 써서 429가 오면 남은 수를 0으로 고치고 한도를 알린다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 1, free_limited: true });
  createSampleScript.mockRejectedValueOnce(new ApiError(429, 'limit', 'free_sample_script_daily_limit'));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 1번 남음' }));
  expect(await screen.findByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeOnTheScreen();
  expect(screen.getByText('잠긴 서랍')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 0번 남음' })).toBeDisabled();
});

test('Pro 를 사고 돌아오면 서버가 준 수로 다시 만들기를 켜고, 사지 않았으면 꺼 둔다. 화면의 대본은 바꾸지 않는다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 0, free_limited: true });
  getSampleScript.mockResolvedValue(sample({ title: '서버의 다른 버전', daily_left: 0, free_limited: true }));
  await act(async () => mockFocus.run?.());
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 0번 남음' })).toBeDisabled();

  getSampleScript.mockResolvedValue(sample({ title: '서버의 다른 버전', daily_left: 17, free_limited: false }));
  await act(async () => mockFocus.run?.());
  expect(await screen.findByRole('button', { name: '다시 만들기' })).toBeEnabled();
  expect(screen.queryByText('오늘 무료 대본 만들기 3번을 다 썼어요')).toBeNull();
  expect(screen.getByText('잠긴 서랍')).toBeOnTheScreen();
  expect(screen.queryByText('서버의 다른 버전')).toBeNull();
});

test('날이 바뀐 뒤 앱으로 돌아오면 새 횟수를 받고, 고치던 글은 그대로다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 0, free_limited: true });
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  await fireEvent.changeText(screen.getByLabelText('어떻게 고칠까요?'), '쓰던 글');
  getSampleScript.mockResolvedValue(sample({ daily_left: 3, free_limited: true }));
  await act(async () => appListeners.forEach((listener) => listener('active')));
  expect(screen.getByDisplayValue('쓰던 글')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 3번 남음' })).toBeEnabled();
});

test('응답이 끊긴 요청이 남아 있으면 그 요청까지 센 남은 수로 버튼을 끄지 않고, 같은 요청 id로 대본을 이어 받는다(SOMA-1412)', async () => {
  await reachResult({ daily_left: 1, free_limited: true });
  let failGeneration: (e: unknown) => void = () => undefined;
  createSampleScript.mockReturnValueOnce(new Promise((_resolve, reject) => { failGeneration = reject; }));
  void fireEvent.press(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 1번 남음' }));
  await screen.findByText('30초에서 1분쯤 걸려요. 화면을 닫지 말고 기다려 주세요.');
  getSampleScript.mockResolvedValue(sample({ daily_left: 0, free_limited: true }));
  await act(async () => mockFocus.run?.());
  await act(async () => failGeneration(new Error('network')));
  await act(async () => mockFocus.run?.());
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 1번 남음' })).toBeEnabled();

  // 그사이 옛 대본을 고쳐도(응답의 남은 수는 0) 끊긴 요청의 대본을 이어 받을 수 있다.
  const lostId = createSampleScript.mock.calls.at(-1)[0].request_id;
  reviseSampleScript.mockResolvedValueOnce(sample({ version: 2, title: '짧아진 서랍', daily_left: 0, free_limited: true }));
  await fireEvent.press(screen.getByRole('button', { name: '더 짧게' }));
  await screen.findByText('짧아진 서랍');
  createSampleScript.mockResolvedValueOnce(sample({ id: 's2', title: '끊겼던 서랍', daily_left: 0, free_limited: true }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 1번 남음' }));
  expect(await screen.findByText('끊겼던 서랍')).toBeOnTheScreen();
  expect(createSampleScript.mock.calls.at(-1)[0].request_id).toBe(lostId);
  expect(screen.getByRole('button', { name: '다시 만들기 · 오늘 무료 0번 남음' })).toBeDisabled();
});

test('확정은 됐지만 다음 화면을 열지 못해 결과에 남아도, Pro 를 사고 돌아오면 다시 만들기가 켜진다(SOMA-1412)', async () => {
  mockParams.mode = 'reading';
  mockParams.start = 'make';
  await reachResult({ daily_left: 0, free_limited: true });
  saveSampleScript.mockResolvedValue({ script_id: 'reading-1' });
  require('@/lib/reading/store').loadIntoCurrent.mockResolvedValueOnce(null);
  await fireEvent.press(screen.getByRole('button', { name: '이 대본으로 확정' }));
  expect(screen.getByRole('button', { name: /다시 만들기/ })).toBeDisabled();
  getSampleScript.mockResolvedValue(sample({ daily_left: 17, free_limited: false }));
  await act(async () => mockFocus.run?.());
  expect(await screen.findByRole('button', { name: '다시 만들기' })).toBeEnabled();
});

test('다시 만들기가 502로 실패하면 만든 대본과 이유를 보이고, 같은 요청 id로 다시 누를 수 있다(SOMA-1412)', async () => {
  await reachResult();
  createSampleScript.mockRejectedValue(new ApiError(502, 'failed', 'sample_script_failed'));
  jest.useFakeTimers();
  try {
    await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
    // 5xx 는 서버가 아직 만드는 중일 수 있어 3분까지 같은 요청으로 다시 묻는다.
    await act(async () => { await jest.advanceTimersByTimeAsync(200_000); });
  } finally {
    jest.useRealTimers();
  }
  expect(screen.getByText('대본을 만들지 못했어요. 잠시 뒤 다시 시도해 주세요.')).toBeOnTheScreen();
  expect(screen.getByText('휴지통에 있는 거, 내 원서 맞죠.')).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: 'Pro로 하루 20번' })).toBeNull();

  const failedId = createSampleScript.mock.calls.at(-1)[0].request_id;
  expect(failedId).not.toBe(createSampleScript.mock.calls[0][0].request_id);
  createSampleScript.mockResolvedValueOnce(sample({ id: 's2', title: '새 서랍' }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
  expect(await screen.findByText('새 서랍')).toBeOnTheScreen();
  expect(createSampleScript.mock.calls.at(-1)[0].request_id).toBe(failedId);
  expect(screen.queryByText('대본을 만들지 못했어요. 잠시 뒤 다시 시도해 주세요.')).toBeNull();
  // 성공한 뒤의 다시 만들기는 새 요청이다.
  createSampleScript.mockResolvedValueOnce(sample({ id: 's3', title: '셋째 서랍' }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
  expect(await screen.findByText('셋째 서랍')).toBeOnTheScreen();
  expect(createSampleScript.mock.calls.at(-1)[0].request_id).not.toBe(failedId);
});

test('실패 화면에서 내 대본 넣기를 누르면 reading/new 로 간다', async () => {
  createSampleScript.mockRejectedValue(new ApiError(422, 'x', 'unknown'));
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await fireEvent.press(await screen.findByRole('button', { name: '내 대본 넣기' }));
  expect(mockRouter.dismissTo).toHaveBeenCalledWith('/reading/new');
});

test('수정 칩을 누르면 칩 문구를 지시로 reviseSampleScript 를 부르고 고친 대본을 보인다', async () => {
  createSampleScript.mockResolvedValue(sample());
  await reachDirection();
  await fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await screen.findByText('잠긴 서랍');
  reviseSampleScript.mockResolvedValueOnce(sample({ version: 2, title: '짧아진 서랍', revisions_left: 2 }));
  await fireEvent.press(screen.getByRole('button', { name: '더 짧게' }));
  expect(await screen.findByText('짧아진 서랍')).toBeOnTheScreen();
  expect(reviseSampleScript).toHaveBeenCalledWith('s1', { base_version: 1, text: '대본을 더 짧게 줄여 주세요' });
  await fireEvent.press(screen.getByRole('button', { name: '수정하기' }));
  expect(screen.getByText('무료 3번 중 2번 남음')).toBeOnTheScreen();
});

test('다시 만들기는 앱이 세어 막지 않는다 — 여러 번 만들어도, 무료 수정을 다 써도 누를 수 있다(SOMA-1412)', async () => {
  await reachResult();
  for (const title of ['둘째 서랍', '셋째 서랍', '넷째 서랍']) {
    createSampleScript.mockResolvedValueOnce(sample({ title }));
    await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
    await screen.findByText(title);
  }
  expect(screen.getByRole('button', { name: '수정하기' })).toBeEnabled();
  createSampleScript.mockResolvedValueOnce(sample({ title: '다섯째 서랍', revisions_left: 0 }));
  await fireEvent.press(screen.getByRole('button', { name: '다시 만들기' }));
  await screen.findByText('다섯째 서랍');
  expect(screen.getByRole('button', { name: '수정하기' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '더 짧게' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '다시 만들기' })).toBeEnabled();
});

test('리딩 탭에서 열면 예시 고르기/새로 만들기를 먼저 묻는다', async () => {
  mockParams.mode = 'reading';
  await render(<ScriptCocreateScreen />);
  expect(screen.getByText('어떤 대본으로 할까요?')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '다음' })).toBeDisabled();
  await fireEvent.press(screen.getByText('예시 대본 고르기'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(mockRouter.replace).toHaveBeenCalledWith('/reading/sample');
});

test('리딩 탭에서 새로 만들기를 고르면 감정 단계로 간다', async () => {
  mockParams.mode = 'reading';
  await render(<ScriptCocreateScreen />);
  await fireEvent.press(screen.getByText('새로 만들기'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('어떤 감정을 연기해 볼래요?')).toBeOnTheScreen();
});

test('내 대본 올리기에서 「새로 만들기」를 고르고 오면 처음 고르기 없이 감정부터 묻고, 뒤로 가면 올리기 화면으로 돌아간다', async () => {
  mockParams.mode = 'reading';
  mockParams.start = 'make';
  await render(<ScriptCocreateScreen />);
  expect(screen.queryByText('어떤 대본으로 할까요?')).not.toBeOnTheScreen();
  expect(screen.getByText('어떤 감정을 연기해 볼래요?')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(mockRouter.back).toHaveBeenCalled();
  expect(screen.queryByText('어떤 대본으로 할까요?')).not.toBeOnTheScreen();
});

test('만드는 중에는 iOS 밀어서 나가기를 꺼서 아래 화면이 비치지 않고, 끝나면 다시 켠다(SOMA-966)', async () => {
  createSampleScript.mockReturnValue(new Promise(() => undefined));
  await reachDirection();
  expect(mockScreenOptions[mockScreenOptions.length - 1]?.gestureEnabled).toBe(true);
  void fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  await screen.findByText('30초에서 1분쯤 걸려요. 화면을 닫지 말고 기다려 주세요.');
  expect(mockScreenOptions[mockScreenOptions.length - 1]?.gestureEnabled).toBe(false);
});

test('만드는 중 — 화면을 닫지 말라고 안내하고, 뒤로 가면 코칭 탭 첫 화면으로 간다(코칭 입구에서 열었을 때)', async () => {
  createSampleScript.mockReturnValue(new Promise(() => undefined));
  await reachDirection();
  void fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));

  expect(await screen.findByText('30초에서 1분쯤 걸려요. 화면을 닫지 말고 기다려 주세요.')).toBeOnTheScreen();
  expect(screen.queryByText('화면을 나가도 대본은 계속 만들어져요')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  // 나가면 만든 대본을 다시 찾을 수 없어 먼저 묻는다. 「계속 기다리기」면 남는다.
  expect(await screen.findByText('지금 나가면 만들던 대본이 사라져요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '계속 기다리기' }));
  expect(mockRouter.dismissTo).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  await fireEvent.press(await screen.findByRole('button', { name: '나가기' }));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=coaching'));
  expect(mockRouter.back).not.toHaveBeenCalled();
});

test('만드는 중 — 대본 올리기(리딩)에서 열었으면 안드로이드 뒤로 키·밀어서 나가기도 리딩 탭 첫 화면으로 간다', async () => {
  mockParams.mode = 'reading';
  mockParams.start = 'make';
  createSampleScript.mockReturnValue(new Promise(() => undefined));
  await reachDirection();
  void fireEvent.press(screen.getByRole('button', { name: '대본 만들기' }));
  expect(await screen.findByText('30초에서 1분쯤 걸려요. 화면을 닫지 말고 기다려 주세요.')).toBeOnTheScreen();

  const preventRemove = jest.requireMock('expo-router/react-navigation').usePreventRemove as jest.Mock;
  expect(preventRemove).toHaveBeenLastCalledWith(true, expect.any(Function));
  await act(async () => preventRemove.mock.calls.at(-1)[1]({ data: { action: { type: 'GO_BACK' } } }));
  await fireEvent.press(await screen.findByRole('button', { name: '나가기' }));
  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenCalledWith('/practice?mode=reading'));
});
