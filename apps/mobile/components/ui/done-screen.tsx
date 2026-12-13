import * as Haptics from 'expo-haptics';
import { useEffect, type ReactNode, type Ref } from 'react';
import { ScrollView, StyleSheet, Text, View, type ImageRequireSource, type ScrollViewInstance } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { KeyboardLift } from '@/components/keyboard-lift';
import { playSoundEffect } from '@/lib/sound-effects';
import { PrimaryButton } from '@/components/ui/buttons';
import { ActyMotion, type ActyMotionKind } from '@/components/ui/acty-motion';
import { CtaBar } from '@/components/ui/cta-bar';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

/**
 * 완료 화면 틀 — 디자인 시스템 pen 「DoneScreen」. 첫 완료와 그 뒤 완료가 같은 꼴이다.
 * 머리 없음 · 마스코트 120(완료 때 폴짝 뛴다, components/ui/acty-motion) · 제목 title1 · 대본 이름 body2 `text-sub` · 내용 칸(요약 · 다음 행동, `children`) · 아래 고정 「홈으로 가기」 하나.
 */
export function DoneScreen({
  mascot = MASCOT.jump,
  mascotMotion = 'celebrate',
  title,
  scriptName,
  children,
  onHome,
  homeDisabled,
  mascotTop,
  footer,
  scrollRef,
}: {
  mascot?: ImageRequireSource;
  /** 액티 움직임 — 축하할 일이 아닌 완료는 'none'. */
  mascotMotion?: ActyMotionKind;
  title: string;
  scriptName?: string | null;
  children?: ReactNode;
  onHome: () => void;
  homeDisabled?: boolean;
  mascotTop?: boolean;
  footer?: ReactNode;
  scrollRef?: Ref<ScrollViewInstance>;
}) {
  // 축하할 완료(액티가 기뻐하는 끝 화면)가 처음 뜰 때 짧은 효과음을 한 번 낸다(11/2 우영).
  const celebrate = mascotMotion === 'celebrate';
  useEffect(() => {
    if (!celebrate) return;
    playSoundEffect('complete');
    // 소리를 꺼 둔 사람도 끝난 걸 손으로 느끼게 가벼운 성공 진동을 한 번 준다(1.2.0 QA). 미지원 기기는 조용히 넘어간다.
    try {
      void Promise.resolve(Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success)).catch(() => {});
    } catch {
      // 햅틱 모듈 없음
    }
  }, [celebrate]);

  const insets = useSafeAreaInsets();
  return (
    <KeyboardLift style={[styles.root, { paddingTop: insets.top }]}>
      <ScrollView ref={scrollRef} keyboardShouldPersistTaps="handled" contentContainerStyle={[styles.body, mascotTop && styles.bodyTop]}>
        <ActyMotion testID="done-mascot" source={mascot} size={MASCOT_SIZE.xl} kind={mascotMotion} />
        <Text style={styles.title} accessibilityRole="header">
          {title}
        </Text>
        {scriptName ? <Text style={styles.script}>{scriptName}</Text> : null}
        {children ? <View style={styles.content}>{children}</View> : null}
      </ScrollView>
      <CtaBar>
        {footer}
        <PrimaryButton label={t('challengeDone.home')} onPress={onHome} disabled={homeDisabled} />
      </CtaBar>
    </KeyboardLift>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  body: { paddingTop: 96, paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3], alignItems: 'center' },
  bodyTop: { paddingTop: space[6] },
  title: { ...type.title1, color: palette.text, textAlign: 'center' },
  script: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  // 요약·다음 행동 칸은 화면 폭을 채운다(pen 「content slot」 fill).
  content: { alignSelf: 'stretch' },
});
