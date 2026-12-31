import { act, render, screen } from '@testing-library/react-native';
import { StyleSheet, View } from 'react-native';

import { PostImages } from '@/components/community/post-images';

jest.mock('expo-image', () => ({ Image: (props: object) => <MockView {...props} /> }));
const MockView = View;
jest.mock('@/lib/analytics', () => ({ logEvent: jest.fn() }));

test.each([
  ['보통 사진은 원본 비율', 900, 1600, 900 / 1600],
  ['아주 긴 사진은 1:3', 100, 9000, 1 / 3],
  ['아주 넓은 사진은 3:1', 9000, 100, 3],
])('글 속 사진: %s로 보인다', async (_name, width, height, ratio) => {
  await render(<PostImages images={[{ id: 'p1', url: 'https://i/1.jpg' } as never]} />);
  await act(async () => screen.getByTestId('post-image').props.onLoad({ source: { width, height } }));
  expect(StyleSheet.flatten(screen.getByTestId('post-image').props.style).aspectRatio).toBeCloseTo(ratio);
});
