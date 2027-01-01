import AsyncStorage from '@react-native-async-storage/async-storage';
import { fireEvent, render, screen } from '@testing-library/react-native';
import { Keyboard } from 'react-native';

import CommunityScreen from '@/app/(tabs)/community';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { kstDayKey } from '@/lib/kst';

/**
 * 커뮤니티 탭(SOMA-1268) — 머리 아래 큰 분류 「게시판·오디션·입시」, 고른 분류의 세부 칩과 목록. 처음은 게시판이다.
 * 세 분류는 나이·경력·언어와 상관없이 모두에게 보인다. 오디션·입시 목록 자체의 동작은 audition-board·admissions-index 테스트가 본다.
 */

const mockRouter = { push: jest.fn(), navigate: jest.fn(), back: jest.fn(), setParams: jest.fn() };
const mockParams: { section?: string } = {};
jest.mock('expo-router', () => {
  const { useEffect } = require('react');
  return {
    useRouter: () => mockRouter,
    useLocalSearchParams: () => mockParams,
    useFocusEffect: (effect: () => void) => useEffect(effect, [effect]),
  };
});
jest.mock('expo-image', () => ({ Image: () => null }));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
const mockAuth = { profile: { me: { id: 'u1' } as { id: string; profile?: { experience: string; birth_date: string | null } } } };
jest.mock('@/lib/auth', () => ({ useAuth: () => mockAuth }));
let mockKorean = true;
jest.mock('@/lib/i18n', () => ({ ...jest.requireActual('@/lib/i18n'), isKorean: () => mockKorean }));
jest.mock('@/lib/api', () => ({
  api: {
    auditions: jest.fn(),
    admissions: jest.fn(),
    communityCategories: jest.fn(),
    communityPosts: jest.fn(),
    unreadNotificationCount: jest.fn(async () => ({ count: 0 })),
    unreadMessageCount: jest.fn(async () => ({ unread_count: 0 })),
  },
}));
jest.mock('@/hooks/use-unread-notifications', () => ({ useUnreadNotifications: () => ({ count: 0, badge: null }) }));

const DAY = 24 * 60 * 60 * 1000;
const kstDaysFromNow = (n: number) => kstDayKey(new Date(Date.now() + n * DAY));

const auditionsPayload = {
  collected_at: '2026-10-01T00:00:00Z',
  items: [
    { id: 'a1', title: '단편영화 주연', category: 'short_film', source: 'x', source_name: '필름메이커스', pay_text: null, apply_end: kstDaysFromNow(3), posted_on: null, source_url: 'https://x' },
    { id: 'a2', title: '광고 모델', category: 'commercial', source: 'y', source_name: '오디션원', pay_text: '협의', apply_end: kstDaysFromNow(0), posted_on: null, source_url: 'https://y' },
  ],
};
const admissionsPayload = {
  updated_at: '2026-10-01',
  disclaimer: '모집요강을 꼭 직접 확인하세요.',
  universities: [{ id: 'u-a', name: '한국예술종합학교', admission_url: 'https://a', resources: [], tips: [] }],
  notices: [
    {
      id: 'n-a',
      university_id: 'u-a',
      department: '연기과',
      apply_start: null,
      apply_end: kstDaysFromNow(0),
      designated_works: [],
      essay_questions: [],
      stages: [],
      practical_items: [],
      results: [],
    },
  ],
};
const year = Number(kstDayKey().slice(0, 4));

beforeEach(async () => {
  jest.clearAllMocks();
  await AsyncStorage.clear();
  mockAuth.profile = { me: { id: 'u1' } };
  mockKorean = true;
  delete mockParams.section;
  (api.auditions as jest.Mock).mockResolvedValue(auditionsPayload);
  (api.admissions as jest.Mock).mockResolvedValue(admissionsPayload);
  (api.communityCategories as jest.Mock).mockResolvedValue({ categories: [{ slug: 'free', name: '자유' }] });
  (api.communityPosts as jest.Mock).mockResolvedValue({ posts: [], next_cursor: null });
});

