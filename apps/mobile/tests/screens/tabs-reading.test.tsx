import { act, fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { StyleSheet } from 'react-native';

import ReadingList from '@/components/practice/reading-pane';
import { setFirstTimeState } from '@/lib/practice/first-time';
import { SpotlightHost } from '@/components/spotlight-guide';
import { useCloudVoice } from '@/hooks/use-cloud-voice';
import { ApiError } from '@/lib/api-request';
import { rememberRead, resetLastReads } from '@/lib/last-reads';
import { hasSeenReadingTutorial, hasSeenSpotlight, markReadingTutorialSeen, markSpotlightSeen } from '@/lib/guide-state';
import { deleteScript, listScripts, listSessions, loadIntoCurrent, updateScriptMeta } from '@/lib/reading/store';
import type { ScriptCard } from '@/lib/reading/types';
import { rememberSkeletonHints } from '@/lib/skeleton-hint';

const mockRouter = { push: jest.fn(), replace: jest.fn(), back: jest.fn(), navigate: jest.fn() };

jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useFocusEffect: (effect: () => void | (() => void)) => useEffect(effect, [effect]),
  };
});
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { listPracticeGroups: jest.fn(() => new Promise(() => undefined)) } }));
// 연습 탭 한 페이지의 코칭 구역·단계 동작은 tests/screens/practice-page.test.tsx 가 본다.
jest.mock('@/components/practice/coaching-pane', () => ({ __esModule: true, default: () => null }));
jest.mock('@/hooks/scene-coaching', () => ({ startSceneCoaching: jest.fn() }));
jest.mock('@/lib/reading/store', () => ({
  listScripts: jest.fn(),
  deleteScript: jest.fn(),
  loadIntoCurrent: jest.fn(),
  updateScriptMeta: jest.fn(),
  listSessions: jest.fn(async () => []),
  fetchSession: jest.fn(),
  setCurrentSession: jest.fn(),
}));
jest.mock('@/lib/guide-state', () => ({
  hasSeenReadingTutorial: jest.fn(),
  hasSeenSpotlight: jest.fn(),
  markReadingTutorialSeen: jest.fn(async () => undefined),
  markSpotlightSeen: jest.fn(async () => undefined),
  markTutorialSeen: jest.fn(async () => undefined),
}));
jest.mock('@/hooks/use-cloud-voice', () => ({ useCloudVoice: jest.fn() }));
// 머리 알림 종(SOMA-1120)이 읽는 안 읽은 알림 수.
const mockUnread = { count: 0, badge: null };
jest.mock('@/hooks/use-unread-notifications', () => ({ useUnreadNotifications: () => mockUnread }));

const voice = {
  status: null as null | { available: boolean; consent: string; free_until: string | null },
  enabled: false,
  busy: false,
  enable: jest.fn(async () => true),
  disable: jest.fn(async () => undefined),
  refresh: jest.fn(async () => null),
  consentSheet: null,
};

const now = new Date();
const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1, 12).toISOString();

function card(overrides: Partial<ScriptCard>): ScriptCard {
  return {
    id: 's1',
    title: '옥상 장면',
    my_character_names: ['민지'],
    dialogue_count: 12,
    recording_count: 3,
    last_practiced_at: yesterday,
    last_activity_at: yesterday,
    status: 'reading',
    created_at: yesterday,
    updated_at: yesterday,
    ...overrides,
  };
}

const rooftop = card({});
const cafe = card({
  id: 's2',
  title: '카페 장면',
  my_character_names: [],
  status: 'no_cast',
  last_practiced_at: null,
  last_activity_at: '2026-05-25T03:00:00Z',
});
const done = card({ id: 's3', title: '끝난 장면', status: 'completed', last_activity_at: 'not-a-date' });

beforeEach(() => {
  jest.clearAllMocks();
  Object.assign(voice, { status: null, enabled: false, busy: false });
  (useCloudVoice as jest.Mock).mockImplementation(() => voice);
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [rooftop, cafe, done], total_count: 3, in_progress_count: 1 });
  (hasSeenReadingTutorial as jest.Mock).mockResolvedValue(true);
  (hasSeenSpotlight as jest.Mock).mockResolvedValue(true);
});

