import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';

import PracticePage from '@/components/practice/reading-pane';
import { useCloudVoice } from '@/hooks/use-cloud-voice';
import { startSceneCoaching } from '@/hooks/scene-coaching';
import { logEvent } from '@/lib/analytics';
import { rememberRead, resetLastReads } from '@/lib/last-reads';
import { api } from '@/lib/api';
import { hasSeenReadingTutorial, hasSeenSpotlight } from '@/lib/guide-state';
import { getScriptDetail, listScripts, listSessions, loadIntoCurrent } from '@/lib/reading/store';
import type { PracticeGroup, PracticeRound } from '@/lib/practice/types';
import type { ScriptCard } from '@/lib/reading/types';

/**
 * 연습 탭 한 페이지(시안 B3 + 촬영 단계) — 단계 칸 셋, 「다음 할 일」 카드의 단계별 글·버튼, 대본 줄의 다음 할 일, 코칭 구역, 첫 사용자.
 * 리딩 목록 자체(검색·더보기·입구 뼈대 등)는 tests/screens/tabs-reading.test.tsx 가 본다.
 */
const mockRouter = { push: jest.fn(), replace: jest.fn(), back: jest.fn(), navigate: jest.fn() };
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useFocusEffect: (effect: () => void | (() => void)) => useEffect(effect, [effect]),
  };
});
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({
  api: { getScriptImport: jest.fn(), listPracticeGroups: jest.fn(), getPracticeNote: jest.fn(), getPracticeJournal: jest.fn() },
}));
jest.mock('@/lib/reading/store', () => ({
  listScripts: jest.fn(),
  deleteScript: jest.fn(),
  loadIntoCurrent: jest.fn(),
  updateScriptMeta: jest.fn(),
  listSessions: jest.fn(async () => []),
  fetchSession: jest.fn(),
  setCurrentSession: jest.fn(),
  getScriptDetail: jest.fn(),
  rememberedMyRoles: jest.fn(async () => []),
}));
jest.mock('@/lib/guide-state', () => ({
  hasSeenReadingTutorial: jest.fn(),
  hasSeenSpotlight: jest.fn(),
  markReadingTutorialSeen: jest.fn(async () => undefined),
  markSpotlightSeen: jest.fn(async () => undefined),
  markTutorialSeen: jest.fn(async () => undefined),
}));
jest.mock('@/hooks/use-cloud-voice', () => ({ useCloudVoice: jest.fn() }));
jest.mock('@/hooks/use-unread-notifications', () => ({ useUnreadNotifications: () => ({ count: 0, badge: null }) }));
jest.mock('@/hooks/use-waiting-upload', () => ({ useWaitingUpload: () => ({ card: null, error: null, busy: false, retry: jest.fn(), begin: jest.fn() }) }));
jest.mock('@/hooks/scene-coaching', () => ({ startSceneCoaching: jest.fn(async () => undefined) }));
jest.mock('@/components/ad-slot', () => ({ AdSlot: () => null }));
// 이 기기의 ②③ 기록 — 저장소 대신 시험이 정한다. 판정(practiceStepOf 등)은 실제 코드.
let mockTakes: Record<string, { takenAt?: number; coachedAt?: number; pendingId?: string }> = {};
jest.mock('@/lib/practice/scene-takes', () => ({
  ...jest.requireActual('@/lib/practice/scene-takes'),
  knownSceneTakes: () => null,
  loadSceneTakes: async () => mockTakes,
}));

const T = Date.parse('2026-11-20T10:00:00Z');
const iso = (ms: number) => new Date(ms).toISOString();
function card(overrides: Partial<ScriptCard>): ScriptCard {
  return {
    id: 's1',
    title: '옥상 장면',
    my_character_names: ['민지'],
    dialogue_count: 12,
    recording_count: 3,
    last_practiced_at: iso(T),
    last_activity_at: iso(T),
    status: 'completed',
    created_at: iso(T),
    updated_at: iso(T),
    ...overrides,
  };
}
const rooftop = card({});
const cafe = card({ id: 's2', title: '카페 장면', my_character_names: [], status: 'no_cast', last_practiced_at: null });
const noted = (id: string): PracticeRound =>
  ({ id, ordinal: 1, created_at: iso(T + 5000), stage: 'done', message_count: 4, note: { id: `n-${id}`, title: '노트', kind: 'action' }, conversation_id: null, previous_conversations: [] }) as unknown as PracticeRound;
