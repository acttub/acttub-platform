import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import CoachScriptsScreen from '@/app/coach-scripts';
import { logEvent } from '@/lib/analytics';
import { takeRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';

const mockRouter = { push: jest.fn(), replace: jest.fn(), back: jest.fn() };
let mockParams: Record<string, string> = {};
jest.mock('expo-router', () => ({ useRouter: () => mockRouter, useLocalSearchParams: () => mockParams, Stack: { Screen: () => null } }));
const mockLoadIntoCurrent = jest.fn();
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/practice/session-state', () => ({ setContinueOrigin: jest.fn() }));
const mockListScripts = jest.fn();
const mockGetScriptDetail = jest.fn();
const mockRemembered: Record<string, string[]> = {};
jest.mock('@/lib/reading/store', () => ({
  listScripts: () => mockListScripts(),
  getScriptDetail: (id: string) => mockGetScriptDetail(id),
  rememberedMyRoles: async (id: string) => mockRemembered[id] ?? [],
  loadIntoCurrent: (id: string) => mockLoadIntoCurrent(id),
}));

const card = (id: string, title: string, roles: string[]) => ({
  id,
  title,
  my_character_names: roles,
  dialogue_count: 16,
  recording_count: 0,
  last_practiced_at: null,
  last_activity_at: '2026-10-23T00:00:00Z',
  status: 'new',
  created_at: '2026-10-23T00:00:00Z',
  updated_at: '2026-10-23T00:00:00Z',
});

beforeEach(() => {
  jest.clearAllMocks();
  mockParams = {};
});

describe('연습 탭 ② 촬영하기(purpose=scene) — 찍을 대본 고르기', () => {
  const detail = {
    id: 's1',
    title: '네가 좋아하는 케이크',
    characters: [{ id: 'c1', name: '지훈' }, { id: 'c2', name: '수아' }],
    lines: [
      { id: 'l2', kind: 'dialogue', character_id: 'c1', text: '이 딸기케이크 주려고 잠깐 들른 거야.' },
      { id: 'l3', kind: 'dialogue', character_id: 'c2', text: '여기까진 왜 왔어.' },
    ],
    scenes: [],
  };

  test('제목·문구가 「찍을 대본 고르기」이고, 「다음」은 대본 id·배역을 실어 장면 촬영을 연다', async () => {
    mockParams = { purpose: 'scene' };
    mockListScripts.mockResolvedValue({ scripts: [card('s1', '네가 좋아하는 케이크', ['지훈'])], total_count: 1, in_progress_count: 0 });
    mockGetScriptDetail.mockResolvedValue(detail);
    await render(<CoachScriptsScreen />);

    expect(await screen.findByText('어떤 장면을 찍을까요?')).toBeOnTheScreen();
    expect(screen.getByText('찍을 대본 고르기')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'scene', from: 'step' } }));
    const script = takeRecordScript();
    expect(script).toMatchObject({ scriptId: 's1', role: '지훈', title: '네가 좋아하는 케이크' });
    expect(script?.lines.map((l) => l.mine)).toEqual([true, false]);
    expect(setContinueOrigin).not.toHaveBeenCalled();
  });

  test('배역을 모르면 리딩으로 보내지 않고 배역 고르기 화면으로 간다', async () => {
    mockParams = { purpose: 'scene' };
    mockListScripts.mockResolvedValue({ scripts: [card('s9', '새 대본', [])], total_count: 1, in_progress_count: 0 });
    await render(<CoachScriptsScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: '다음' }));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/scene-role', params: { scriptId: 's9', from: 'step' } }));
    expect(mockLoadIntoCurrent).not.toHaveBeenCalled();
    expect(mockRouter.push).not.toHaveBeenCalledWith('/reading/detail');
  });

  test('맨 위 「대본 없이 찍기」를 고르면 대본 없이 용도 줄이 보이는 촬영을 연다. 첫 대본은 그대로 미리 골라져 있다', async () => {
    mockParams = { purpose: 'scene' };
    mockListScripts.mockResolvedValue({ scripts: [card('s1', '네가 좋아하는 케이크', ['지훈'])], total_count: 1, in_progress_count: 0 });
    await render(<CoachScriptsScreen />);

    const cards = await screen.findAllByRole('radio');
    expect(cards.map((c) => c.props.accessibilityLabel)).toEqual(['대본 없이 찍기', '네가 좋아하는 케이크']);
    expect(screen.getByRole('radio', { name: '네가 좋아하는 케이크', selected: true })).toBeOnTheScreen();

    await fireEvent.press(screen.getByText('대본 없이 찍기'));
    await fireEvent.press(screen.getByRole('button', { name: '다음' }));
    expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai', picker: '1' } });
    expect(takeRecordScript()).toBeNull();
    expect(setContinueOrigin).toHaveBeenCalledWith(null);
    expect(mockGetScriptDetail).not.toHaveBeenCalled();
    expect(logEvent).toHaveBeenCalledWith('scene_start_no_script', { from: 'list' });
  });

  test('대본이 하나도 없어도 「대본 없이 찍기」로 바로 찍는다', async () => {
    mockParams = { purpose: 'scene' };
    mockListScripts.mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
    await render(<CoachScriptsScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: '대본 없이 찍기' }));
    expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai', picker: '1' } });
    expect(logEvent).toHaveBeenCalledWith('scene_start_no_script', { from: 'empty' });
  });

  test('대본 줄을 못 받으면 안내한다', async () => {
    mockParams = { purpose: 'scene' };
    mockListScripts.mockResolvedValue({ scripts: [card('s1', '네가 좋아하는 케이크', ['지훈'])], total_count: 1, in_progress_count: 0 });
    mockGetScriptDetail.mockRejectedValue(new Error('net'));
    await render(<CoachScriptsScreen />);

    await fireEvent.press(await screen.findByRole('button', { name: '다음' }));
    expect(await screen.findByText('대본을 열지 못했어요')).toBeOnTheScreen();
    expect(mockRouter.push).not.toHaveBeenCalled();
  });
});