test('대본 카드마다 배역·대사 수·상태를 보여 준다', async () => {
  await render(<ReadingList />);

  expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
  expect(listScripts).toHaveBeenCalledWith('');
  expect(voice.refresh).toHaveBeenCalled();
  expect(screen.getByText('업로드한 대본')).toBeOnTheScreen();
  expect(screen.getByText('전체 3개')).toBeOnTheScreen();
  expect(screen.getAllByText('민지 · 대사 12개')).toHaveLength(2);
  expect(screen.getByText('배역 미선택 · 대사 12개')).toBeOnTheScreen();
  // 줄 아래 상태 한 줄 — 연습 중은 「대사 익히는 중」, 끝낸 대본은 「찍을 차례」, 배역을 안 고른 새 대본은 없다.
  expect(screen.getByTestId('practice-row-status-s1')).toHaveTextContent('대사 익히는 중');
  expect(screen.getByTestId('practice-row-status-s3')).toHaveTextContent('리딩 끝 · 찍을 차례');
  expect(screen.queryByTestId('practice-row-status-s2')).not.toBeOnTheScreen();
  expect(screen.queryByText('고품질 AI 목소리로 리딩해요')).not.toBeOnTheScreen();
  // 연습 탭 한 페이지 — 큰 제목은 「연습」
  expect(screen.getByRole('header', { name: '연습' })).toBeOnTheScreen();
});

test('상세에서 돌아온 첫 화면은 목록을 다시 받기 전에도 방금 읽은 줄과 끝낸 회차 수를 보여 준다', async () => {
  await render(<ReadingList />);
  expect(await screen.findByTestId('practice-row-status-s1')).toHaveTextContent(/^대사 익히는 중$/);
  expect(screen.getByTestId('practice-row-status-s3')).toHaveTextContent('리딩 끝 · 찍을 차례');

  try {
    rememberRead('readingSessions:s1', { sessions: [{ status: 'in_progress', progress: { done: 0, total: 22 } }] });
    rememberRead('readingSessions:s3', { sessions: [{ status: 'completed' }, { status: 'in_progress' }, { status: 'completed' }] });
    await screen.rerender(<ReadingList />);
    expect(listScripts).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId('practice-row-status-s1')).toHaveTextContent('대사 익히는 중 · 22줄 중 0줄');
    expect(screen.getByTestId('practice-row-status-s3')).toHaveTextContent('리딩 2번 · 찍을 차례');
  } finally {
    resetLastReads();
  }
});

test('이어 읽을 회차가 있어도 카드는 없고(12/8), 그 대본 줄에 「연습하기」 하나 — 이어 읽기는 맨 위 액티 권유 한 줄이 맡는다(SOMA-1299)', async () => {
  (listSessions as jest.Mock).mockResolvedValue([{ id: 'r1', status: 'in_progress', progress: { done: 8, total: 15 } }]);
  await render(<ReadingList />);

  await screen.findByTestId('practice-row-status-s1');
  expect(screen.queryByTestId('practice-next-reading')).not.toBeOnTheScreen();
  expect(screen.queryByText(/멈췄어요/)).not.toBeOnTheScreen();
  expect(screen.getAllByText('연습하기')).toHaveLength(1);
  // 권유의 「이어서 읽기」는 멈춘 줄이 아니라 시작 화면으로 간다(tests/screens/practice-page.test.tsx).
  await waitFor(() => expect(screen.getByTestId('practice-suggest-message')).toHaveTextContent(/15줄 중 8줄까지 읽었어요/));
  expect(screen.getAllByText('이어서 읽기')).toHaveLength(1);
});

test('새 대본이 지난 기록(업로드한 대본)보다 위다(SOMA-1123)', async () => {
  (listSessions as jest.Mock).mockResolvedValue([{ id: 'r1', status: 'in_progress', progress: { done: 8, total: 15 } }]);
  await render(<ReadingList />);
  await screen.findByText('업로드한 대본');
  const hosts = screen.container.queryAll((node) => typeof node.type === 'string');
  const at = (el: unknown) => hosts.indexOf(el as (typeof hosts)[number]);
  expect(at(screen.getByTestId('reading-new-entry'))).toBeLessThan(at(screen.getByText('업로드한 대본')));
});

