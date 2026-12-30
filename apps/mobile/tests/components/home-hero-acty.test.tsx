import { fireEvent, render, screen } from '@testing-library/react-native';
import { cancelAnimation, useReducedMotion, withDelay } from 'react-native-reanimated';

import { HomeHeroActy } from '@/components/home-hero-acty';

// 실제 지연과 애니메이션은 그대로 두고, 시작과 정리 횟수만 기록한다.
jest.mock('react-native-reanimated', () => {
  const real = jest.requireActual('react-native-reanimated');
  return {
    __esModule: true,
    ...real,
    useReducedMotion: jest.fn(),
    withDelay: jest.fn(real.withDelay),
    cancelAnimation: jest.fn(real.cancelAnimation),
  };
});

test('높이만 바뀌면 다시 뛰지 않고, 눌렀을 때 다시 뛰며 동작 줄이기를 켜면 멈춘다', async () => {
  jest.mocked(useReducedMotion).mockReturnValue(false);
  const delays = () => jest.mocked(withDelay).mock.calls.map(([ms]) => ms);
  const view = await render(<HomeHeroActy height={130} style={{}} />);
  expect(delays()).toEqual([350, 690, 1050]);
  await view.rerender(<HomeHeroActy height={170} style={{}} />);
  expect(delays()).toEqual([350, 690, 1050]);

  await fireEvent.press(screen.getByTestId('home-hero-acty'));
  expect(delays()).toEqual([350, 690, 1050, 0, 340]);
  jest.mocked(useReducedMotion).mockReturnValue(true);
  await view.rerender(<HomeHeroActy height={170} style={{}} />);
  expect(cancelAnimation).toHaveBeenCalledTimes(3);
  await fireEvent.press(screen.getByTestId('home-hero-acty'));
  expect(delays()).toEqual([350, 690, 1050, 0, 340]);
});