test('목록을 못 받은 뒤 다시 시도하면 첫 대본이 선택된 채로 열린다', async () => {
  mockListScripts.mockRejectedValueOnce(new Error('일시 오류')).mockResolvedValueOnce({
    scripts: [card('s1', '첫 대본', ['지훈']), card('s2', '다른 대본', ['수아'])],
  });
  await render(<CoachScriptsScreen />);
  expect(await screen.findByText('대본 목록을 불러오지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByRole('radio', { name: '첫 대본', selected: true })).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '다른 대본', selected: false })).toBeOnTheScreen();
  expect(mockListScripts).toHaveBeenCalledTimes(2);
});

test('저장한 대본을 고르고 「다음」을 누르면 장면 칸을 채우고, 촬영 화면에 띄울 대본을 넘기고 카메라로 간다', async () => {
  mockListScripts.mockResolvedValue({ scripts: [card('s1', '네가 좋아하는 케이크', ['지훈']), card('s2', '작은 상자 안의 열쇠', [])], total_count: 2, in_progress_count: 0 });
  mockGetScriptDetail.mockResolvedValue({
    id: 's1',
    title: '네가 좋아하는 케이크',
    characters: [{ id: 'c1', name: '지훈' }, { id: 'c2', name: '수아' }],
    lines: [
      { id: 'l1', kind: 'scene', character_id: null, text: '카페 앞 골목, 저녁' },
      { id: 'l2', kind: 'dialogue', character_id: 'c1', text: '이 딸기케이크 주려고 잠깐 들른 거야.' },
      { id: 'l3', kind: 'dialogue', character_id: 'c2', text: '여기까진 왜 왔어.' },
    ],
    scenes: [],
  });
  await render(<CoachScriptsScreen />);

  expect(await screen.findByText('어떤 대본으로 찍을까요?')).toBeOnTheScreen();
  expect(screen.getByText('대사 16개 · 지훈')).toBeOnTheScreen();
  expect(screen.getByText('대사 16개 · 배역 안 고름')).toBeOnTheScreen();
  // 첫 대본을 미리 골라 둬 「다음」이 처음부터 켜져 있다(UX 가이드 5절, 10/28).
  expect(screen.getByRole('button', { name: '다음' })).toBeEnabled();

  await fireEvent.press(screen.getByText('네가 좋아하는 케이크'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } }));
  expect(mockGetScriptDetail).toHaveBeenCalledWith('s1');
  expect(setContinueOrigin).toHaveBeenCalledWith({
    kind: 'reading',
    scene: { situation: '네가 좋아하는 케이크', character: '지훈', goal: '' },
  });
  expect(takeRecordScript()).toEqual({
    title: '네가 좋아하는 케이크',
    lines: [
      { kind: 'scene', speaker: null, text: '카페 앞 골목, 저녁', mine: false },
      { kind: 'dialogue', speaker: '지훈', text: '이 딸기케이크 주려고 잠깐 들른 거야.', mine: true },
      { kind: 'dialogue', speaker: '수아', text: '여기까진 왜 왔어.', mine: false },
    ],
  });
});

test('리딩 회차가 없어 서버 배역이 비면 대본 만들기 때 기억한 내 배역을 보인다', async () => {
  mockRemembered.s2 = ['민수'];
  mockListScripts.mockResolvedValue({ scripts: [card('s2', '작은 상자 안의 열쇠', [])], total_count: 1, in_progress_count: 0 });
  await render(<CoachScriptsScreen />);
  expect(await screen.findByText('대사 16개 · 민수')).toBeOnTheScreen();
  delete mockRemembered.s2;
});

test('저장한 대본이 없으면 대본 같이 만들기로 보낸다', async () => {
  mockListScripts.mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
  await render(<CoachScriptsScreen />);

  expect(await screen.findByText('아직 저장한 대본이 없어요')).toBeOnTheScreen();
  // 「대본 없이 찍기」는 연습 탭 촬영하기(purpose=scene)에만 있다.
  expect(screen.queryByText('대본 없이 찍기')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '새 대본 같이 만들기' }));
  expect(mockRouter.replace).toHaveBeenCalledWith('/script-cocreate');
});

test('대본을 여는 동안 「다음」은 「여는 중…」으로 바뀐다', async () => {
  mockListScripts.mockResolvedValue({ scripts: [card('s1', '네가 좋아하는 케이크', ['지훈'])], total_count: 1, in_progress_count: 0 });
  mockGetScriptDetail.mockReturnValue(new Promise(() => undefined));
  await render(<CoachScriptsScreen />);

  await fireEvent.press(await screen.findByText('네가 좋아하는 케이크'));
  await fireEvent.press(screen.getByRole('button', { name: '다음' }));
  expect(screen.getByText('여는 중…')).toBeOnTheScreen();
  // 「새 대본 같이 만들기」는 주 버튼 위의 글자 버튼이다.
  await fireEvent.press(screen.getByRole('button', { name: '새 대본 같이 만들기' }));
  expect(mockRouter.replace).toHaveBeenCalledWith('/script-cocreate');
});
