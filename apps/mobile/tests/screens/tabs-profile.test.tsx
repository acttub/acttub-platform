import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react-native';
import * as SecureStore from 'expo-secure-store';

import { palette } from '@/constants/palette';
import ProfileScreen from '@/app/(tabs)/profile';
import { setFirstTimeState } from '@/lib/practice/first-time';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { kstDayKey } from '@/lib/kst';
import { noteWrite, resetLastReads } from '@/lib/last-reads';

type Me = {
  profile: {
    name?: string | null;
    photo_url?: string | null;
    bio?: string | null;
    goal?: string | null;
    experience?: string | null;
  } | null;
} | null;

const mockRouter = { push: jest.fn(), navigate: jest.fn() };
let mockUser: { email: string | null } | null = { email: 'actor@example.com' };
let mockMe: Me = null;
let mockFocusEffect: () => (() => void) | void = () => undefined;
let mockCleanup: (() => void) | void;

jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useFocusEffect: (effect: () => (() => void) | void) => {
      mockFocusEffect = effect;
      useEffect(() => {
        mockCleanup = effect();
        return () => mockCleanup?.();
      }, [effect]);
    },
  };
});
jest.mock('expo-secure-store', () => ({ getItemAsync: jest.fn() }));
// 친구 초대 칸(SOMA-865)은 tests/components/invite-card 가 본다. 여기 useFocusEffect 목은 마지막 등록 하나만 기억해 칸을 뺀다.
jest.mock('@/components/invite-card', () => ({
  InviteCard: () => {
    const { View } = require('react-native');
    return <View testID="profile-invite" />;
  },
}));
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ user: mockUser, profile: { me: mockMe } }) }));
jest.mock('@/lib/api', () => ({
  api: {
    listPracticeGroups: jest.fn(),
    deletePracticeGroup: jest.fn(),
    listMyChallengeEntries: jest.fn(),
    practiceDays: jest.fn(),
    listSavedEntries: jest.fn(),
    getPracticeNote: jest.fn(),
    unreadMessageCount: jest.fn(),
  },
}));

const getItem = SecureStore.getItemAsync as jest.Mock;
const listGroups = api.listPracticeGroups as jest.Mock;
const listEntries = api.listMyChallengeEntries as jest.Mock;
const practiceDays = api.practiceDays as jest.Mock;
const listSaved = api.listSavedEntries as jest.Mock;
const getNote = api.getPracticeNote as jest.Mock;

// 「이번 달 연습」은 한국 시간 달력 달로 센다.
const monthKey = kstDayKey().slice(0, 7);
const thisMonth = `${monthKey}-01T12:00:00+09:00`;
/** 서버가 센 하루. */
const counted = (day: string, coaching: number, reading: number, challenge: number) => ({ day, coaching, reading, challenge });

const entry = (id: string, challengeId: string, created_at = thisMonth, extra: Record<string, unknown> = {}) => ({
  id,
  created_at,
  like_count: 2,
  visibility: 'public',
  challenge: { id: challengeId, line: `대사 ${challengeId}` },
  ...extra,
});
const group = (root_id: string, practiceTimes: string[], extra: Record<string, unknown> = {}) => ({
  root_id,
  hidden_at: null,
  title: `연습 ${root_id}`,
  practices: practiceTimes.map((at, i) => ({
    id: `${root_id}-${i}`,
    created_at: at,
    note: { id: `note-${root_id}-${i}` },
    scene: { situation: '' },
  })),
  ...extra,
});

/** 다른 화면에 갔다가 프로필 탭으로 돌아온다. */
async function refocus() {
  await act(async () => {
    mockCleanup?.();
    mockCleanup = mockFocusEffect();
  });
}

beforeEach(() => {
  jest.clearAllMocks();
  mockUser = { email: 'actor@example.com' };
  mockMe = null;
  getItem.mockResolvedValue(null);
  listGroups.mockResolvedValue({ groups: [] });
  listEntries.mockResolvedValue({ entries: [], next_cursor: null });
  resetLastReads();
  practiceDays.mockResolvedValue({ days: [], counts: [] });
  listSaved.mockResolvedValue({ entries: [] });
  getNote.mockRejectedValue(new Error('no note'));
  (api.unreadMessageCount as jest.Mock).mockResolvedValue({ unread_count: 0 });
});