test('대본이 없으면 새 대본으로 시작하라고 안내한다', async () => {
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
  await render(<ReadingList />);

  // pen R1.13 — 큰 「리딩」 제목과 설명, 그라데이션 입구 카드 셋. 카드를 누르면 바로 들어간다(「다음」 없음).
  expect(await screen.findByText('대사를 같이 맞춰 읽으며\n연기 감각을 키워보세요.')).toBeOnTheScreen();
  expect(screen.queryByText('업로드한 대본')).not.toBeOnTheScreen();
  expect(screen.queryByText('새 대본')).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '다음' })).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('내 대본 올리기'));
  // 같은 고르기를 한 번 더 보이지 않고 바로 파일 고르기 창을 연다(10/29).
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/reading/new', params: { pick: 'file' } });
  expect(screen.getByText('파일 · 글 붙여넣기')).toBeOnTheScreen();
  expect(screen.getByText('대본이 없어도 바로 해 볼 수 있어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('예시 대본으로 시작하기'));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/reading/sample');
  expect(screen.getByRole('header', { name: '리딩' })).toBeOnTheScreen();
});

test('새 대본 버튼은 고르기 창 없이 바로 내 대본 올리기로 간다', async () => {
  await render(<ReadingList />);
  await screen.findByText('옥상 장면');
  await fireEvent.press(screen.getByText('새 대본'));
  expect(mockRouter.push).toHaveBeenCalledWith('/reading/new');
  expect(screen.queryByText('내 대본 올리기')).not.toBeOnTheScreen();
});

test('검색어는 잠깐 기다렸다가 서버에 묻고, 맞는 대본이 없으면 그렇게 말한다', async () => {
  await render(<ReadingList />);
  await screen.findByText('옥상 장면');
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 3, in_progress_count: 1 });

  await fireEvent.changeText(screen.getByPlaceholderText('작품명 또는 배역 검색'), '햄릿');
  expect(listScripts).toHaveBeenCalledTimes(1);

  expect(await screen.findByText('검색 결과가 없어요')).toBeOnTheScreen();
  expect(screen.getByText('작품명이나 배역 이름으로 찾아보세요')).toBeOnTheScreen();
  expect(listScripts).toHaveBeenLastCalledWith('햄릿');
  expect(screen.getByText('업로드한 대본')).toBeOnTheScreen();
  expect(screen.queryByText('대사를 같이 맞춰 읽으며\n연기 감각을 키워보세요.')).not.toBeOnTheScreen();
});

test('늦게 온 이전 검색 결과는 버린다', async () => {
  // 검색칸은 첫 목록을 받은 뒤에 보인다(SOMA-932) — 첫 목록을 받고, 느린 검색 뒤에 빠른 검색을 이어 친다.
  let resolveFirst: (v: unknown) => void = () => undefined;
  (listScripts as jest.Mock)
    .mockResolvedValueOnce({ scripts: [cafe], total_count: 1, in_progress_count: 0 })
    .mockReturnValueOnce(new Promise((r) => (resolveFirst = r)))
    .mockResolvedValueOnce({ scripts: [cafe], total_count: 1, in_progress_count: 0 });
  await render(<ReadingList />);
  await fireEvent.changeText(await screen.findByPlaceholderText('작품명 또는 배역 검색'), '옥상');
  await act(async () => { await new Promise((r) => setTimeout(r, 400)); });
  await fireEvent.changeText(screen.getByPlaceholderText('작품명 또는 배역 검색'), '카페');
  await waitFor(() => expect(listScripts).toHaveBeenCalledTimes(3));

  expect(await screen.findByText('카페 장면')).toBeOnTheScreen();
  await act(async () => resolveFirst({ scripts: [rooftop], total_count: 1, in_progress_count: 1 }));
  expect(screen.queryByText('옥상 장면')).not.toBeOnTheScreen();
});

