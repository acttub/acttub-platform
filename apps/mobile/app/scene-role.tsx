import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { ChoiceCard } from '@/components/choice-card';
import { PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { MascotBubble } from '@/components/ui/mascot-bubble';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { space } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';
import { recordScriptFromDetail, setRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { isGroupCharacter } from '@/lib/reading/session-plan';
import { getScriptDetail, rememberMyRoles } from '@/lib/reading/store';
import type { ScriptDetail } from '@/lib/reading/types';

/**
 * 연습 탭 「촬영하기」에서 고른 대본의 내 배역을 모를 때(리딩 회차도, 대본 만들기 때 기억한 배역도 없음) 그 자리에서 배역을
 * 고르는 화면(SOMA-1236). 예전에는 리딩 대본 상세로 보냈다. 대사가 있는 인물을 여러 명 고를 수 있고(리딩 배역 고르기와 같은
 * 뜻), 고른 배역은 이 기기에 기억한 뒤 장면 촬영(app/record-video mode=scene)으로 바꿔 연다.
 */
export default function SceneRoleScreen() {
  const router = useRouter();
  const { scriptId = '', from = 'step' } = useLocalSearchParams<{ scriptId?: string; from?: string }>();
  const [detail, setDetail] = useState<ScriptDetail | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [picked, setPicked] = useState<string[]>([]);
  const [opening, setOpening] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setFailed(false);
    getScriptDetail(scriptId)
      .then((d) => {
        if (!cancelled) setDetail(d);
      })
      .catch(() => {
        if (!cancelled) setFailed(true);
      });
    return () => {
      cancelled = true;
    };
  }, [scriptId, attempt]);

  const people = (detail?.characters ?? []).filter((c) => !isGroupCharacter(c) && c.dialogue_count > 0);
  const toggle = (id: string) => setPicked((was) => (was.includes(id) ? was.filter((x) => x !== id) : [...was, id]));

  const shoot = async () => {
    if (!detail || opening) return;
    // 대본 순서대로 이름을 싣는다 — 누른 순서와 무관하게 촬영 화면·장면 칸에 같은 배역 줄이 보인다.
    const roles = people.filter((c) => picked.includes(c.id)).map((c) => c.name);
    if (roles.length === 0) return;
    setOpening(true);
    await rememberMyRoles(scriptId, roles).catch(() => undefined);
    setRecordScript({ ...recordScriptFromDetail(detail, roles), scriptId, role: roles.join(', ') });
    router.replace({ pathname: '/record-video', params: { mode: 'scene', from } });
  };

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader
        title={t('sceneRole.title')}
        left={<NavIconButton icon="chevron-left" size={26} label={t('common.back')} phLabel="scene_role_back" onPress={() => router.back()} />}
      />
      {failed ? (
        <StatusScreen title={t('sceneRole.failTitle')} body={t('settings.retryLater')} primary={{ label: t('common.retry'), onPress: () => setAttempt((n) => n + 1) }} />
      ) : detail === null ? (
        <SkeletonRows count={4} />
      ) : people.length === 0 ? (
        // 대사가 있는 인물이 없는 대본 — 고를 칸이 없으니 대본 없이 찍는 길만 둔다.
        <StatusScreen
          kind="empty"
          title={t('sceneRole.emptyTitle')}
          body={t('sceneRole.emptySub')}
          primary={{
            label: t('coachScripts.noScript'),
            onPress: () => {
              setRecordScript(null);
              setContinueOrigin(null);
              router.replace({ pathname: '/record-video', params: { mode: 'ai', picker: '1' } });
            },
          }}
        />
      ) : (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.body}>
            <MascotBubble title={t('sceneRole.ask')} guide={t('sceneRole.guide')} />
            {people.map((c) => (
              <ChoiceCard
                key={c.id}
                title={c.name}
                sub={t('sceneRole.lines', { count: c.dialogue_count })}
                icon="user"
                tint="plain"
                selected={picked.includes(c.id)}
                phLabel="scene_role_pick"
                onPress={() => toggle(c.id)}
              />
            ))}
          </ScrollView>
          <CtaBar>
            <PrimaryButton
              label={t('sceneRole.shoot')}
              phLabel="scene_role_shoot"
              disabled={picked.length === 0}
              loading={opening}
              loadingLabel={t('coachScripts.opening')}
              onPress={() => void shoot()}
            />
          </CtaBar>
        </View>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1 },
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3] },
});