test('「메시지」 줄에 안 읽은 수 배지를 달고, 누르면 메시지 목록으로 간다(SOMA-1039)', async () => {
  (api.unreadMessageCount as jest.Mock).mockResolvedValue({ unread_count: 4 });
  await render(<ProfileScreen />);
  expect(await screen.findByText('4')).toBeOnTheScreen();
  await fireEvent.press(screen.getByText('메시지'));
  expect(mockRouter.push).toHaveBeenCalledWith('/messages');
});

test('서버 프로필의 이름·사진·목표와 경력·소개를 보이고, 서버가 센 이번 달 코칭·리딩·챌린지 수를 더한다', async () => {
  mockMe = {
    profile: { name: '김배우', photo_url: 'https://cdn/photo.jpg', bio: '  무대가 좋은 배우  ', goal: 'audition', experience: 'y1_to_3' },
  };
  getItem.mockResolvedValue('기기 이름');
  practiceDays.mockResolvedValue({
    days: [],
    counts: [counted('2025-01-15', 9, 9, 9), counted(`${monthKey}-01`, 3, 0, 1), counted(`${monthKey}-02`, 1, 1, 2)],
  });
  listEntries.mockResolvedValue({ entries: [entry('e1', 'c1')], next_cursor: 'n1' });

  await render(<ProfileScreen />);

  expect(await screen.findByText('이달 마친 연습')).toBeOnTheScreen();
  expect(screen.getByText('8')).toBeOnTheScreen();
  expect(screen.getByText('4')).toBeOnTheScreen();
  expect(screen.getByText('1')).toBeOnTheScreen();
  expect(screen.getByText('3')).toBeOnTheScreen();
  expect(listGroups).toHaveBeenCalledWith('all');
  // 카드에 쓸 첫 쪽만 받는다.
  expect(listEntries).toHaveBeenCalledTimes(1);
  expect(screen.getByText('김배우')).toBeOnTheScreen();
  expect(screen.queryByText('기기 이름')).not.toBeOnTheScreen();
  expect(screen.queryByText('김')).not.toBeOnTheScreen();
  expect(screen.getByText('무대가 좋은 배우')).toBeOnTheScreen();
  expect(screen.queryByText('코치가 기억하는 것')).not.toBeOnTheScreen();
});

test('서버 이름을 아직 못 읽었으면 기기에 적어 둔 이름을 쓰고 사진 자리는 기본 얼굴(pen P/DefaultAvatar)이며, 소개가 비면 안내 문구를 보인다', async () => {
  mockMe = { profile: { name: null, photo_url: null, bio: '   ' } };
  getItem.mockResolvedValue('  민지  ');

  await render(<ProfileScreen />);

  expect(await screen.findByText('민지')).toBeOnTheScreen();
  expect(screen.getByTestId('default-avatar')).toBeOnTheScreen();
  expect(screen.queryByText('민')).not.toBeOnTheScreen();
  expect(screen.getByText('이달 마친 연습')).toBeOnTheScreen();
  expect(screen.getAllByText('0')).toHaveLength(4);
  expect(screen.getByText('한 줄 소개를 적어 보세요')).toBeOnTheScreen();
});

test('이름이 어디에도 없으면 이메일 앞부분으로 부른다', async () => {
  mockUser = { email: 'kim.actor99@example.com' };
  getItem.mockResolvedValue('   ');

  await render(<ProfileScreen />);

  expect(await screen.findByText('kim actor')).toBeOnTheScreen();
  expect(screen.getByTestId('default-avatar')).toBeOnTheScreen();
});

test('이름도 이메일도 없으면 화면 제목으로 부른다', async () => {
  mockUser = null;
  getItem.mockRejectedValue(new Error('keychain locked'));

  await render(<ProfileScreen />);

  await waitFor(() => expect(screen.getAllByText('프로필')).toHaveLength(2));
  expect(screen.getByTestId('default-avatar')).toBeOnTheScreen();
  expect(screen.queryByText(/@/)).not.toBeOnTheScreen();
});