test('늦게 실패한 이전 요청은 오류로 덮지 않는다', async () => {
  let rejectFirst: (e: unknown) => void = () => undefined;
  (listScripts as jest.Mock)
    .mockResolvedValueOnce({ scripts: [cafe], total_count: 1, in_progress_count: 0 })
    .mockReturnValueOnce(new Promise((_, reject) => (rejectFirst = reject)))
    .mockResolvedValueOnce({ scripts: [cafe], total_count: 1, in_progress_count: 0 });
  await render(<ReadingList />);
  await fireEvent.changeText(await screen.findByPlaceholderText('작품명 또는 배역 검색'), '옥상');
  await act(async () => { await new Promise((r) => setTimeout(r, 400)); });
  await fireEvent.changeText(screen.getByPlaceholderText('작품명 또는 배역 검색'), '카페');
  await waitFor(() => expect(listScripts).toHaveBeenCalledTimes(3));

  expect(await screen.findByText('카페 장면')).toBeOnTheScreen();
  await act(async () => rejectFirst(new Error('down')));
  expect(screen.queryByText('대본 목록을 불러오지 못했어요')).not.toBeOnTheScreen();
});

test('목록을 못 불러오면 다시 시도할 수 있다', async () => {
  (listScripts as jest.Mock).mockRejectedValueOnce(new ApiError(503, '서버 오류'));
  await render(<ReadingList />);

  expect(await screen.findByText('대본 목록을 불러오지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('다시 시도'));

  expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
  expect(screen.queryByText('대본 목록을 불러오지 못했어요')).not.toBeOnTheScreen();
});

// 당기기 제스처는 ScrollView 의 refreshControl 이 받는다. 테스트 렌더러에는 제스처가 없어 그 요소를 꺼내 직접 다룬다.
const refreshControl = () =>
  screen.container.queryAll((node) => node.props.refreshControl !== undefined)[0].props.refreshControl;

test('맨 위에서 당기면 표시가 뜨고 목록을 다시 불러온 뒤 표시가 사라진다', async () => {
  await render(<ReadingList />);
  expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
  expect(refreshControl().props.refreshing).toBe(false);

  let resolve: (v: unknown) => void = () => undefined;
  (listScripts as jest.Mock).mockReturnValueOnce(new Promise((r) => (resolve = r)));
  await act(async () => refreshControl().props.onRefresh());
  expect(refreshControl().props.refreshing).toBe(true);
  expect(listScripts).toHaveBeenCalledTimes(2);
  expect(listScripts).toHaveBeenLastCalledWith('');

  await act(async () => resolve({ scripts: [cafe], total_count: 1, in_progress_count: 0 }));
  expect(refreshControl().props.refreshing).toBe(false);
  expect(screen.getByText('카페 장면')).toBeOnTheScreen();
  expect(screen.queryByText('옥상 장면')).not.toBeOnTheScreen();
});

test('새로고침이 실패해도 표시는 사라지고 오류를 알린다', async () => {
  await render(<ReadingList />);
  expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();

  (listScripts as jest.Mock).mockRejectedValueOnce(new ApiError(503, '서버 오류'));
  await act(async () => refreshControl().props.onRefresh());

  expect(refreshControl().props.refreshing).toBe(false);
  expect(screen.getByText('대본 목록을 불러오지 못했어요')).toBeOnTheScreen();
});

test('화면을 떠나면 진행 중이던 응답을 버린다', async () => {
  let resolve: (v: unknown) => void = () => undefined;
  (listScripts as jest.Mock).mockReturnValueOnce(new Promise((r) => (resolve = r)));
  const view = await render(<ReadingList />);
  await view.unmount();
  await act(async () => resolve({ scripts: [rooftop], total_count: 1, in_progress_count: 1 }));
  expect(screen.queryByText('옥상 장면')).not.toBeOnTheScreen();
});

describe('카드 누르기', () => {
  test('대본을 받기 전에 상세 화면부터 연다', async () => {
    await render(<ReadingList />);
    await fireEvent.press(await screen.findByText('옥상 장면'));

    expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/reading/detail', params: { id: 's1' } });
    expect(loadIntoCurrent).not.toHaveBeenCalled();
  });
});

describe('더보기 메뉴', () => {
  async function openMore(index: number) {
    await render(<ReadingList />);
    await screen.findByText('옥상 장면');
    await fireEvent.press(screen.getAllByLabelText('더보기')[index]);
  }

  test('길게 눌러도 같은 메뉴가 뜬다', async () => {
    await render(<ReadingList />);
    await fireEvent(await screen.findByText('카페 장면'), 'longPress');
    expect(screen.getByText('제목 수정')).toBeOnTheScreen();
    expect(screen.getAllByText('카페 장면')).toHaveLength(2);
  });

  test('삭제를 확인하면 지우고 목록을 다시 읽는다', async () => {
    (deleteScript as jest.Mock).mockResolvedValue(undefined);
    await openMore(0);
    await fireEvent.press(screen.getByText('대본 삭제'));
    expect(screen.getByText('대본을 삭제할까요?')).toBeOnTheScreen();
    expect(screen.getByText('녹음과 연습 기록이 함께 지워지고 되돌릴 수 없어요.')).toBeOnTheScreen();
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [cafe], total_count: 1, in_progress_count: 0 });
    await fireEvent.press(screen.getByText('삭제'));

    await waitFor(() => expect(screen.queryByText('옥상 장면')).not.toBeOnTheScreen());
    expect(deleteScript).toHaveBeenCalledWith('s1');
  });

  test('삭제를 취소하면 지우지 않는다', async () => {
    await openMore(0);
    await fireEvent.press(screen.getByText('대본 삭제'));
    await fireEvent.press(screen.getByText('취소'));
    expect(deleteScript).not.toHaveBeenCalled();
  });

  test('삭제가 실패하면 까닭을 알리고 목록을 다시 읽는다', async () => {
    (deleteScript as jest.Mock).mockRejectedValue(new Error('이미 지워진 대본이에요'));
    await openMore(0);
    await fireEvent.press(screen.getByText('대본 삭제'));
    await fireEvent.press(screen.getByText('삭제'));

    expect(await screen.findByText('이미 지워진 대본이에요')).toBeOnTheScreen();
    expect(screen.getByText('지우지 못했어요')).toBeOnTheScreen();
    expect(listScripts).toHaveBeenCalledTimes(2);
  });

  test('제목 수정에서 저장하면 목록을 다시 읽는다', async () => {
    (updateScriptMeta as jest.Mock).mockResolvedValue(undefined);
    await openMore(1);
    await fireEvent.press(screen.getByText('제목 수정'));
    const input = screen.getByDisplayValue('카페 장면');
    await fireEvent.changeText(input, '카페 이별');
    await fireEvent.press(screen.getByText('저장'));

    await waitFor(() => expect(listScripts).toHaveBeenCalledTimes(2));
    expect(updateScriptMeta).toHaveBeenCalledWith('s2', { title: '카페 이별' });
  });

  test('제목 수정을 그냥 닫으면 다시 읽지 않는다', async () => {
    await openMore(1);
    await fireEvent.press(screen.getByText('제목 수정'));
    await fireEvent.press(screen.getByText('취소'));

    expect(screen.queryByDisplayValue('카페 장면')).not.toBeOnTheScreen();
    expect(listScripts).toHaveBeenCalledTimes(1);
  });
});

