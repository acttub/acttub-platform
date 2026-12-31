import { useRouter } from 'expo-router';
import { ScrollView, StyleSheet, Text, View } from 'react-native';

import { Screen } from '@/components/ui/screen';
import { PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { ActyMotion } from '@/components/ui/acty-motion';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { api } from '@/lib/api';
import { doneSummary } from '@/lib/billing';
import { translate as t } from '@/lib/i18n';

/** ⑥ Pro · 결제 완료(SOMA-818). 완료 화면 틀 — 머리 없이 기쁜 액티 · 제목 · 설명 · 요금제 요약 · 아래 고정 [확인]. */
export default function ProDoneScreen() {
  const router = useRouter();
  const { data: me } = useLoad('billing', () => api.billingMe());
  const rows = doneSummary(me);
  const leave = () => (router.canGoBack() ? router.back() : router.replace('/settings'));
  return (
    <Screen edges={['top']} header={null}>
      <ScrollView contentContainerStyle={styles.body}>
        <ActyMotion testID="pro-done-mascot" source={MASCOT.jump} size={MASCOT_SIZE.xl} kind="celebrate" />
        <Text style={styles.title} accessibilityRole="header">{t('pro.doneTitle')}</Text>
        <Text style={styles.sub}>{t('pro.doneBody')}</Text>
        {rows.length > 0 && (
          <View style={styles.summary}>
            {rows.map((row) => (
              <View key={row.label} style={styles.row}>
                <Text style={styles.label}>{row.label}</Text>
                <Text style={styles.value}>{row.value}</Text>
              </View>
            ))}
          </View>
        )}
      </ScrollView>
      <CtaBar>
        <PrimaryButton label={t('common.confirm')} onPress={leave} phLabel="pro_done_confirm" />
      </CtaBar>
    </Screen>
  );
}

const styles = StyleSheet.create({
  body: { paddingTop: 96, paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3], alignItems: 'center' },
  title: { ...type.title1, color: palette.text, textAlign: 'center' },
  sub: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  summary: {
    alignSelf: 'stretch',
    gap: space[3],
    padding: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bgSubtle,
  },
  row: { flexDirection: 'row', justifyContent: 'space-between', gap: space[3] },
  label: { ...type.body2, color: palette.textMeta },
  value: { ...type.body2Bold, color: palette.text },
});