test('목록을 못 읽으면 숫자는 뼈대로 두고 다시 시도 상자를 보이며, 다시 시도하면 다시 받는다', async () => {
  listGroups.mockRejectedValue(new Error('down'));
  listEntries.mockRejectedValue(new Error('down'));
  practiceDays.mockRejectedValue(new Error('down'));
  listSaved.mockRejectedValue(new Error('down'));

  await render(<ProfileScreen />);

  expect(await screen.findByText('목록을 불러오지 못했어요')).toBeOnTheScreen();
  expect(screen.queryByText('아직 연습 기록이 없어요')).not.toBeOnTheScreen();
  expect(listEntries).toHaveBeenCalledTimes(1);
  expect(screen.queryAllByText('0')).toHaveLength(0);

  listGroups.mockResolvedValue({ groups: [] });
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));

  expect(await screen.findByText('아직 연습 기록이 없어요')).toBeOnTheScreen();
  expect(listGroups).toHaveBeenCalledTimes(2);
});

test('다 받기 전에 떠났다 돌아오면 다시 받고, 떠나기 전 늦게 온 응답은 새 값을 덮지 않는다', async () => {
  let resolveOldDays: (value: unknown) => void = () => undefined;
  let resolveOldName: (value: unknown) => void = () => undefined;
  practiceDays.mockImplementationOnce(() => new Promise((resolve) => (resolveOldDays = resolve)));
  getItem.mockImplementationOnce(() => new Promise((resolve) => (resolveOldName = resolve)));

  await render(<ProfileScreen />);

  practiceDays.mockResolvedValue({ days: [], counts: [counted(`${monthKey}-01`, 5, 0, 0)] });
  getItem.mockResolvedValue('새 이름');
  await refocus();
  expect((await screen.findAllByText('5')).length).toBe(2);
  expect(screen.getByText('새 이름')).toBeOnTheScreen();

  await act(async () => {
    resolveOldDays({ days: [], counts: [counted(`${monthKey}-01`, 9, 0, 0)] });
    resolveOldName('옛 이름');
  });

  expect(screen.getAllByText('5')).toHaveLength(2);
  expect(screen.queryByText('옛 이름')).not.toBeOnTheScreen();
});

test('다 받은 뒤 바로 돌아오면 다시 받지 않고, 앱이 서버를 바꾼 뒤 돌아오면 다시 받는다', async () => {
  await render(<ProfileScreen />);
  await screen.findByText('아직 연습 기록이 없어요');
  await refocus();
  expect(listGroups).toHaveBeenCalledTimes(1);

  noteWrite();
  await refocus();
  expect(listGroups).toHaveBeenCalledTimes(2);
  expect(practiceDays).toHaveBeenCalledTimes(2);
});

test('연습 카드 메뉴에서 삭제를 확인할 때까지 묶음을 남긴다', async () => {
  listGroups.mockResolvedValue({ groups: [group('g1', [thisMonth])] });
  (api.deletePracticeGroup as jest.Mock).mockResolvedValue(undefined);
  await render(<ProfileScreen />);
  const menu = await screen.findByRole('button', { name: '기록 메뉴' });
  expect(menu.props['ph-label']).toBe('profile_practice_menu');
  await fireEvent.press(menu);
  const actions = within(screen.getByTestId('anchored-menu'));
  expect(actions.getAllByRole('button').map((b) => b.props.accessibilityLabel)).toEqual(['전체 보기', '기록에서 숨기기', '삭제']);
  await fireEvent.press(actions.getByText('삭제'));
  expect(screen.getByText('이 연습을 삭제할까요?')).toBeOnTheScreen();
  expect(api.deletePracticeGroup).not.toHaveBeenCalled();
  const confirm = screen.getByRole('button', { name: '삭제' });
  expect(confirm).toHaveStyle({ backgroundColor: palette.danger });
  await fireEvent.press(confirm);
  expect(api.deletePracticeGroup).toHaveBeenCalledWith('g1');
  expect(await screen.findByText('아직 연습 기록이 없어요')).toBeOnTheScreen();
});