const coachedGroup = (title: string): PracticeGroup => ({
  root_id: 'g1',
  title,
  ordinal_count: 1,
  in_progress_practice_id: null,
  favorite: false,
  hidden_at: null,
  last_practiced_at: iso(T + 5000),
  poster_url: null,
  practices: [noted('p1')],
});

const voice = { status: null, enabled: false, busy: false, enable: jest.fn(), disable: jest.fn(), refresh: jest.fn(async () => null), consentSheet: null };
const logged = (name: string) => (logEvent as jest.Mock).mock.calls.filter(([n]) => n === name).map(([, p]) => p);

beforeEach(() => {
  jest.clearAllMocks();
  mockTakes = {};
  // 지난번 그린 권유 카드(readingResume)가 다음 시험의 첫 화면으로 새지 않게.
  resetLastReads();
  (useCloudVoice as jest.Mock).mockImplementation(() => voice);
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [rooftop, cafe], total_count: 2, in_progress_count: 0 });
  (listSessions as jest.Mock).mockResolvedValue([{ id: 'r0', status: 'completed', progress: null }, { id: 'r1', status: 'completed', progress: null }]);
  (hasSeenReadingTutorial as jest.Mock).mockResolvedValue(true);
  (hasSeenSpotlight as jest.Mock).mockResolvedValue(true);
  (api.listPracticeGroups as jest.Mock).mockResolvedValue({ groups: [] });
  (api.getPracticeNote as jest.Mock).mockResolvedValue({ next_take: null, report: null });
  (api.getPracticeJournal as jest.Mock).mockRejectedValue(new Error('none'));
});

