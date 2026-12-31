import { render, waitFor } from '@testing-library/react-native';

import CoachingRedirect from '@/app/coaching';
import ReadingRedirect from '@/app/reading/index';

const mockRouter = { dismissTo: jest.fn() };
jest.mock('expo-router', () => ({ useRouter: () => mockRouter }));

test.each([
  ['/reading', ReadingRedirect, '/practice?mode=reading'],
  ['/coaching', CoachingRedirect, '/practice?mode=coaching'],
])('예전 탭 주소 %s 는 탭 묶음을 새로 쌓지 않고 연습 탭으로 내려간다', async (_, Screen, target) => {
  await render(<Screen />);

  await waitFor(() => expect(mockRouter.dismissTo).toHaveBeenLastCalledWith(target));
});