test('설정·편집으로 보내고, 탭을 바꾸면 그 카드와 전체 보기로 간다', async () => {
  listGroups.mockResolvedValue({ groups: Array.from({ length: 7 }, (_, i) => group(`g${i}`, [thisMonth])) });
  listEntries.mockResolvedValue({ entries: [entry('e1', 'c1', thisMonth, { visibility: 'private' })], next_cursor: null });
  listSaved.mockResolvedValue({
    entries: [{ id: 's1', caption: ' ', like_count: 5, author: { name: '이배우' } }],
  });
  await render(<ProfileScreen />);
  await screen.findByText('actor');

  // 머리 톱니와 맨 아래 설정 줄(SOMA-1123)이 같은 곳으로 간다 — 여기서는 머리 톱니.
  await fireEvent.press(screen.getAllByRole('button', { name: '설정' })[0]);
  await fireEvent.press(screen.getByText('편집'));
  // 「코치가 기억하는 것」 바로가기는 뺐다(10/25) — 기억은 배우에게 보여 주지 않는다.
  expect(screen.queryByText('코치가 기억하는 것')).not.toBeOnTheScreen();
  await fireEvent.press(await screen.findByText('전체 보기'));

  await fireEvent.press(screen.getByRole('tab', { name: '참여작' }));
  // pen S14.4 — 썸네일 아래 「“대사”」, 하트 수 · 나만 보기.
  expect(screen.getByText('· 나만 보기')).toBeOnTheScreen();
  expect(screen.getAllByText('2').length).toBeGreaterThan(0);
  await fireEvent.press(screen.getByRole('button', { name: '“대사 c1”' }));
  await fireEvent.press(screen.getByText('전체 보기'));

  await fireEvent.press(screen.getByRole('tab', { name: '저장됨' }));
  // pen S14.5 — 하트 수 · 작성자.
  expect(screen.getByText('· 이배우')).toBeOnTheScreen();
  expect(screen.getByText('5')).toBeOnTheScreen();
  expect(screen.queryByText('전체 보기')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '이배우' }));

  expect(mockRouter.push.mock.calls).toEqual([
    ['/settings'],
    ['/profile-edit'],
    ['/history'],
    ['/challenge-entries'],
    ['/challenge-entries'],
    [{ pathname: '/challenge-play', params: { entryId: 's1' } }],
  ]);
});

test('순서는 내 카드 → 친구 초대 → 이번 달 숫자 → 연습 기록 → 참여작·저장됨 → 메시지 → 설정이고, 이번 주 연습 카드는 홈에 있어 두지 않는다', async () => {
  mockMe = { profile: { name: '하늘' } };
  await render(<ProfileScreen />);
  await act(async () => undefined);

  expect(screen.queryByTestId('home-week')).not.toBeOnTheScreen();
  const hosts = screen.container.queryAll((node) => typeof node.type === 'string');
  const at = (el: unknown) => hosts.indexOf(el as (typeof hosts)[number]);
  const order = [
    at(screen.getByText('하늘')),
    // 친구 초대 칸은 「내 정보」 바로 아래, 이번 달 숫자 앞이다(SOMA-1270).
    at(screen.getByTestId('profile-invite')),
    at(screen.getByTestId('profile-month')),
    at(screen.getByRole('tab', { name: '연습 기록' })),
    at(screen.getByRole('tab', { name: '참여작' })),
    at(screen.getByRole('tab', { name: '저장됨' })),
    at(screen.getByText(t('profileTab.messages'))),
    at(screen.getByTestId('profile-settings-row')),
  ];
  expect(order.every((i) => i >= 0)).toBe(true);
  expect([...order].sort((a, b) => a - b)).toEqual(order);

  await fireEvent.press(within(screen.getByTestId('profile-settings-row')).getByRole('button', { name: '설정' }));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/settings');
});

test('머리 오른쪽은 설정뿐이다 — 알림 종은 홈에 있고, 첫 사용자여도 홈으로 가는 꺾쇠는 두지 않는다', async () => {
  setFirstTimeState('first');
  await render(<ProfileScreen />);
  await act(async () => undefined);

  expect(screen.queryByRole('button', { name: '뒤로' })).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '알림함' })).not.toBeOnTheScreen();
  const gear = screen.getAllByRole('button', { name: '설정' }).find((b) => b.props['ph-label'] === 'profile_settings');
  expect(gear).toBeTruthy();
  setFirstTimeState('unknown');
});

test('연습 기록이 비었으면 실제로 쌓이는 코칭만 말한다 — 리딩은 여기에 쌓이지 않는다', async () => {
  await render(<ProfileScreen />);
  expect(await screen.findByText('아직 연습 기록이 없어요')).toBeOnTheScreen();
  expect(screen.getByText('코칭을 받으면 여기에 쌓여요')).toBeOnTheScreen();
});