describe('액티 권유', () => {
  test('리딩을 끝낸 대본이면 찍자고 권하고, 「이 장면 찍기」로 바로 찍기를 시작한다', async () => {
    // 배역을 모르는 대본 — 찍기 시작은 배역 고르기 화면을 거친다(useSceneStart).
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ my_character_names: [] }), cafe], total_count: 2, in_progress_count: 0 });
    await render(<PracticePage />);
    const bubble = await screen.findByTestId('practice-suggest');
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('「옥상 장면」 리딩 2번 했어요. 이제 찍어 볼까요?'));
    expect(bubble).toBeOnTheScreen();
    expect(screen.getByText('대사 익히기 → 촬영하기 → 코칭 받기 순서로 이어져요')).toBeOnTheScreen();
    expect(logged('practice_suggest_view')).toContainEqual({ kind: 'read' });
    await fireEvent.press(screen.getByTestId('practice-suggest-go'));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/scene-role', params: { scriptId: 's1', from: 'card' } }));
    expect(logged('practice_suggest_tap')).toEqual([{ kind: 'read', button: 'go' }]);
    expect(logged('practice_next_tap')).toEqual([{ action: 'shoot' }]);
  });

  test('찍은 대본이 가장 최근이면 코칭을 권한다 — 대본 여러 개 중 마지막으로 다룬 것', async () => {
    (listScripts as jest.Mock).mockResolvedValue({
      scripts: [rooftop, card({ id: 's4', title: '버스 장면', last_practiced_at: iso(T - 9000) }), cafe],
      total_count: 3,
      in_progress_count: 0,
    });
    mockTakes = { s4: { takenAt: T + 5000, pendingId: 'p4' } };
    await render(<PracticePage />);
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('「버스 장면」 찍어 뒀어요. 코치에게 보여 줄까요?'));
    await fireEvent.press(screen.getByTestId('practice-suggest-go'));
    expect(startSceneCoaching).toHaveBeenCalledWith(mockRouter, null, expect.objectContaining({ id: 's4' }), mockTakes.s4);
    expect(logged('practice_suggest_tap')).toEqual([{ kind: 'shot', button: 'go' }]);
  });

  test('리딩 중이면 읽은 줄까지 말하고 이어 읽기는 시작 화면으로 간다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ status: 'reading' })], total_count: 1, in_progress_count: 1 });
    (listSessions as jest.Mock).mockResolvedValue([{ id: 'r1', status: 'in_progress', progress: { done: 3, total: 9 } }]);
    (loadIntoCurrent as jest.Mock).mockResolvedValue(true);
    await render(<PracticePage />);
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('「옥상 장면」 9줄 중 3줄까지 읽었어요. 이어서 읽어 볼까요?'));
    await fireEvent.press(screen.getByTestId('practice-suggest-go'));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith('/reading/range'));
  });

  test('「다른 연습」을 누르면 화면 안에 대사 익히기 · 촬영하기 · 코칭 받기가 펼쳐지고 고를 수 있다', async () => {
    await render(<PracticePage />);
    await screen.findByText('옥상 장면');
    expect(screen.queryByRole('button', { name: '촬영하기, 대본 보며 찍어요' })).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '다른 연습' }));
    expect(logged('practice_suggest_tap')).toContainEqual({ kind: 'read', button: 'other' });

    // 대본이 있으면 새 대본 화면을 거치지 않고 마지막으로 다룬 대본의 시작 화면으로 간다(SOMA-1269).
    (loadIntoCurrent as jest.Mock).mockResolvedValue(true);
    await fireEvent.press(screen.getByRole('button', { name: '대사 익히기, 대본을 소리 내 읽어요' }));
    await waitFor(() => expect(mockRouter.push).toHaveBeenLastCalledWith('/reading/range'));
    expect(mockRouter.push).not.toHaveBeenCalledWith('/reading/new');
    await fireEvent.press(screen.getByRole('button', { name: '촬영하기, 대본 보며 찍어요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/coach-scripts', params: { purpose: 'scene' } });
    // 코칭을 한 번도 안 했으면 목적을 묻지 않는 첫 코칭.
    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기, 찍은 영상을 보고 코칭해요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/upload', params: { first: '1' } });
    // 네 번째 칸은 액티 채팅(SOMA-1423).
    await fireEvent.press(screen.getByRole('button', { name: '액티한테 질문하기, 연기 고민, 뭐든 물어봐요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/acti-chat', params: { from: 'practice' } });
    expect(logged('practice_step_tap')).toEqual([{ step: 'read', to: 'start' }, { step: 'shoot' }, { step: 'coach' }, { step: 'ask' }]);

    // 다시 누르면 접힌다.
    await fireEvent.press(screen.getByRole('button', { name: '다른 연습' }));
    expect(screen.queryByRole('button', { name: '촬영하기, 대본 보며 찍어요' })).not.toBeOnTheScreen();
  });

  test('코칭한 적이 있으면 ③은 새 연습 준비로 간다', async () => {
    (api.listPracticeGroups as jest.Mock).mockResolvedValue({ groups: [coachedGroup('다른 장면')] });
    await render(<PracticePage />);
    await screen.findByText('최근 코칭');
    await fireEvent.press(screen.getByRole('button', { name: '다른 연습' }));
    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기, 찍은 영상을 보고 코칭해요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/upload');
  });

  test('홈이 받아 둔 대본 목록으로 들어와도 받기가 끝날 때까지 회색 말풍선이고, 「새 대본」 권유를 먼저 보이지 않는다', async () => {
    // 홈이 이미 받은 목록 — 이번 실행에서 정한 권유(readingResume)는 아직 없다.
    rememberRead('readingScripts', { scripts: [rooftop, cafe], total_count: 2, in_progress_count: 0 });
    let resolveSessions: (v: unknown) => void = () => undefined;
    (listSessions as jest.Mock).mockReturnValue(new Promise((r) => (resolveSessions = r)));
    await render(<PracticePage />);
    expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
    expect(screen.getByTestId('practice-suggest')).toBeOnTheScreen();
    expect(screen.queryByTestId('practice-suggest-message')).not.toBeOnTheScreen();
    expect(screen.queryByTestId('practice-suggest-go')).not.toBeOnTheScreen();
    expect(logged('practice_suggest_view')).toEqual([]);

    resolveSessions([{ id: 'r0', status: 'completed', progress: null }, { id: 'r1', status: 'completed', progress: null }]);
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('「옥상 장면」 리딩 2번 했어요. 이제 찍어 볼까요?'));
    expect(logged('practice_suggest_view')).toEqual([{ kind: 'read' }]);
  });

  test('리딩 중인데 이어 읽을 회차를 못 찾으면 「새 대본」 대신 줄 수 없이 이어 읽자고 권한다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ status: 'reading' })], total_count: 1, in_progress_count: 1 });
    (listSessions as jest.Mock).mockRejectedValue(new Error('offline'));
    await render(<PracticePage />);
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('「옥상 장면」 읽던 중이에요. 이어서 읽어 볼까요?'));
    expect(logged('practice_suggest_view')).toEqual([{ kind: 'reading' }]);
  });

  test('대본이 없으면 「대사 익히기」는 예시 대본 고르기를 펼친 새 대본 화면으로 간다(SOMA-1269)', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
    await render(<PracticePage />);
    expect(await screen.findByText('내 대본 올리기')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: '다른 연습' }));
    await fireEvent.press(screen.getByRole('button', { name: '대사 익히기, 대본을 소리 내 읽어요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/reading/new', params: { start: 'sample' } });
    expect(logged('practice_step_tap')).toEqual([{ step: 'read', to: 'new_sample' }]);
    expect(loadIntoCurrent).not.toHaveBeenCalled();
  });

  test('대본이 없는 첫 사용자는 새 대본 읽기를 권하고 아래 입구는 그대로', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
    await render(<PracticePage />);
    expect(await screen.findByText('내 대본 올리기')).toBeOnTheScreen();
    await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent('대본 하나로 시작해 볼까요?'));
    await fireEvent.press(screen.getByRole('button', { name: '새 대본 읽기' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/reading/new');
    expect(logged('practice_suggest_view')).toEqual([{ kind: 'start' }]);
    expect(logged('practice_suggest_tap')).toEqual([{ kind: 'start', button: 'go' }]);
  });
});

