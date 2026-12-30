import { Stack } from 'expo-router';
import { ScrollView, StyleSheet } from 'react-native';

import { SamplePickerBody, useSamplePicker, useSavedScript } from '@/components/reading/sample-picker';
import { PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { MascotBubble } from '@/components/ui/mascot-bubble';
import { Screen } from '@/components/ui/screen';
import { space } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

/**
 * 예시 대본 고르기(pen R1.15). 목록·「이 대본으로 하기」는 components/reading/sample-picker 와 같다 —
 * 내 대본 올리기의 「대본 같이 만들기」(10/25)도 같은 부품을 화면 안에 펼쳐 쓴다.
 */
export default function SampleScriptPicker() {
  const { openSaved, nameDialog } = useSavedScript('sample');
  const picker = useSamplePicker({ openSaved });

  return (
    <Screen title={t('reading.samplePickTitle')} back={{ phLabel: 'reading_sample_back' }} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <ScrollView contentContainerStyle={styles.body}>
        <MascotBubble title={t('reading.samplePickAsk')} guide={t('reading.samplePickGuide')} />
        <SamplePickerBody list={picker.list} entry={picker.entry} pick={picker.pick} />
      </ScrollView>
      <CtaBar>
        <PrimaryButton
          label={t('reading.samplePickConfirm')}
          phLabel="reading_sample_confirm"
          loading={picker.busy}
          loadingLabel={t('loadingText.preparing')}
          onPress={picker.confirm}
        />
      </CtaBar>
      {nameDialog}
      {picker.dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[4] },
});
