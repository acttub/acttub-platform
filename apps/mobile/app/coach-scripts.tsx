import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useState } from 'react';

import { useAppDialog } from '@/components/app-dialog';
import type { Choice } from '@/components/choice-card';
import { MASCOT } from '@/components/ui/mascot';
import { RecordChoices } from '@/components/record-choices';
import { StatusScreen } from '@/components/ui/status-screen';
import { useLoad } from '@/hooks/use-load';
import { recordWithoutScript, useSceneStart } from '@/hooks/use-scene-start';
import { logEvent } from '@/lib/analytics';
import { translate as t } from '@/lib/i18n';
import { recordScriptFromDetail, setRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { readingCoachScene } from '@/lib/reading/redesign-748';
import { getScriptDetail, listScripts, rememberedMyRoles } from '@/lib/reading/store';

/**
 * 코칭 「내 대본으로 찍기」 — 저장한 대본(리딩·대본 만들기·붙여 넣기 모두 같은 목록) 중 하나를 고르고 「다음」을
 * 누르면, 리딩 끝 → 코칭과 같이 대본 제목·내 배역을 새 연습 장면 칸에 채워 카메라로 간다.
 *
 * purpose=scene 은 연습 탭 단계 칸 ② 「촬영하기」 — 제목·문구만 「찍을 대본 고르기」로 바꾸고, 「다음」은 대본을 보며 찍는
 * 장면 촬영(app/record-video mode=scene)을 연다(hooks/use-scene-start). 목록 맨 위 「대본 없이 찍기」는 대본 없이 셔터 아래
 * 용도 줄이 보이는 촬영을 연다(SOMA-1236). 대본이 하나도 없을 때도 같은 길을 둔다.
 */
const NO_SCRIPT = 'no-script';

export default function CoachScriptsScreen() {
  const router = useRouter();
  const scene = useLocalSearchParams<{ purpose?: string }>().purpose === 'scene';
  const sceneStart = useSceneStart();
  const { alert, dialog } = useAppDialog();
  const load = useLoad('scripts', async () => {
    const { scripts } = await listScripts();
    // 서버의 내 배역은 리딩 회차에서만 온다. 아직 읽지 않은 대본은 이 기기에 기억한 배역을 쓴다.
    return Promise.all(scripts.map(async (card) =>
      card.my_character_names.length ? card : { ...card, my_character_names: await rememberedMyRoles(card.id) },
    ));
  });
  const scripts = load.data;
  const [choice, setPicked] = useState<string | null>(null);
  const picked = choice ?? scripts?.[0]?.id ?? null;
  const [opening, setOpening] = useState(false);

  // 고른 대본의 줄을 받아 촬영 화면 대본 카드와 장면 칸(제목·첫 장면·내 배역)을 채운다. 줄을 못 받으면 제목·배역만 채우고 간다.
  const record = async () => {
    if (scene && picked === NO_SCRIPT) return recordWithoutScript(router, 'list');
    const script = scripts?.find((s) => s.id === picked);
    if (!script || opening) return;
    if (scene) {
      if ((await sceneStart.start(script, 'step')) === 'failed') {
        void alert({ title: t('coachScripts.sceneOpenFail'), message: t('settings.retryLater') });
      }
      return;
    }
    setOpening(true);
    const detail = await getScriptDetail(script.id).catch(() => null);
    setOpening(false);
    const myRoles = script.my_character_names;
    setRecordScript(detail ? recordScriptFromDetail(detail, myRoles) : null);
    setContinueOrigin({
      kind: 'reading',
      scene: readingCoachScene({
        title: script.title,
        lineIds: detail?.lines.map((l) => l.id) ?? [],
        scenes: detail?.scenes ?? [],
        startIndex: 0,
        myRoles,
        t,
      }),
    });
    logEvent('coach_my_script_record', { script_id: script.id });
    router.push({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  };

  // pen P13.8 — 파란 문서 아이콘은 바탕 없이, 선택하면 오른쪽에 체크를 보인다.
  const items: Choice<string>[] = (scripts ?? []).map((script) => ({
    key: script.id,
    title: script.title,
    sub: t('coachScripts.rowSub', {
      count: script.dialogue_count,
      roles: script.my_character_names.length ? script.my_character_names.join(', ') : t('coachScripts.noRole'),
    }),
    icon: 'file-text', tint: 'plain', phLabel: 'coach_scripts_pick',
  }));
  if (scene && items.length) items.unshift({
    key: NO_SCRIPT, title: t('coachScripts.noScript'), sub: t('coachScripts.noScriptSub'),
    icon: 'video', tint: 'plain', phLabel: 'coach_scripts_no_script',
  });

  return (
    <>
      <Stack.Screen options={{ headerShown: false }} />
      <RecordChoices
        step={scene ? 'scene' : 'coach'}
        load={load}
        items={items}
        value={picked}
        onPick={setPicked}
        opening={opening || !!sceneStart.opening}
        onNext={() => void record()}
        dialog={dialog}
        empty={
          <StatusScreen
            kind="empty"
            mascot={MASCOT.coach}
            title={t('coachScripts.emptyTitle')}
            body={t('coachScripts.emptySub')}
            primary={{ label: t('coachScripts.make'), onPress: () => router.replace('/script-cocreate') }}
            secondary={scene ? { label: t('coachScripts.noScript'), phLabel: 'coach_scripts_no_script', onPress: () => recordWithoutScript(router, 'empty') } : undefined}
          />
        }
      />
    </>
  );
}