describe('다음 할 일 카드', () => {
  test('카드는 없다(12/8) — 리딩 중이면 대본 줄의 「연습하기」가 시작 화면(구간·배역 고르기)으로 간다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ status: 'reading' })], total_count: 1, in_progress_count: 1 });
    (listSessions as jest.Mock).mockResolvedValue([{ id: 'r1', status: 'in_progress', progress: { done: 3, total: 9 } }]);
    await render(<PracticePage />);
    expect(await screen.findByTestId('practice-row-status-s1')).toBeOnTheScreen();
    expect(screen.queryByTestId(/^practice-next-/)).not.toBeOnTheScreen();
    expect(screen.queryByText(/멈췄어요/)).not.toBeOnTheScreen();
    (loadIntoCurrent as jest.Mock).mockResolvedValue(true);
    await fireEvent.press(screen.getByRole('button', { name: '연습하기' }));
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith('/reading/range'));
    expect(mockRouter.push).not.toHaveBeenCalledWith('/reading/play');
    expect(logged('practice_next_tap')).toEqual([{ action: 'read' }]);
  });

  test('첫 사용자(대본 없음)는 카드 없이 지금 리딩 첫 화면의 입구 그대로', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
    await render(<PracticePage />);
    expect(await screen.findByText('내 대본 올리기')).toBeOnTheScreen();
    expect(screen.queryByTestId(/^practice-next-/)).not.toBeOnTheScreen();
  });
});

