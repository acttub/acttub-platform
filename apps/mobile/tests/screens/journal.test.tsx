import { act, fireEvent, render, screen } from '@testing-library/react-native';

import JournalScreen from '@/app/journal';
import { api } from '@/lib/api';
import type { PracticeJournal } from '@/lib/practice/journal';

const mockRouter = { back: jest.fn() };
jest.mock('expo-router', () => ({
  Stack: { Screen: () => null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => ({ practiceId: 'p1' }),
}));
jest.mock('@/lib/api', () => ({
  api: { getPracticeJournal: jest.fn(), updatePracticeJournal: jest.fn() },
}));

const getJournal = api.getPracticeJournal as jest.Mock;
const updateJournal = api.updatePracticeJournal as jest.Mock;

function journal(overrides: Partial<PracticeJournal> = {}): PracticeJournal {
  return {
    id: 'j1',
    practice_id: 'p1',
    conversation_id: 'c1',
    answers: {
      feeling: { choice: '떨렸어요', text: '낮게 하니까 오히려 더 떨렸어요' },
      unknown: { none: false, text: '「잘 지내」가 서운한 건지 담담한 건지 모르겠어요' },
      next: { undecided: false, text: '「잘 지내」부터 준호를 보며 말하기' },
      review: '준호를 보니까 「잘 지내」가 진짜 작별처럼 느껴졌다',
    },
    draft_status: 'ready',
    practice: [{ text: '준호를 보며 선 긋기로 다시 해 봤어요', basis: 'actor_report' }],
    character: [{ aspect: 'wants', text: '서연은 준호가 붙잡지 않고 보내 주길 바라요' }],
    feedback: [{ text: '「잘 지내」부터 준호를 안 보고 말해 혼잣말처럼 들렸어요', giver: 'coach', at: 31 }],
    edited_at: null,
    created_at: '2026-10-23T03:00:00Z',
    updated_at: '2026-10-23T03:00:00Z',
    title: '「잘 지내」 장면',
    purpose: 'evaluate',
    role_name: '서연',
    ...overrides,
  };
}

beforeEach(() => {
  jest.clearAllMocks();
  getJournal.mockResolvedValue(journal());
});

test('요약형 완성 일지 — 위 상자·다음에 해 볼 것·한 줄 미리보기, 누르면 펼친다', async () => {
  await render(<JournalScreen />);

  expect(await screen.findByText('10월 23일 · 서연 역 · 평가 받기')).toBeOnTheScreen();
  expect(screen.getByText('「잘 지내」 장면')).toBeOnTheScreen();
  expect(screen.getByText('떨렸어요')).toBeOnTheScreen();
  expect(screen.getByText('아직 모르는 것 1개')).toBeOnTheScreen();
  expect(screen.getByText('「잘 지내」부터 준호를 보며 말하기')).toBeOnTheScreen();
  for (const label of ['액티가 본 장면', '오늘 한 연습', '해 보니', '장면과 인물', '아직 모르는 것']) {
    expect(screen.getByText(label)).toBeOnTheScreen();
  }
  expect(screen.queryByText('▶ 0:31 · 「잘 지내」부터 준호를 안 보고 말해 혼잣말처럼 들렸어요')).not.toBeOnTheScreen();
  await fireEvent.press(screen.getByText('액티가 본 장면'));
  expect(screen.getByText('▶ 0:31 · 「잘 지내」부터 준호를 안 보고 말해 혼잣말처럼 들렸어요')).toBeOnTheScreen();
});

test('빈 칸은 숨기고, 자동 칸을 못 만들었으면 배우 답만 보이며 그렇게 알린다', async () => {
  getJournal.mockResolvedValue(journal({
    draft_status: 'failed', practice: [], character: [], feedback: [],
    answers: { feeling: null, unknown: { none: true, text: null }, next: null, review: '짧게 남김' },
  }));
  await render(<JournalScreen />);

  expect(await screen.findByText('“짧게 남김”')).toBeOnTheScreen();
  expect(screen.getByText('대화 정리는 만들지 못해 내가 쓴 답만 담았어요.')).toBeOnTheScreen();
  for (const label of ['액티가 본 장면', '오늘 한 연습', '해 보니', '장면과 인물', '아직 모르는 것', '다음에 해 볼 것']) {
    expect(screen.queryByText(label)).not.toBeOnTheScreen();
  }
});

test('인물 이해하기는 장면과 인물이 목록 맨 위다', async () => {
  getJournal.mockResolvedValue(journal({ purpose: 'character' }));
  await render(<JournalScreen />);

  expect(await screen.findByText('10월 23일 · 서연 역 · 인물 이해하기')).toBeOnTheScreen();
  const labels = screen.getAllByText(/^(액티가 본 장면|오늘 한 연습|해 보니|장면과 인물|아직 모르는 것)$/).map((node) => node.props.children);
  expect(labels[0]).toBe('장면과 인물');
});

test('「편집」으로 후기·다음에 해 볼 것·줄을 고쳐 「저장하기」 하면 저장하고 그 화면에 머문다', async () => {
  updateJournal.mockImplementation(async (_id, body) => journal({ answers: body.answers }));
  await render(<JournalScreen />);

  await fireEvent.press(await screen.findByRole('button', { name: '편집' }));
  expect(screen.getByText('눌러서 고칠 수 있어요')).toBeOnTheScreen();
  await fireEvent.changeText(screen.getByLabelText('오늘 연습을 한 줄로 남긴다면?'), '고친 후기');
  await fireEvent.changeText(screen.getByLabelText('다음에 해 볼 것'), '준호 눈 보고 말하기');
  await fireEvent.changeText(screen.getAllByLabelText('오늘 한 연습')[0], '고친 연습');
  await fireEvent.press(screen.getByRole('button', { name: '저장하기' }));

  const [id, body] = updateJournal.mock.calls[0];
  expect(id).toBe('p1');
  expect(body.answers.review).toBe('고친 후기');
  expect(body.answers.next).toEqual({ undecided: false, text: '준호 눈 보고 말하기' });
  expect(body.practice).toEqual([{ text: '고친 연습', basis: 'actor_report' }]);
  expect(await screen.findByText('“고친 후기”')).toBeOnTheScreen();
  expect(screen.getByRole('button', { name: '편집' })).toBeOnTheScreen();
  expect(screen.queryByRole('button', { name: '저장하기' })).not.toBeOnTheScreen();
  expect(mockRouter.back).not.toHaveBeenCalled();
});

test('머리의 「완료」로도 저장하고, 고치는 중에 뒤로 가면 저장하지 않고 편집만 닫는다', async () => {
  updateJournal.mockResolvedValue(journal());
  await render(<JournalScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '편집' }));
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(updateJournal).not.toHaveBeenCalled();
  expect(mockRouter.back).not.toHaveBeenCalled();

  await fireEvent.press(screen.getByRole('button', { name: '편집' }));
  await fireEvent.press(screen.getByRole('button', { name: '완료' }));
  await act(async () => undefined);
  expect(updateJournal).toHaveBeenCalledTimes(1);
  await fireEvent.press(screen.getByRole('button', { name: '뒤로' }));
  expect(mockRouter.back).toHaveBeenCalledTimes(1);
});