const sectionEvents = () => (logEvent as jest.Mock).mock.calls.filter(([name]) => name === 'community_section_select');
const tab = (name: string) => screen.getByRole('tab', { name });

test('머리 아래 큰 분류 게시판·오디션·입시가 있고 처음은 게시판이다 — 공지·분류 칩·글쓰기가 보인다', async () => {
  await render(<CommunityScreen />);

  expect(tab('게시판')).toBeSelected();
  expect(tab('오디션')).not.toBeSelected();
  expect(tab('입시')).not.toBeSelected();
  expect(await screen.findByRole('button', { name: '게시판 이용 규칙' })).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '자유' })).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '글쓰기' })).toBeOnTheScreen();
  // 예전 맨 위 「마감 임박」 입구 칸은 없다. 오디션·입시는 그 분류를 고를 때 받는다.
  expect(screen.queryByText('오디션 마감 임박')).not.toBeOnTheScreen();
  expect(screen.queryByText('연기 입시')).not.toBeOnTheScreen();
  expect(api.auditions).not.toHaveBeenCalled();
  expect(api.admissions).not.toHaveBeenCalled();
  expect(sectionEvents()).toEqual([]);
});

test('오디션을 고르면 분야 칩, 그 아래 한 줄의 검색·토글, 공고 목록이 보이고 글쓰기는 숨는다', async () => {
  await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));

  expect(tab('오디션')).toBeSelected();
  expect(tab('게시판')).not.toBeSelected();
  expect(await screen.findByText('광고 모델')).toBeOnTheScreen();
  expect(screen.getByText('단편영화 주연')).toBeOnTheScreen();
  expect(screen.getByRole('radio', { name: '전체 2' })).toBeSelected();
  expect(screen.getByPlaceholderText('제목·출연료·출처 검색')).toBeOnTheScreen();
  for (const name of ['7일 안에 마감', '출연료 명시', '찜한 공고']) expect(screen.getByRole('checkbox', { name })).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '글쓰기' })).not.toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '게시판 이용 규칙' })).not.toBeOnTheScreen();
  expect(sectionEvents()).toEqual([['community_section_select', { section: 'auditions' }]]);

  // 분야 칩 하나를 고르면 그 분야만 남는다.
  await fireEvent.press(screen.getByRole('radio', { name: '광고·뮤비 1' }));
  expect(screen.getByText('광고 모델')).toBeOnTheScreen();
  expect(screen.queryByText('단편영화 주연')).not.toBeOnTheScreen();
});

test('입시를 고르면 접수 가능만·필터와 대학 목록이 보이고, 대학을 누르면 상세로 간다', async () => {
  await render(<CommunityScreen />);
  await fireEvent.press(tab('입시'));

  expect(tab('입시')).toBeSelected();
  expect(await screen.findByText('한국예술종합학교')).toBeOnTheScreen();
  expect(screen.getByText('대학 1곳')).toBeOnTheScreen();
  expect(screen.getByRole('checkbox', { name: '접수 가능만' })).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '필터' })).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '글쓰기' })).not.toBeOnTheScreen();
  expect(sectionEvents()).toEqual([['community_section_select', { section: 'admissions' }]]);

  await fireEvent.press(screen.getByText('한국예술종합학교'));
  expect(mockRouter.push).toHaveBeenLastCalledWith('/admissions/u-a');
});

test('게시판으로 돌아오면 글쓰기가 다시 보이고, 고른 분류를 또 눌러도 기록은 한 번이다', async () => {
  await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));
  await screen.findByText('광고 모델');
  await fireEvent.press(tab('오디션'));
  await fireEvent.press(tab('게시판'));

  expect(tab('게시판')).toBeSelected();
  expect(screen.getByRole('button', { name: '글쓰기' })).toBeOnTheScreen();
  expect(screen.queryByText('광고 모델')).not.toBeOnTheScreen();
  expect(sectionEvents()).toEqual([
    ['community_section_select', { section: 'auditions' }],
    ['community_section_select', { section: 'board' }],
  ]);

  // 다시 오디션으로 가면 받아 둔 목록을 그대로 보인다.
  await fireEvent.press(tab('오디션'));
  expect(screen.getByText('광고 모델')).toBeOnTheScreen();
  expect(api.auditions).toHaveBeenCalledTimes(1);
});