describe('대본 줄의 다음 할 일', () => {
  test('줄마다 상태 한 줄과 글자 버튼 하나 — 새 대본은 둘 다 없다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({
      scripts: [rooftop, card({ id: 's4', title: '버스 장면', last_practiced_at: iso(T - 9000) }), cafe],
      total_count: 3,
      in_progress_count: 0,
    });
    mockTakes = { s4: { takenAt: T - 5000, pendingId: 'p4' } };
    await render(<PracticePage />);
    await screen.findByTestId('practice-row-status-s1');

    expect(screen.getByTestId('practice-row-status-s1')).toHaveTextContent('리딩 끝 · 찍을 차례');
    expect(screen.getByTestId('practice-row-status-s4')).toHaveTextContent('찍었어요 · 코칭 받을 차례');
    expect(screen.queryByTestId('practice-row-status-s2')).not.toBeOnTheScreen();
    expect(screen.getByRole('button', { name: '코칭 받기' })).toBeOnTheScreen();
    // 옥상 장면 줄의 글자 버튼 하나 + 맨 위 액티 권유(옥상 장면이 마지막으로 다룬 대본) 하나.
    expect(screen.getAllByRole('button', { name: '이 장면 찍기' })).toHaveLength(2);

    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기' }));
    expect(startSceneCoaching).toHaveBeenCalledWith(mockRouter, null, expect.objectContaining({ id: 's4' }), mockTakes.s4);
    expect(logged('practice_next_tap')).toEqual([{ action: 'coach' }]);
  });

  test('줄의 「이 장면 찍기」는 배역을 모르면 리딩 대신 배역 고르기 화면으로 보낸다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ my_character_names: [] })], total_count: 1, in_progress_count: 0 });
    await render(<PracticePage />);
    await screen.findByTestId('practice-row-status-s1');
    // 맨 위 권유 버튼과 이름이 같다 — 줄의 것은 뒤에 있다.
    await fireEvent.press(screen.getAllByRole('button', { name: '이 장면 찍기' }).at(-1)!);
    await waitFor(() => expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/scene-role', params: { scriptId: 's1', from: 'row' } }));
    expect(loadIntoCurrent).not.toHaveBeenCalled();
    expect(getScriptDetail).not.toHaveBeenCalled();
    expect(logged('practice_next_tap')).toEqual([{ action: 'shoot' }]);
  });
});

test('최근 코칭 구역 — 내 대본 아래에 메모 카드·최근 코칭과 연습 기록 바로가기', async () => {
  (api.listPracticeGroups as jest.Mock).mockResolvedValue({ groups: [coachedGroup('다른 장면')] });
  await render(<PracticePage />);
  expect(await screen.findByText('최근 코칭')).toBeOnTheScreen();
  expect(screen.getByText('저번 코치 메모')).toBeOnTheScreen();
  // 「다른 방법으로 코칭 받기」 카드는 12/9에 뺐다.
  expect(screen.queryByRole('button', { name: '다른 방법으로 코칭 받기' })).not.toBeOnTheScreen();
  const hosts = screen.container.queryAll((node) => typeof node.type === 'string');
  const at = (el: unknown) => hosts.indexOf(el as (typeof hosts)[number]);
  expect(at(screen.getByText('업로드한 대본'))).toBeLessThan(at(screen.getByText('최근 코칭')));
  await fireEvent.press(screen.getByRole('button', { name: '지난 코칭 다시 보기' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/history');
});

describe('앱을 켤 때 미리 받아 둔 이어 읽기 카드', () => {
  afterEach(() => resetLastReads());

  test('단계가 없는 예전 모양 카드가 남아 있어도 멈추지 않고 목록을 그린다 (1.2.0 QA 12/1, 카드는 12/8에 뺐다)', async () => {
    // 홈이 받아 둔 목록이 있으면 탭은 첫 화면부터 카드를 그린다 — 실제 앱에서 멈춘 경로.
    rememberRead('readingScripts', { scripts: [rooftop, cafe], total_count: 2, in_progress_count: 0 });
    rememberRead('readingResume', { script: rooftop, session: { id: 'r9', status: 'in_progress', progress: { done: 1, total: 3 } } });
    await render(<PracticePage />);
    expect(await screen.findByTestId('practice-row-status-s1')).toBeOnTheScreen();
    expect(screen.queryByTestId(/^practice-next-/)).not.toBeOnTheScreen();
  });
});
