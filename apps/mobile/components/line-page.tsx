import type { ReactNode } from 'react';
import { Modal, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { KeyboardLift } from '@/components/keyboard-lift';
import { CtaBar } from '@/components/ui/cta-bar';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { translate as t } from '@/lib/i18n';

/**
 * 줄 고치기·둘로 나누기가 같이 쓰는 전체 화면 페이지(SOMA-821). 아래에서 올라오는 시트 대신 화면 전체를 흰 배경으로 덮고
 * (페이드), 위 NavHeader(왼쪽 닫기·가운데 제목)와 아래 고정 바를 둔다. 아래 바는 KeyboardLift 안에 있어 키보드 위로 올라온다.
 * 안전 영역은 값으로 띄운다 — 머리를 숨긴 리딩 화면에서 연 모달은 SafeAreaView 가 위 여백을 못 받아 머리가 상태 막대와 겹쳤다.
 */
export function LinePage({
  mode,
  onClose,
  onSave,
  busy,
  canSave,
  error,
  children,
}: {
  mode: 'edit' | 'split';
  onClose: (saved: boolean) => void;
  onSave: () => void;
  busy: boolean;
  canSave: boolean;
  error: string | null;
  children: ReactNode;
}) {
  const insets = useSafeAreaInsets();
  const split = mode === 'split';
  const cancel = () => onClose(false);
  const dismiss = () => {
    if (!busy) cancel();
  };
  return (
    <Modal visible animationType="fade" statusBarTranslucent onRequestClose={dismiss}>
      <View style={[styles.page, { paddingTop: insets.top, paddingBottom: insets.bottom }]} accessibilityViewIsModal>
        <KeyboardLift aboveSafeBottom>
          <NavHeader
            title={t(split ? 'reading.lineMenuSplit' : 'reading.lineEditTitle')}
            left={<NavIconButton icon="x" label={t('common.close')} phLabel="line_page_close" onPress={dismiss} />}
          />
          <View style={styles.body}>
            <ScrollView style={styles.body} contentContainerStyle={split ? styles.splitContent : styles.editContent} keyboardShouldPersistTaps="handled">
              <Text style={split ? styles.splitSub : styles.editSub}>{t(split ? 'reading.lineSplitSub' : 'reading.lineEditSub')}</Text>
              {children}
              {error && <InlineErrorLine message={error} />}
            </ScrollView>
          </View>
          <CtaBar safeBottom={false}>
            <TextButton label={t('common.cancel')} onPress={cancel} disabled={busy} />
            <PrimaryButton
              label={t(split ? 'reading.lineSplitSave' : 'common.save')}
              onPress={onSave}
              disabled={!canSave}
              loading={busy}
              loadingLabel={split ? t('loadingText.saving') : undefined}
            />
          </CtaBar>
        </KeyboardLift>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: palette.bg },
  body: { flex: 1 },
  editSub: { ...type.body2, color: palette.textMeta },
  splitSub: { ...type.body2, color: palette.textSub },
  editContent: { gap: 10, paddingHorizontal: 20, paddingTop: 8, paddingBottom: 16 },
  splitContent: { gap: space[4], paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[4] },
});