test('주소의 section 으로 그 분류를 연다 — 고른 기록은 남기지 않고, 연 뒤 주소에서 지운다', async () => {
  mockParams.section = 'auditions';
  await render(<CommunityScreen />);

  expect(tab('오디션')).toBeSelected();
  expect(await screen.findByText('광고 모델')).toBeOnTheScreen();
  expect(mockRouter.setParams).toHaveBeenCalledWith({ section: undefined });
  expect(sectionEvents()).toEqual([]);
});

test('다른 분류를 보다가 section=board 로 오면(홈 「게시판 더 보기」) 게시판을 연다', async () => {
  const view = await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));
  await screen.findByText('광고 모델');

  mockParams.section = 'board';
  await view.rerender(<CommunityScreen />);

  expect(tab('게시판')).toBeSelected();
  expect(screen.getByRole('button', { name: '글쓰기' })).toBeOnTheScreen();
  expect(sectionEvents()).toEqual([['community_section_select', { section: 'auditions' }]]);
});

test('모르는 section 은 무시하고 게시판으로 연다', async () => {
  mockParams.section = 'challenge';
  await render(<CommunityScreen />);

  expect(tab('게시판')).toBeSelected();
  expect(mockRouter.setParams).not.toHaveBeenCalled();
});

test('분류를 바꾸면 키보드를 닫는다 — 숨은 검색칸에 글자가 들어가지 않게', async () => {
  const dismiss = jest.spyOn(Keyboard, 'dismiss');
  await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));
  await screen.findByText('광고 모델');
  await fireEvent.press(tab('게시판'));

  expect(dismiss).toHaveBeenCalledTimes(2);
  dismiss.mockRestore();
});

test.each([
  ['만 19세 이하 입시생', { experience: 'exam_prep', birth_date: `${year - 18}-01-01` }, true],
  ['입시생이 아닌 사람', { experience: 'before_start', birth_date: `${year - 25}-01-01` }, true],
  ['한국어를 쓰지 않는 사람', undefined, false],
])('%s도 세 분류를 모두 보고 오디션·입시 목록을 연다', async (_, profile, korean) => {
  mockAuth.profile = { me: { id: 'u1', profile } };
  mockKorean = korean;
  await render(<CommunityScreen />);

  await fireEvent.press(tab('오디션'));
  expect(await screen.findByText('광고 모델')).toBeOnTheScreen();
  await fireEvent.press(tab('입시'));
  expect(await screen.findByText('한국예술종합학교')).toBeOnTheScreen();
});

test('열린 공고가 0건이면 오디션 분류에 빈 목록 안내를 보인다', async () => {
  (api.auditions as jest.Mock).mockResolvedValue({ collected_at: '2026-10-01T00:00:00Z', items: [] });
  await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));

  expect(await screen.findByText('지금 지원할 수 있는 공고가 없어요. 하루 두 번 새로 모아요.')).toBeOnTheScreen();
});

test('공고를 못 받으면 오디션 분류에 다시 시도를 두고, 게시판은 그대로다', async () => {
  (api.auditions as jest.Mock).mockRejectedValueOnce(new Error('down'));
  await render(<CommunityScreen />);
  await fireEvent.press(tab('오디션'));

  expect(await screen.findByText('공고를 불러오지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('광고 모델')).toBeOnTheScreen();
  await fireEvent.press(tab('게시판'));
  expect(screen.getByRole('button', { name: '게시판 이용 규칙' })).toBeOnTheScreen();
});

test('머리는 「커뮤니티」 제목, 메시지함, 알림 종이다', async () => {
  await render(<CommunityScreen />);
  expect(screen.getByRole('header', { name: '커뮤니티' })).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '메시지함' }));
  expect(mockRouter.push).toHaveBeenCalledWith('/messages');
  await fireEvent.press(screen.getByRole('button', { name: '알림함' }));
  expect(mockRouter.push).toHaveBeenCalledWith('/notifications');
});
