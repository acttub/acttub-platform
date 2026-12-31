import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { useFocusEffect } from 'expo-router';
import { useCallback, useState } from 'react';
import { Pressable, StyleSheet, Text, View, type ImageRequireSource } from 'react-native';

import { SkeletonGroup, SkeletonLine } from '@/components/ui/skeleton';
import { MASCOT } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { translate as t } from '@/lib/i18n';
import type { SuggestKind, Suggestion } from '@/lib/practice/practice-suggest';

export type PracticeStepKey = 'read' | 'shoot' | 'coach';

const STEPS: { key: PracticeStepKey; title: string; sub: string; art: ImageRequireSource }[] = [
  { key: 'read', title: 'practiceTab.stepRead', sub: 'practiceTab.stepReadSub', art: MASCOT.reading },
  { key: 'shoot', title: 'practiceTab.stepShoot', sub: 'practiceTab.stepShootSub', art: MASCOT.slate },
  { key: 'coach', title: 'practiceTab.stepCoach', sub: 'practiceTab.stepCoachSub', art: MASCOT.coach },
];
export { STEPS as PRACTICE_STEPS };

// 권유와 대본 줄이 가리키는 같은 걸음. 다시 읽기는 연습 단계는 읽기지만 누름 기록에는 again으로 남긴다.
export const PRACTICE_ACTIONS = {
  reading: { step: 'read', action: 'read', label: 'practiceTab.rowGoRead', icon: 'book-open', art: MASCOT.reading },
  read: { step: 'shoot', action: 'shoot', label: 'practiceTab.rowGoShoot', icon: 'video', art: MASCOT.slate },
  shot: { step: 'coach', action: 'coach', label: 'practiceTab.rowGoCoach', icon: 'message-circle', art: MASCOT.coach },
  coached: { step: 'read', action: 'again', label: 'practiceTab.rowGoAgain', icon: 'book-open', art: MASCOT.reading },
} as const;

/**
 * 연습 탭 맨 위 — 액티가 다음 한 걸음을 한 마디로 권한다(SOMA-1299, 시안 SOMA-1250 D안).
 * 왼쪽 액티 56 · 오른쪽 말풍선(권하는 말 + [권하는 걸음] [다른 연습]) · 아래 작은 순서 안내.
 * 「다른 연습」은 바텀시트 없이 이 자리에서 대사 익히기 · 촬영하기 · 코칭 받기 줄 셋을 펼친다(다시 누르면 접힌다).
 * `suggestion` 이 null 이면 아직 대본 목록을 받는 중이라 말풍선 자리만 회색으로 그린다.
 * 기록: 권유가 보이면 practice_suggest_view { kind }, 누르면 practice_suggest_tap { kind, button: go | other }.
 */
