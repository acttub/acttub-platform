import { StyleSheet, View, type StyleProp, type ViewStyle } from 'react-native';

type Stop = readonly [number, string];

const percent = (p: number) => `${Math.round(p * 1000) / 10}%`;
const gradient = (to: 'bottom' | 'right', stops: readonly Stop[]) =>
  `linear-gradient(to ${to}, ${stops.map(([p, color]) => `${color} ${percent(p)}`).join(', ')})`;

/** 색 번짐 배경. stops 는 [위치(0~1), 색] 목록이고 위에서 아래로(horizontal 이면 왼쪽에서 오른쪽으로) 번진다. */
export function BandGradient({
  stops,
  style,
  horizontal = false,
}: {
  stops: readonly Stop[];
  style?: StyleProp<ViewStyle>;
  horizontal?: boolean;
}) {
  return (
    <View
      pointerEvents="none"
      style={[StyleSheet.absoluteFill, { backgroundImage: gradient(horizontal ? 'right' : 'bottom', stops) }, style]}
    />
  );
}

/** 영상 위에 까는 반투명 막 — 한 색의 진하기만 위에서 아래로 바꾼다. alphas: [위치(0~1), 진하기(0~1)] 목록. */
export function ScrimGradient({
  color,
  alphas,
  height,
  style,
}: {
  /** '#RRGGBB' */
  color: string;
  alphas: readonly (readonly [number, number])[];
  height: number;
  style?: StyleProp<ViewStyle>;
}) {
  const stops = alphas.map(([p, a]): Stop => [p, `${color}${Math.round(a * 255).toString(16).padStart(2, '0')}`]);
  return (
    <View
      pointerEvents="none"
      style={[{ position: 'absolute', left: 0, right: 0, height, backgroundImage: gradient('bottom', stops) }, style]}
    />
  );
}
