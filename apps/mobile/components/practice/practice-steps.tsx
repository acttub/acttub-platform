import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Pressable, StyleSheet, Text, View, type ImageSourcePropType } from 'react-native';

import { MASCOT } from '@/components/ui/mascot';
import { heroCard } from '@/constants/hero-card';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

export type PracticeStepKey = 'read' | 'shoot' | 'coach';

const STEPS: { key: PracticeStepKey; no: string; title: string; sub: string; art: ImageSourcePropType }[] = [
  { key: 'read', no: '①', title: 'practiceTab.stepRead', sub: 'practiceTab.stepReadSub', art: MASCOT.reading },
  { key: 'shoot', no: '②', title: 'practiceTab.stepShoot', sub: 'practiceTab.stepShootSub', art: MASCOT.slate },
  { key: 'coach', no: '③', title: 'practiceTab.stepCoach', sub: 'practiceTab.stepCoachSub', art: MASCOT.coach },
];

/**
 * 연습 탭 맨 위 단계 셋 — ① 대사 익히기 → ② 촬영하기 → ③ 코칭 받기.
 * 12/2 사용자 피드백으로 가로 칸 셋을 세로 버튼 줄로 바꿨다 — 가로로 늘어놓으니 누르는 버튼으로 안 보였고,
 * 지금 차례 칸만 파랗게 칠한 것(SOMA-1188 2-1)도 불편하다고 해서 셋 다 같은 모양으로 둔다(`current` 는 읽기 도우미용 표시만).
 * 줄마다 액티 그림 · 번호와 이름 · 작은 설명 · 오른쪽 동그란 화살표.
 * 12/8 사용자 「회색이라 버튼 같지 않다 — 찐파·연파·찐파」 — ①③은 진한 파랑(heroCard) 바탕에 흰 글자, ②는 연한 파랑 바탕에 파란 글자.
 */
export function PracticeSteps({ onPress, current = null }: { onPress: (step: PracticeStepKey) => void; current?: PracticeStepKey | null }) {
  return (
    <View style={styles.list}>
      {STEPS.map((step, i) => {
        const deep = i % 2 === 0;
        return (
        <Pressable
          key={step.key}
          style={({ pressed }) => [styles.row, deep ? styles.rowDeep : styles.rowLight, pressed && styles.pressed]}
          onPress={() => onPress(step.key)}
          accessibilityRole="button"
          accessibilityState={{ selected: step.key === current }}
          accessibilityLabel={t('practiceTab.stepA11y', { no: i + 1, title: t(step.title), sub: t(step.sub) })}
          ph-label={`practice_step_${step.key}`}>
          <Image source={step.art} style={styles.art} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
          <View style={styles.texts}>
            <Text style={[styles.title, deep ? styles.titleDeep : styles.titleLight]} numberOfLines={1}>{`${step.no} ${t(step.title)}`}</Text>
            <Text style={[styles.sub, deep && styles.subDeep]} numberOfLines={1}>{t(step.sub)}</Text>
          </View>
          <View style={[styles.go, deep ? styles.goDeep : styles.goLight]}>
            <Feather name="chevron-right" size={16} color={deep ? heroCard.bg : palette.onAccent} />
          </View>
        </Pressable>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  list: { gap: space[2] },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[2], paddingHorizontal: space[4], borderRadius: radius.lg },
  rowDeep: { backgroundColor: heroCard.bg },
  rowLight: { backgroundColor: palette.blueSoft },
  pressed: { opacity: 0.85 },
  art: { width: 36, height: 36 },
  texts: { flex: 1, minWidth: 0, gap: 2 },
  title: { ...type.body2Bold },
  titleDeep: { color: palette.onAccent },
  titleLight: { color: palette.blueDeep },
  sub: { ...type.caption, color: palette.textMeta },
  subDeep: { color: palette.onMediaSub },
  go: { width: 28, height: 28, borderRadius: radius.full, alignItems: 'center', justifyContent: 'center' },
  goDeep: { backgroundColor: palette.onAccent },
  goLight: { backgroundColor: heroCard.bg },
});