export function PracticeSuggest({
  suggestion,
  onGo,
  onPressStep,
  busy = false,
  current = null,
}: {
  suggestion: Suggestion | null;
  onGo: (kind: SuggestKind) => void;
  onPressStep: (step: PracticeStepKey) => void;
  busy?: boolean;
  current?: PracticeStepKey | null;
}) {
  const [open, setOpen] = useState(false);
  const kind = suggestion?.kind ?? null;
  const next = kind && kind !== 'start' ? PRACTICE_ACTIONS[kind] : null;
  const label = suggestion ? t(busy ? 'loadingText.preparing' : suggestion.action) : undefined;
  useFocusEffect(
    useCallback(() => {
      if (kind) logEvent('practice_suggest_view', { kind });
    }, [kind]),
  );

  return (
    <View style={styles.wrap} testID="practice-suggest">
      <View style={styles.top}>
        <Image
          source={next?.art ?? MASCOT.reading}
          style={styles.acty}
          contentFit="contain"
          cachePolicy="memory-disk"
          accessibilityIgnoresInvertColors
        />
        {suggestion ? (
          <View style={styles.bubble}>
            <Text style={styles.message} testID="practice-suggest-message">
              {t(suggestion.message, suggestion.params)}
            </Text>
            <View style={styles.buttons}>
              <Pressable
                style={({ pressed }) => [styles.go, (pressed || busy) && styles.pressed]}
                disabled={busy}
                onPress={() => {
                  logEvent('practice_suggest_tap', { kind: suggestion.kind, button: 'go' });
                  onGo(suggestion.kind);
                }}
                accessibilityRole="button"
                accessibilityLabel={label}
                accessibilityState={{ disabled: busy, busy }}
                ph-label={`practice_suggest_${suggestion.kind}`}
                testID="practice-suggest-go">
                <Feather name={next?.icon ?? 'plus'} size={16} color={palette.onAccent} />
                <Text style={styles.goText} numberOfLines={1}>
                  {label}
                </Text>
              </Pressable>
              <Pressable
                style={({ pressed }) => [styles.other, pressed && styles.pressed]}
                onPress={() => {
                  if (!open) logEvent('practice_suggest_tap', { kind: suggestion.kind, button: 'other' });
                  setOpen((was) => !was);
                }}
                accessibilityRole="button"
                accessibilityLabel={t('practiceTab.suggestOther')}
                accessibilityState={{ expanded: open }}
                ph-label="practice_suggest_other">
                <Text style={styles.otherText} numberOfLines={1}>{t('practiceTab.suggestOther')}</Text>
                <Feather name={open ? 'chevron-up' : 'chevron-down'} size={16} color={palette.textSub} />
              </Pressable>
            </View>
          </View>
        ) : (
          <SkeletonGroup style={styles.bubble}>
            <SkeletonLine size={type.body1} width="92%" />
            <SkeletonLine size={type.body1} width="60%" />
          </SkeletonGroup>
        )}
      </View>
      {open && <PracticeSteps onPress={onPressStep} current={current} />}
      <Text style={styles.flow}>{t('practiceTab.suggestFlow')}</Text>
    </View>
  );
}

/**
 * 단계 줄 셋 — 대사 익히기 · 촬영하기 · 코칭 받기. 맨 위 권유의 「다른 연습」을 누르면 펼쳐진다(SOMA-1299).
 * 12/2 사용자 피드백으로 가로 칸 셋을 세로 버튼 줄로 바꿨다 — 가로로 늘어놓으니 누르는 버튼으로 안 보였고,
 * 지금 차례 칸만 파랗게 칠한 것(SOMA-1188 2-1)도 불편하다고 해서 셋 다 같은 모양으로 둔다(`current` 는 읽기 도우미용 표시만).
 * 줄마다 액티 그림 · 이름 · 작은 설명 · 오른쪽 꺾쇠. 셋 다 연한 파랑 바탕에 파란 이름(12/8·12/9 사용자).
 */
export function PracticeSteps({ onPress, current = null }: { onPress: (step: PracticeStepKey) => void; current?: PracticeStepKey | null }) {
  return (
    <View style={styles.list}>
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
  wrap: { gap: space[2] },
  top: { flexDirection: 'row', alignItems: 'flex-start', gap: space[3] },
  acty: { width: 56, height: 56 },
  bubble: { flex: 1, minWidth: 0, gap: space[3], padding: space[4], borderRadius: radius.lg, backgroundColor: palette.bgSubtle },
  message: { ...type.body1, color: palette.text },
  buttons: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  go: { height: 40, flexDirection: 'row', alignItems: 'center', gap: space[1] + 2, paddingHorizontal: space[4], borderRadius: radius.full, backgroundColor: palette.blue },
  goText: { ...type.body2Bold, color: palette.onAccent },
  other: { height: 40, flexDirection: 'row', alignItems: 'center', gap: space[1], paddingHorizontal: space[4], borderRadius: radius.full, backgroundColor: palette.bgSoft },
  otherText: { ...type.body2Bold, color: palette.textSub },
  flow: { ...type.caption, color: palette.textMeta },
  list: { gap: space[2] },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[3] + 2, paddingHorizontal: space[4], borderRadius: radius.lg, backgroundColor: palette.blueSoft },
  pressed: { opacity: 0.85 },
  art: { width: 40, height: 40 },
  texts: { flex: 1, minWidth: 0, gap: 2 },
  title: { ...type.body1Bold, color: palette.blueDeep },
  sub: { ...type.caption, color: palette.textMeta },
});