describe('고품질 목소리 띠', () => {
  test('대본이 있어도 무료 기한이 붙은 띠와 스위치가 있다 — 켜면 동의 흐름으로 간다', async () => {
    voice.status = { available: true, consent: 'none', free_until: '2026-12-31T03:00:00Z' };
    await render(<ReadingList />);

    expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
    expect(screen.getByText('고품질 AI 목소리로 리딩해요')).toBeOnTheScreen();
    expect(screen.getByText('12월 31일까지 무료')).toBeOnTheScreen();
    expect(screen.queryByText('Free')).not.toBeOnTheScreen();
    const toggle = screen.getByRole('switch');
    // 동의 전에는 켜 둔 값이어도 쓸 수 없으니 꺼진 모습이다.
    expect(toggle).toHaveProp('value', false);
    await fireEvent(toggle, 'valueChange', true);
    expect(voice.enable).toHaveBeenCalledWith('settings');
  });

  test('동의했고 켜 둔 상태(기본)면 스위치가 켜져 있고, 끄면 끈다', async () => {
    voice.status = { available: true, consent: 'granted', free_until: null };
    voice.enabled = true;
    await render(<ReadingList />);

    const toggle = await screen.findByRole('switch');
    expect(toggle).toHaveProp('value', true);
    await fireEvent(toggle, 'valueChange', false);
    expect(voice.disable).toHaveBeenCalled();
  });

  test('대본이 없을 때는 무료 기한이 붙은 띠와 스위치가 그대로 있다', async () => {
    (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
    voice.status = { available: true, consent: 'none', free_until: '2026-12-31T03:00:00Z' };
    await render(<ReadingList />);

    expect(await screen.findByText('고품질 AI 목소리로 리딩해요')).toBeOnTheScreen();
    expect(screen.getByText('12월 31일까지 무료')).toBeOnTheScreen();
    const toggle = screen.getByRole('switch');
    await fireEvent(toggle, 'valueChange', true);
    expect(voice.enable).toHaveBeenCalledWith('settings');
  });

  test('목소리 상태를 다시 못 읽어도 목록은 뜬다', async () => {
    voice.refresh.mockRejectedValueOnce(new Error('down'));
    await render(<ReadingList />);
    expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
  });
});

describe('처음 온 사람', () => {
  const withHost = (
    <>
      <ReadingList />
      <SpotlightHost />
    </>
  );

  // 「대본을 넣어 보세요」는 올린 대본이 없는 계정에만 뜬다(10/26) — 아래 둘은 빈 목록에서 본다.
  const noScripts = () => (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });

  test('예전 「리딩 한 바퀴」 시트는 띄우지 않고 본 것으로 적은 뒤 새 대본 안내를 띄운다(SOMA-748)', async () => {
    noScripts();
    (hasSeenReadingTutorial as jest.Mock).mockResolvedValue(false);
    (hasSeenSpotlight as jest.Mock).mockResolvedValue(false);
    await render(withHost);

    expect(await screen.findByText('대본을 넣어 보세요')).toBeOnTheScreen();
    expect(screen.queryByText('대본 리딩 한 바퀴 해 볼까요?')).not.toBeOnTheScreen();
    expect(markReadingTutorialSeen).toHaveBeenCalled();
    expect(hasSeenSpotlight).toHaveBeenCalledWith('reading');
  });

  test('튜토리얼을 본 사람에게는 새 대본 안내만 한 번 띄우고, 닫으면 본 것으로 적는다', async () => {
    noScripts();
    (hasSeenSpotlight as jest.Mock).mockResolvedValue(false);
    await render(withHost);

    expect(await screen.findByText('대본을 넣어 보세요')).toBeOnTheScreen();
    expect(screen.queryByText('대본 리딩 한 바퀴 해 볼까요?')).not.toBeOnTheScreen();
    await fireEvent.press(screen.getByText('알겠어요'));
    await waitFor(() => expect(markSpotlightSeen).toHaveBeenCalledWith('reading'));
    expect(screen.queryByText('대본을 넣어 보세요')).not.toBeOnTheScreen();
  });

  test('대본을 이미 올린 계정(앱을 다시 깐 기존 사용자)에게는 「대본을 넣어 보세요」를 띄우지 않고 본 것으로 적는다(10/26)', async () => {
    (hasSeenSpotlight as jest.Mock).mockResolvedValue(false);
    await render(withHost);

    expect(await screen.findByText('옥상 장면')).toBeOnTheScreen();
    await waitFor(() => expect(markSpotlightSeen).toHaveBeenCalledWith('reading'));
    expect(screen.queryByText('대본을 넣어 보세요')).not.toBeOnTheScreen();
  });

  test('첫 사용자에게는 고르기 화면이 안내를 대신해 예전 「대본을 넣어 보세요」를 띄우지 않는다', async () => {
    setFirstTimeState('first');
    (hasSeenSpotlight as jest.Mock).mockResolvedValue(false);
    try {
      await render(withHost);
      await waitFor(() => expect(hasSeenSpotlight).toHaveBeenCalledWith('reading'));
      await act(async () => {
        await new Promise((r) => setTimeout(r, 50));
      });
      expect(screen.queryByText('대본을 넣어 보세요')).not.toBeOnTheScreen();
    } finally {
      setFirstTimeState('unknown');
    }
  });
});

