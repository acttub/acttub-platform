import { useRouter } from 'expo-router';
import type { ReactNode } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';

import { ChoiceCards, type ChoiceProps } from '@/components/choice-card';
import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { MascotBubble } from '@/components/ui/mascot-bubble';
import { Screen } from '@/components/ui/screen';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { space } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';

type Props = ChoiceProps<string> & {
  step: 'coach' | 'scene' | 'role';
  load: { data: unknown; error: unknown; reload: () => Promise<unknown> };
  empty: ReactNode;
  opening: boolean;
  onNext: () => void;
  dialog?: ReactNode;
};

/** 촬영 전 대본 한 편이나 배역 여럿을 고른다. 각 화면이 고른 값과 목록이 비었을 때의 행동을 정한다. */
export function RecordChoices({ step, load, empty, opening, onNext, dialog, ...choices }: Props) {
  const router = useRouter();
  const role = step === 'role';
  const scene = step === 'scene';
  const title = role ? 'sceneRole.title' : scene ? 'coachScripts.sceneTitle' : 'coachScripts.title';
  const ask = role ? 'sceneRole.ask' : scene ? 'coachScripts.sceneAsk' : 'coachScripts.ask';
  const guide = role ? 'sceneRole.guide' : scene ? 'coachScripts.sceneGuide' : 'coachScripts.guide';
  return (
    <Screen title={t(title)} edges={['top']} back={{ phLabel: role ? 'scene_role_back' : 'coach_scripts_back' }}>
      {load.error != null ? (
        <StatusScreen
          title={t(role ? 'sceneRole.failTitle' : 'coachScripts.failTitle')}
          body={t('settings.retryLater')}
          primary={{ label: t('common.retry'), onPress: () => void load.reload() }}
        />
      ) : load.data === null ? (
        <SkeletonRows count={4} />
      ) : !choices.items.length ? empty : (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.body}>
            <MascotBubble title={t(ask)} guide={t(guide)} />
            <ChoiceCards {...choices} />
          </ScrollView>
          <CtaBar>
            {!role && <TextButton label={t('coachScripts.make')} phLabel="coach_scripts_make" onPress={() => router.replace('/script-cocreate')} />}
            <PrimaryButton
              label={t(role ? 'sceneRole.shoot' : 'coachScripts.next')}
              phLabel={role ? 'scene_role_shoot' : 'coach_scripts_next'}
              disabled={!choices.value?.length}
              loading={opening}
              loadingLabel={t('coachScripts.opening')}
              onPress={onNext}
            />
          </CtaBar>
        </View>
      )}
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3] },
});
