import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { ChoiceCard } from '@/components/choice-card';
import { SkeletonRows } from '@/components/ui/skeleton';
import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { MASCOT } from '@/components/ui/mascot';
import { MascotBubble } from '@/components/ui/mascot-bubble';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { space } from '@/constants/tokens';
import { useSceneStart } from '@/hooks/use-scene-start';
import { logEvent } from '@/lib/analytics';
import { translate as t } from '@/lib/i18n';
import { recordScriptFromDetail, setRecordScript } from '@/lib/practice/record-script';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { readingCoachScene } from '@/lib/reading/redesign-748';
import { getScriptDetail, listScripts, rememberedMyRoles } from '@/lib/reading/store';
import type { ScriptCard } from '@/lib/reading/types';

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
  const [scripts, setScripts] = useState<ScriptCard[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [picked, setPicked] = useState<string | null>(null);
  const [opening, setOpening] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setFailed(false);
    listScripts()
      // 서버의 내 배역은 리딩 회차에서만 온다. 아직 읽지 않은 대본은 대본 만들기 때 이 기기에 기억한 배역을 쓴다.
      .then((list) =>
        Promise.all(
          list.scripts.map(async (card) =>
            card.my_character_names.length > 0 ? card : { ...card, my_character_names: await rememberedMyRoles(card.id) },
          ),
        ),
      )
      .then((cards) => {
        if (!cancelled) {
          setScripts(cards);
          // 첫 대본을 미리 골라 둔다(UX 가이드 5절, 10/23).
          setPicked((was) => was ?? cards[0]?.id ?? null);
        }
      })
      .catch(() => {
        if (!cancelled) setFailed(true);
      });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  // 대본 없이 찍기 — 하단 탭 촬영과 같이 셔터 아래 용도 줄을 보이고 AI 코칭을 먼저 고른 채 연다. 찍고 AI 코칭으로 가면
  // 새 연습 준비가 지난번에 남은 이어하기 맥락을 붙잡지 않게 비운다.
  const shootWithoutScript = (from: 'list' | 'empty') => {
    setRecordScript(null);
    setContinueOrigin(null);
    logEvent('scene_start_no_script', { from });
    router.push({ pathname: '/record-video', params: { mode: 'ai', picker: '1' } });
  };

  // 고른 대본의 줄을 받아 촬영 화면 대본 카드와 장면 칸(제목·첫 장면·내 배역)을 채운다. 줄을 못 받으면 제목·배역만 채우고 간다.
  const record = async () => {
    if (scene && picked === NO_SCRIPT) return shootWithoutScript('list');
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
        lineIds: detail ? detail.lines.map((l) => l.id) : [],
        scenes: detail?.scenes ?? [],
        startIndex: 0,
        myRoles,
        t,
      }),
    });
    logEvent('coach_my_script_record', { script_id: script.id });
    router.push({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  };

  const empty = scripts !== null && scripts.length === 0;

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader
        title={t(scene ? 'coachScripts.sceneTitle' : 'coachScripts.title')}
        left={<NavIconButton icon="chevron-left" size={26} label={t('common.back')} phLabel="coach_scripts_back" onPress={() => router.back()} />}
      />
      {failed ? (
        <StatusScreen title={t('coachScripts.failTitle')} body={t('settings.retryLater')} primary={{ label: t('common.retry'), onPress: () => setAttempt((n) => n + 1) }} />
      ) : scripts === null ? (
        <SkeletonRows count={4} />
      ) : empty ? (
        <StatusScreen
          kind="empty"
          mascot={MASCOT.coach}
          title={t('coachScripts.emptyTitle')}
          body={t('coachScripts.emptySub')}
          primary={{ label: t('coachScripts.make'), onPress: () => router.replace('/script-cocreate') }}
          secondary={scene ? { label: t('coachScripts.noScript'), phLabel: 'coach_scripts_no_script', onPress: () => shootWithoutScript('empty') } : undefined}
        />
      ) : (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.body}>
            <MascotBubble title={t(scene ? 'coachScripts.sceneAsk' : 'coachScripts.ask')} guide={t(scene ? 'coachScripts.sceneGuide' : 'coachScripts.guide')} />
            {scene && (
              <ChoiceCard
                title={t('coachScripts.noScript')}
                sub={t('coachScripts.noScriptSub')}
                icon="video"
                tint="plain"
                selected={picked === NO_SCRIPT}
                phLabel="coach_scripts_no_script"
                onPress={() => setPicked(NO_SCRIPT)}
              />
            )}
            {scripts.map((script) => (
              <ChoiceCard
                key={script.id}
                title={script.title}
                sub={t('coachScripts.rowSub', {
                  count: script.dialogue_count,
                  roles: script.my_character_names.length > 0 ? script.my_character_names.join(', ') : t('coachScripts.noRole'),
                })}
                // pen P13.8 — 왼쪽 문서 아이콘(파랑, 칸 없음). 고르면 오른쪽에 채운 체크(SOMA-1065 고르기 카드 규칙).
                icon="file-text"
                tint="plain"
                selected={picked === script.id}
                phLabel="coach_scripts_pick"
                onPress={() => setPicked(script.id)}
              />
            ))}
          </ScrollView>
          <CtaBar>
            <TextButton label={t('coachScripts.make')} phLabel="coach_scripts_make" onPress={() => router.replace('/script-cocreate')} />
            <PrimaryButton
              label={t('coachScripts.next')}
              phLabel="coach_scripts_next"
              disabled={!picked}
              loading={opening || !!sceneStart.opening}
              loadingLabel={t('coachScripts.opening')}
              onPress={() => void record()}
            />
          </CtaBar>
        </View>
      )}
      {dialog}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1 },
  body: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3] },
});