describe('머리', () => {
  afterEach(() => setFirstTimeState('unknown'));

  test('알림 종은 홈에 있어 두지 않고, 큰 제목은 「연습」이다 — 예전 「리딩 | 코칭」 전환은 없다', async () => {
    mockUnread.count = 3;
    await render(<ReadingList />);
    await screen.findByText('옥상 장면');

    expect(screen.queryByRole('button', { name: '알림함, 안 읽은 알림 있음' })).not.toBeOnTheScreen();
    expect(screen.getByRole('header', { name: '연습' })).toBeOnTheScreen();
    expect(screen.queryByRole('tab', { name: '코칭' })).not.toBeOnTheScreen();
    expect(screen.queryByText('내 대본')).not.toBeOnTheScreen();
    mockUnread.count = 0;
  });

  test('첫 사용자에게는 설정 버튼을 두고, 홈으로 가는 꺾쇠는 두지 않는다 — 탭바가 늘 보인다(SOMA-1120)', async () => {
    setFirstTimeState('first');
    await render(<ReadingList />);
    await screen.findByText('옥상 장면');

    const gear = screen.getByRole('button', { name: '설정' });
    expect(gear.props['ph-label']).toBe('reading_first_settings');
    await fireEvent.press(gear);
    expect(mockRouter.push).toHaveBeenCalledWith('/settings');
    expect(screen.queryByRole('button', { name: '뒤로' })).not.toBeOnTheScreen();
  });

  test('첫 사용자가 아니면 꺾쇠도 설정도 두지 않는다', async () => {
    setFirstTimeState('practiced');
    await render(<ReadingList />);
    await screen.findByText('옥상 장면');
    expect(screen.queryByRole('button', { name: '뒤로' })).not.toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '설정' })).not.toBeOnTheScreen();

    await act(async () => setFirstTimeState('unknown'));
    expect(screen.queryByRole('button', { name: '뒤로' })).not.toBeOnTheScreen();
    expect(screen.queryByRole('button', { name: '설정' })).not.toBeOnTheScreen();
  });
});

