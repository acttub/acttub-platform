import Feather from '@expo/vector-icons/Feather';
import { Stack, useRouter } from 'expo-router';
import { useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { MarketingNoticeDialog } from '@/components/marketing-notice-dialog';
import { Markdown } from '@/components/markdown';
import { BlueSwitch } from '@/components/ui/list-rows';
import { Screen } from '@/components/ui/screen';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { api } from '@/lib/api';
import { consentChangeFailureAction, consentSettingsRows, type ConsentSettingsRow } from '@/lib/consent-entry';
import { requiredFirst } from '@/lib/consent-entry-submission';
import { translate as t } from '@/lib/i18n';
import { isMarketingConsent, marketingDecisionNotice, type MarketingNotice } from '@/lib/marketing-consent';
import { SkeletonRows } from '@/components/ui/skeleton';

function decisionLine(row: ConsentSettingsRow): string {
  if (row.decision === null) return t('settings.docUndecided');
  const word = t(row.decision === 'granted' ? 'settings.decisionGrantedShort' : 'settings.decisionDeclinedShort');
  return row.decidedDate ? `${word} · ${row.decidedDate}` : word;
}

/**
 * 동의 내역(pen OJWak, SOMA-748) — 예전 설정 화면의 동의 목록을 따로 뺐다. 문서를 누르면 그 자리에서 본문이 펼쳐진다.
 * 필수 문서는 내용만 보고(거두는 길은 탈퇴뿐), 선택 문서는 펼친 자리의 스위치로 동의와 거절을 오가며 바꾸는 즉시 저장한다.
 * 문서와 현재 결정은 서버의 동의 현황(GET /v2/consents/entry)이 정본이다 — 기기에 따로 적어 두지 않는다.
 */
export default function ConsentHistoryScreen() {
  const router = useRouter();
  const { alert, dialog } = useAppDialog();
  const [notice, setNotice] = useState<MarketingNotice | null>(null);
  const { data: rows, error, reload, setData } = useLoad('consents', async () =>
    requiredFirst(consentSettingsRows(await api.consentEntry())),
  );
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [updatingId, setUpdatingId] = useState<string | null>(null);

  // 선택 문서는 동의와 거절을 오간다. 바꾸는 즉시 저장하고, 되돌리려면 다시 바꾼다.
  const toggleConsent = async (row: ConsentSettingsRow, granted: boolean) => {
    if (updatingId || !row.canChange) return;
    const decision = granted ? 'granted' : 'declined';
    const show = (value: ConsentSettingsRow['decision']) =>
      setData((current) => current?.map((item) => item.id === row.id ? { ...item, decision: value } : item) ?? null);
    setUpdatingId(row.id);
    show(decision);
    try {
      await api.recordConsent(row.id, decision);
      // 결정 시각은 서버에서 받는다. 다시 읽지 못하면 방금 고른 값을 남긴다.
      await reload();
      // 광고성 정보 수신 동의·거부는 처리 결과를 알린다(정보통신망법 제50조 제7항).
      if (isMarketingConsent(row.type)) {
        setNotice(marketingDecisionNotice([{ type: row.type, decision }], new Date()));
      }
    } catch (err) {
      if (consentChangeFailureAction(err) === 'reload') {
        await reload();
        void alert({ title: t('settings.consentOutdatedTitle'), message: t('settings.consentOutdatedBody') });
      } else {
        show(row.decision);
        void alert({
          title: t('settings.changeFailTitle'),
          message: err instanceof Error ? err.message : t('common.tryLater'),
        });
      }
    }
    setUpdatingId(null);
  };

  if (!rows && error) {
    return (
      <Screen header={null}>
        <Stack.Screen options={{ headerShown: false }} />
        <StatusScreen
          header={t('settings.consentHistory')}
          onBack={() => router.back()}
          title={t('settings.consentLoadFail')}
          body={t('settings.retryLater')}
          primary={{ label: t('consent.reload'), onPress: () => void reload() }}
        />
      </Screen>
    );
  }

  return (
    <Screen title={t('settings.consentHistory')}>
      <Stack.Screen options={{ headerShown: false }} />
      {!rows ? (
        <SkeletonRows count={6} avatar={false} card={false} />
      ) : (
        <ScrollView contentContainerStyle={styles.list}>
          {rows.map((row, i) => {
            const open = !!expanded[row.id];
            const title = row.required ? row.title : `${row.title}${t('settings.optionalSuffix')}`;
            return (
              <View key={row.id} style={i > 0 && styles.divider}>
                <Pressable
                  onPress={() => setExpanded((e) => ({ ...e, [row.id]: !e[row.id] }))}
                  style={({ pressed }) => [styles.row, pressed && styles.pressed]}
                  accessibilityRole="button"
                  accessibilityLabel={title}
                  accessibilityState={{ expanded: open }}>
                  <View style={styles.rowText}>
                    <Text style={styles.rowTitle}>{title}</Text>
                    <Text style={[styles.rowSub, row.decision === null && styles.rowSubUndecided]}>{decisionLine(row)}</Text>
                  </View>
                  <Feather name={open ? 'chevron-up' : 'chevron-down'} size={18} color={palette.iconFaint} />
                </Pressable>
                {open && (
                  <View style={styles.docBody}>
                    {/* 판 번호는 보이지 않는다 — 사용자에게는 시행일만(SOMA-1080). */}
                    {row.effectiveDate ? <Text style={styles.docMeta}>{t('settings.docEffective', { date: row.effectiveDate })}</Text> : null}
                    {row.canChange && (
                      <View style={styles.switchRow}>
                        <Text style={styles.switchLabel}>{t('settings.decisionGranted')}</Text>
                        <BlueSwitch
                          value={row.decision === 'granted'}
                          onValueChange={(v) => void toggleConsent(row, v)}
                          disabled={updatingId !== null}
                          accessibilityLabel={title}
                        />
                      </View>
                    )}
                    <View style={styles.doc}>
                      <Markdown source={row.body} />
                    </View>
                  </View>
                )}
              </View>
            );
          })}
          <Text style={styles.note}>{t('settings.consentHistoryNote')}</Text>
        </ScrollView>
      )}
      {dialog}
      <MarketingNoticeDialog notice={notice} onClose={() => setNotice(null)} />
    </Screen>
  );
}

const styles = StyleSheet.create({
  list: { paddingHorizontal: space.gutter, paddingBottom: space[6] },
  divider: { borderTopWidth: 1, borderTopColor: palette.border },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[3] },
  pressed: { opacity: 0.6 },
  rowText: { flex: 1, minWidth: 0, gap: 2 },
  rowTitle: { ...type.body1Bold, color: palette.text },
  rowSub: { ...type.caption, color: palette.textMeta },
  rowSubUndecided: { ...type.captionBold, color: palette.amber },
  docBody: { paddingBottom: space[4], gap: space[3] },
  docMeta: { ...type.caption, color: palette.textMeta },
  switchRow: {
    height: 52,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: space[4],
    borderRadius: radius.md,
    backgroundColor: palette.bgSubtle,
  },
  switchLabel: { ...type.body1Bold, color: palette.text },
  doc: { padding: space[4], borderRadius: radius.md, borderWidth: 1, borderColor: palette.border },
  note: { ...type.caption, color: palette.textMeta, paddingVertical: space[3] },
});
