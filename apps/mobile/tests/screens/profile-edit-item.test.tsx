import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import type { ReactElement } from 'react';

import ProfileEditItemScreen from '@/app/profile-edit-item';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { kstDayKey } from '@/lib/kst';

const mockRouter = { back: jest.fn() };
let mockField: string;
jest.mock('expo-router', () => ({
  // 「완료」는 머리에 있어 머리의 오른쪽도 그린다.
  Stack: { Screen: ({ options }: { options?: { headerRight?: () => ReactElement } }) => options?.headerRight?.() ?? null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => ({ field: mockField }),
}));
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));
jest.mock('@/lib/api', () => ({ api: { me: jest.fn() } }));
const mockProfile = {
  name: '민지',
  birth_date: '2000-01-02',
  gender: 'female',
  goal: 'audition',
  experience: 'under_1y',
  directions: ['stage'],
  bio: '예전 소개',
};
const mockSaveProfile = jest.fn();
jest.mock('@/lib/auth', () => ({ useAuth: () => ({ profile: { me: { profile: mockProfile } }, saveProfile: mockSaveProfile }) }));

beforeEach(() => {
  jest.clearAllMocks();
  mockField = 'name';
  (api.me as jest.Mock).mockResolvedValue({ profile: mockProfile });
  mockSaveProfile.mockResolvedValue(undefined);
});

test('저장 직전에 서버 값을 다시 읽어, 다른 기기에서 고친 소개와 활동 분야를 옛 값으로 되돌리지 않는다', async () => {
  (api.me as jest.Mock).mockResolvedValue({ profile: { ...mockProfile, bio: '다른 폰에서 고친 소개', directions: ['media'] } });
  mockSaveProfile.mockResolvedValue(undefined);
  await render(<ProfileEditItemScreen />);

  await fireEvent.changeText(screen.getByDisplayValue('민지'), '민지2');
  await fireEvent.press(screen.getByText('완료'));

  await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
  expect(mockSaveProfile).toHaveBeenCalledWith(expect.objectContaining({ name: '민지2', bio: '다른 폰에서 고친 소개', directions: ['media'] }));
  expect(logEvent).toHaveBeenCalledWith('profile_edit', { mediums: 'stage', career: 'under_1y', goal: 'audition' });
});

test.each([
  ['gender', '선택 안 함', { gender: 'unspecified' }],
  ['goal', '전문 배우', { goal: 'professional' }],
  ['career', '입시생', { experience: 'exam_prep' }],
] as const)('%s은 고른 뒤 완료를 눌러야 그 칸만 저장한다', async (field, label, patch) => {
  mockField = field;
  await render(<ProfileEditItemScreen />);
  await fireEvent.press(screen.getByRole('radio', { name: label }));
  expect(screen.getByRole('radio', { name: label })).toBeSelected();
  expect(api.me).not.toHaveBeenCalled();
  expect(mockSaveProfile).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByText('완료'));
  expect(mockSaveProfile).toHaveBeenCalledWith({ ...mockProfile, ...patch });
});

test('방향은 하나 이상이어야 하고, 누른 차례로 기록하되 서버에는 매체부터 보낸다', async () => {
  mockField = 'directions';
  await render(<ProfileEditItemScreen />);
  const stage = () => screen.getByRole('checkbox', { name: '무대 (연극·뮤지컬)' });
  await fireEvent.press(stage());
  expect(screen.getByText('완료')).toBeDisabled();
  await fireEvent.press(stage());
  await fireEvent.press(screen.getByRole('checkbox', { name: '매체 (TV·영화)' }));
  await fireEvent.press(screen.getByText('완료'));
  expect(mockSaveProfile).toHaveBeenCalledWith({ ...mockProfile, directions: ['media', 'stage'] });
  expect(logEvent).toHaveBeenCalledWith('profile_edit', { mediums: 'stage,media', career: 'under_1y', goal: 'audition' });
});

test('생년월일을 고칠 때 없는 날·만 14세 미만을 구별하고 윤일은 저장한다', async () => {
  mockField = 'birth';
  await render(<ProfileEditItemScreen />);
  const change = (value: string) => fireEvent.changeText(screen.getByLabelText('생년월일'), value);
  await change('20030229');
  expect(screen.getByText('생년월일을 다시 확인해주세요.')).toBeOnTheScreen();
  expect(screen.getByText('완료')).toBeDisabled();
  await change(String(Number(kstDayKey().slice(0, 4)) - 10) + '0101');
  expect(screen.getByText('만 14세 이상만 가입 가능해요.')).toBeOnTheScreen();
  expect(screen.getByText('완료')).toBeDisabled();
  await change('20040229');
  await fireEvent.press(screen.getByText('완료'));
  expect(mockSaveProfile).toHaveBeenCalledWith({ ...mockProfile, birth_date: '2004-02-29' });
});