test('빈 목록에서도 대본 같이 만들기는 리딩 모드로 열린다', async () => {
  (listScripts as jest.Mock).mockResolvedValue({ scripts: [], total_count: 0, in_progress_count: 0 });
  await render(<ReadingList />);
  await fireEvent.press(await screen.findByText('대본 만들기'));
  expect(mockRouter.push).toHaveBeenCalledWith({ pathname: '/script-cocreate', params: { mode: 'reading' } });
});

/** 구분선에는 testID 가 없어 그려진 트리에서 모양(높이 1, 아이콘 24 + 간격 12 만큼 들여쓰기)으로 찾는다. */
type Tree = { props: { style?: unknown }; children: readonly (Tree | string)[] };
function dividerCount(node: Tree = screen.root as never): number {
  const style = StyleSheet.flatten(node.props.style as never) as { height?: number; marginLeft?: number } | undefined;
  const self = style?.height === 1 && style.marginLeft === 36 ? 1 : 0;
  return node.children.reduce((sum, child) => sum + (typeof child === 'string' ? 0 : dividerCount(child)), self);
}

test.each([
  ['하나뿐이면 구분선이 없다', 1, 0],
  ['셋이면 행 사이에만 구분선이 있다', 3, 2],
])('대본이 %s', async (_name, count, dividers) => {
  const scripts = Array.from({ length: count }, (_, i) => card({ id: `s${i}`, title: `장면 ${i}` }));
  (listScripts as jest.Mock).mockResolvedValue({ scripts, total_count: count, in_progress_count: 0 });
  await render(<ReadingList />);
  await screen.findByText(`장면 ${count - 1}`);
  expect(dividerCount()).toBe(dividers);
});

test('받기 전 뼈대도 줄 사이에 같은 구분선이 있다', async () => {
  rememberSkeletonHints({ reading: 'list', readingRows: 3 });
  (listScripts as jest.Mock).mockReturnValue(new Promise(() => undefined));
  await render(<ReadingList />);
  expect(screen.getByText('업로드한 대본')).toBeOnTheScreen();
  expect(dividerCount()).toBe(2);
});