test('배우가 쓴 답은 300자, 자동으로 만든 줄은 200자까지 고친다 — 서버가 받는 길이와 같다', async () => {
  await render(<JournalScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '편집' }));
  for (const label of ['오늘 연습을 한 줄로 남긴다면?', '다음에 해 볼 것', '해 보니', '아직 모르는 것']) {
    expect(screen.getByLabelText(label).props.maxLength).toBe(300);
  }
  for (const label of ['오늘 한 연습', '장면과 인물', '액티가 본 장면']) {
    expect(screen.getByLabelText(label).props.maxLength).toBe(200);
  }
});

test('고친 것을 저장하지 못하면 쓰던 글을 남기고 알린다', async () => {
  updateJournal.mockRejectedValue(new Error('down'));
  await render(<JournalScreen />);
  await fireEvent.press(await screen.findByRole('button', { name: '편집' }));
  await fireEvent.changeText(screen.getByLabelText('오늘 연습을 한 줄로 남긴다면?'), '고친 후기');
  await fireEvent.press(screen.getByRole('button', { name: '저장하기' }));
  expect(await screen.findByText('저장하지 못했어요. 다시 시도해 주세요.')).toBeOnTheScreen();
  expect(screen.getByDisplayValue('고친 후기')).toBeOnTheScreen();
});

test('일지를 못 읽으면 다시 시도할 수 있다', async () => {
  getJournal.mockRejectedValueOnce(new Error('down'));
  await render(<JournalScreen />);
  expect(await screen.findByText('배우 일지를 불러오지 못했어요')).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole('button', { name: '다시 시도' }));
  expect(await screen.findByText('「잘 지내」 장면')).toBeOnTheScreen();
});
