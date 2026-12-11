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
  (useCloudVoice as jest.Mock).mockImplementation(() => voice);
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [rooftop, cafe], total_count: 2, in_progress_count: 0 });
  (listSessions as jest.Mock).mockResolvedValue([{ id: 'r0', status: 'completed', progress: null }, { id: 'r1', status: 'completed', progress: null }]);
  (hasSeenReadingTutorial as jest.Mock).mockResolvedValue(true);
  (hasSeenSpotlight as jest.Mock).mockResolvedValue(true);
  (api.listPracticeGroups as jest.Mock).mockResolvedValue({ groups: [] });
  (api.getPracticeNote as jest.Mock).mockResolvedValue({ next_take: null, report: null });
  (api.getPracticeJournal as jest.Mock).mockRejectedValue(new Error('none'));
});

describe('단계 칸', () => {
  test('질문 제목과 대사 익히기 · 촬영하기 · 코칭 받기를 보이고, 누르면 새 대본·찍을 대본 고르기·코칭 시작으로 간다', async () => {
    await render(<PracticePage />);
    await screen.findByText('옥상 장면');
    expect(screen.getByText('오늘은 어떤 연습을 할까요?')).toBeOnTheScreen();
    expect(screen.getByText('대사 익히기')).toBeOnTheScreen();
    expect(screen.getByText('촬영하기')).toBeOnTheScreen();
    expect(screen.getByText('코칭 받기')).toBeOnTheScreen();

    await fireEvent.press(screen.getByRole('button', { name: '대사 익히기, 대본을 소리 내 읽어요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/reading/new');
    await fireEvent.press(screen.getByRole('button', { name: '촬영하기, 대본 보며 찍어요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/coach-scripts', params: { purpose: 'scene' } });
    // 코칭을 한 번도 안 했으면 목적을 묻지 않는 첫 코칭.
    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기, 영상이나 말로 물어봐요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith({ pathname: '/upload', params: { first: '1' } });
    expect(logged('practice_step_tap')).toEqual([{ step: 'read' }, { step: 'shoot' }, { step: 'coach' }]);
  });

  test('코칭한 적이 있으면 ③은 새 연습 준비로 간다', async () => {
    (api.listPracticeGroups as jest.Mock).mockResolvedValue({ groups: [coachedGroup('다른 장면')] });
    await render(<PracticePage />);
    await screen.findByText('최근 코칭');
    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기, 영상이나 말로 물어봐요' }));
    expect(mockRouter.push).toHaveBeenLastCalledWith('/upload');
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
    expect(screen.getByText('대사 익히기')).toBeOnTheScreen();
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
    // 카드는 없다(12/8) — 옥상 장면 줄의 글자 버튼 하나.
    expect(screen.getAllByRole('button', { name: '이 장면 찍기' })).toHaveLength(1);

    await fireEvent.press(screen.getByRole('button', { name: '코칭 받기' }));
    expect(startSceneCoaching).toHaveBeenCalledWith(mockRouter, null, expect.objectContaining({ id: 's4' }), mockTakes.s4);
    expect(logged('practice_next_tap')).toEqual([{ action: 'coach' }]);
  });

  test('줄의 「이 장면 찍기」는 배역을 모르면 리딩 대신 배역 고르기 화면으로 보낸다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [card({ my_character_names: [] })], total_count: 1, in_progress_count: 0 });
    await render(<PracticePage />);
    await screen.findByTestId('practice-row-status-s1');
    await fireEvent.press(screen.getByRole('button', { name: '이 장면 찍기' }));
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
