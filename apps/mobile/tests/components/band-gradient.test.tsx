import { render, screen } from '@testing-library/react-native';
import { StyleSheet, View } from 'react-native';

import { BandGradient, ScrimGradient } from '@/components/ui/band-gradient';

const { default: processBackgroundImage } = jest.requireActual('react-native/Libraries/StyleSheet/processBackgroundImage') as {
  default: (value: string) => { colorStops: unknown[] }[];
};

/** RN 이 네이티브로 넘기기 전에 푸는 함수로 풀어 본다. 못 푸는 값이면 빈 배열이 되어 번짐이 사라진다. */
const parsed = () => {
  const node = screen.getByTestId('box').children[0] as unknown as { props: { style: unknown } };
  return processBackgroundImage((StyleSheet.flatten(node.props.style as never) as { backgroundImage: string }).backgroundImage);
};

test('색 번짐은 방향과 색 자리를 그대로 넘긴다', async () => {
  await render(
    <View testID="box">
      <BandGradient stops={[[0, '#E4EEFC'], [0.555, '#FFFFFF'], [1, 'rgb(1,2,3)']]} horizontal />
    </View>,
  );
  expect(parsed()).toMatchObject([
    { type: 'linear-gradient', direction: { type: 'angle', value: 90 }, colorStops: [{ position: '0%' }, { position: '55.5%' }, { position: '100%' }] },
  ]);
});

test('반투명 막은 색 하나의 진하기만 바꾼다', async () => {
  await render(
    <View testID="box">
      <ScrimGradient color="#0F141E" alphas={[[0, 0], [1, 0.55]]} height={330} />
    </View>,
  );
  const [first] = parsed();
  expect(first).toMatchObject({ direction: { type: 'angle', value: 180 } });
  expect(first.colorStops).toHaveLength(2);
});
