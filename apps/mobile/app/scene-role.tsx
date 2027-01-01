import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useState } from 'react';

import { RecordChoices } from '@/components/record-choices';
import { StatusScreen } from '@/components/ui/status-screen';
import { useLoad } from '@/hooks/use-load';
import { recordWithoutScript } from '@/hooks/use-scene-start';
import { translate as t } from '@/lib/i18n';
import { recordScriptFromDetail, setRecordScript } from '@/lib/practice/record-script';
import { isGroupCharacter } from '@/lib/reading/session-plan';
import { getScriptDetail, rememberMyRoles } from '@/lib/reading/store';

/**
 * 연습 탭 「촬영하기」에서 고른 대본의 내 배역을 모를 때(리딩 회차도, 대본 만들기 때 기억한 배역도 없음) 그 자리에서 배역을
 * 고르는 화면(SOMA-1236). 예전에는 리딩 대본 상세로 보냈다. 대사가 있는 인물을 여러 명 고를 수 있고(리딩 배역 고르기와 같은
 * 뜻), 고른 배역은 이 기기에 기억한 뒤 장면 촬영(app/record-video mode=scene)으로 바꿔 연다.
 */
export default function SceneRoleScreen() {
  const router = useRouter();
  const { scriptId = '', from = 'step' } = useLocalSearchParams<{ scriptId?: string; from?: string }>();
  const load = useLoad(scriptId, getScriptDetail);
  const detail = load.data;
  const [picked, setPicked] = useState<string[]>([]);
  const [opening, setOpening] = useState(false);

  const people = (detail?.characters ?? []).filter((c) => !isGroupCharacter(c) && c.dialogue_count > 0);
  const toggle = (id: string) => setPicked((was) => (was.includes(id) ? was.filter((x) => x !== id) : [...was, id]));

  const shoot = async () => {
    if (!detail || opening) return;
    // 대본 순서대로 이름을 싣는다 — 누른 순서와 무관하게 촬영 화면·장면 칸에 같은 배역 줄이 보인다.
    const roles = people.filter((c) => picked.includes(c.id)).map((c) => c.name);
    if (roles.length === 0) return;
    setOpening(true);
    await rememberMyRoles(scriptId, roles).catch(() => undefined);
    setRecordScript(recordScriptFromDetail(detail, roles, scriptId));
    router.replace({ pathname: '/record-video', params: { mode: 'scene', from } });
  };

  return (
    <>
      <Stack.Screen options={{ headerShown: false }} />
      <RecordChoices
        step="role"
        load={load}
        items={people.map((c) => ({
          key: c.id, title: c.name, sub: t('sceneRole.lines', { count: c.dialogue_count }),
          icon: 'user', tint: 'plain', phLabel: 'scene_role_pick',
        }))}
        value={picked}
        onPick={toggle}
        opening={opening}
        onNext={() => void shoot()}
        empty={
          <StatusScreen
            kind="empty"
            title={t('sceneRole.emptyTitle')}
            body={t('sceneRole.emptySub')}
            primary={{ label: t('coachScripts.noScript'), onPress: () => recordWithoutScript(router, 'role') }}
          />
        }
      />
    </>
  );
}
