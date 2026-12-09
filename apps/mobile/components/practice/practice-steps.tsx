import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Pressable, StyleSheet, Text, View, type ImageSourcePropType } from 'react-native';

import { MASCOT } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

export type PracticeStepKey = 'read' | 'shoot' | 'coach';

const STEPS: { key: PracticeStepKey; title: string; sub: string; art: ImageSourcePropType }[] = [
  { key: 'read', title: 'practiceTab.stepRead', sub: 'practiceTab.stepReadSub', art: MASCOT.reading },
  { key: 'shoot', title: 'practiceTab.stepShoot', sub: 'practiceTab.stepShootSub', art: MASCOT.slate },
  { key: 'coach', title: 'practiceTab.stepCoach', sub: 'practiceTab.stepCoachSub', art: MASCOT.coach },
];

/**
 * 연습 탭 맨 위 단계 셋 — ① 대사 익히기 → ② 촬영하기 → ③ 코칭 받기.
 * 12/2 사용자 피드백으로 가로 칸 셋을 세로 버튼 줄로 바꿨다 — 가로로 늘어놓으니 누르는 버튼으로 안 보였고,
 * 지금 차례 칸만 파랗게 칠한 것(SOMA-1188 2-1)도 불편하다고 해서 셋 다 같은 모양으로 둔다(`current` 는 읽기 도우미용 표시만).
 * 줄마다 액티 그림 · 번호와 이름 · 작은 설명 · 오른쪽 꺾쇠.
 * 12/8 사용자 「회색이라 버튼 같지 않다」 → 「셋 다 연한 색, 동그란 버튼은 없애」 — 셋 다 연한 파랑 바탕에 파란 이름.
 * 12/9 사용자 「연습하기 버튼인지, 눌러야 하는지 모르겠다」 → B안(질문 제목 + 고르기 카드) 모양에 A안 색(연한 파랑 바탕·파란 이름).
 * 번호(①②③)는 빼고, 설명은 무엇을 하는지 동사로 쓴다. 단계 순서는 줄 순서로만 보인다.
 */
export function PracticeSteps({ onPress, current = null }: { onPress: (step: PracticeStepKey) => void; current?: PracticeStepKey | null }) {
  return (
    <View style={styles.list}>
      <Text style={styles.heading} accessibilityRole="header">{t('practiceTab.stepsHeading')}</Text>
      {STEPS.map((step) => (
        <Pressable
          key={step.key}
          style={({ pressed }) => [styles.row, pressed && styles.pressed]}
          onPress={() => onPress(step.key)}
          accessibilityRole="button"
          accessibilityState={{ selected: step.key === current }}
          accessibilityLabel={t('practiceTab.stepA11y', { title: t(step.title), sub: t(step.sub) })}
          ph-label={`practice_step_${step.key}`}>
          <Image source={step.art} style={styles.art} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
          <View style={styles.texts}>
            <Text style={styles.title} numberOfLines={1}>{t(step.title)}</Text>
            <Text style={styles.sub} numberOfLines={1}>{t(step.sub)}</Text>
          </View>
          <Feather name="chevron-right" size={20} color={palette.blue} />
        </Pressable>
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  list: { gap: space[2] },
  heading: { ...type.headline, color: palette.text, marginBottom: space[1] },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[3] + 2, paddingHorizontal: space[4], borderRadius: radius.lg, backgroundColor: palette.blueSoft },
  pressed: { opacity: 0.85 },
  art: { width: 40, height: 40 },
  texts: { flex: 1, minWidth: 0, gap: 2 },
  title: { ...type.body1Bold, color: palette.blueDeep },
  sub: { ...type.caption, color: palette.textMeta },
});
