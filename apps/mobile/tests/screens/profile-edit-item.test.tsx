import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import type { ReactElement } from 'react';

import ProfileEditItemScreen from '@/app/profile-edit-item';
import { api } from '@/lib/api';

const mockRouter = { back: jest.fn() };
jest.mock('expo-router', () => ({
  // 「완료」는 머리에 있어 머리의 오른쪽도 그린다.
  Stack: { Screen: ({ options }: { options?: { headerRight?: () => ReactElement } }) => options?.headerRight?.() ?? null },
  useRouter: () => mockRouter,
  useLocalSearchParams: () => ({ field: 'name' }),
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

test('저장 직전에 서버 값을 다시 읽어, 다른 기기에서 고친 소개와 활동 분야를 옛 값으로 되돌리지 않는다', async () => {
  (api.me as jest.Mock).mockResolvedValue({ profile: { ...mockProfile, bio: '다른 폰에서 고친 소개', directions: ['media'] } });
  mockSaveProfile.mockResolvedValue(undefined);
  await render(<ProfileEditItemScreen />);

  await fireEvent.changeText(screen.getByDisplayValue('민지'), '민지2');
  await fireEvent.press(screen.getByText('완료'));

  await waitFor(() => expect(mockRouter.back).toHaveBeenCalled());
  expect(mockSaveProfile).toHaveBeenCalledWith(expect.objectContaining({ name: '민지2', bio: '다른 폰에서 고친 소개', directions: ['media'] }));
});
