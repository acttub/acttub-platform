import Feather from '@expo/vector-icons/Feather';
import { Stack, useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import ReanimatedSwipeable, { type SwipeableMethods } from 'react-native-gesture-handler/ReanimatedSwipeable';
import { useKeptChange } from '@/hooks/use-focus-load';
import { forScreen } from '@/lib/kept-reads';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { ReadingNoScript } from '@/components/reading/no-script';
import { Button, PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { useAppDialog } from '@/components/app-dialog';
import { TitleEditDialog } from '@/components/title-edit-dialog';
import { leavingSavesSettled } from '@/lib/reading/progress-queue';
import { CHIP_TONE, relativeDay } from '@/lib/reading/script-cards';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import { sessionCardMeta, sessionChip } from '@/lib/reading/session-cards';
import { rangeTitle } from '@/lib/reading/session-plan';
import { ApiError } from '@/lib/api-request';
import { lastRead, noteWrite } from '@/lib/last-reads';
import { deleteScript, deleteSession, getCurrent, listSessions, openIntoCurrent, resetReadingState, type SavedScript } from '@/lib/reading/store';
import type { SessionCard } from '@/lib/reading/types';
import { translate as t } from '@/lib/i18n';
import { openAhead, pressAhead } from '@/lib/open-ahead';
import type { GestureResponderEvent } from 'react-native';

import { pt } from '@/components/ui/anchored-menu';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';

/**
 * 대본 상세(R4.1~R4.8, reading.session). 제목·대사 수·「대본 보기」·[목소리]·연습 기록(최근순, 줄마다 회차·구간·배역·상태)·[연습하기].
 * 회차 줄을 누르면 회차 상세, 왼쪽으로 밀면 [삭제]. 머리 ⋯ 는 제목 수정·목소리 바꾸기·대본 삭제.
 */
export default function ReadingDetail() {
  const router = useRouter();
  const { confirm, sheet, alert, dialog } = useAppDialog();
  // 목록에서 누르면 대본을 받기 전에 화면부터 연다. 주소에 id 가 없으면 이미 열어 둔 대본이다.
  const { id: asked } = useLocalSearchParams<{ id?: string }>();
  const [script, setScript] = useState<SavedScript | null>(() => (asked && getCurrent()?.id !== asked ? null : getCurrent()));
  /** 대본을 열지 못한 까닭. 서버에 없는 것과 연결이 끊긴 것을 다르게 말한다. */
  const [missing, setMissing] = useState<'gone' | 'failed' | null>(null);
  // 지난번에 받은 연습 기록이 있으면 바로 그린다 — 대본 본문을 다 받은 뒤에야 기록을 물어 늦게 떴다(11/3 폰 QA).
  const [sessions, setSessions] = useState<SessionCard[] | null>(() => {
    const id = asked ?? getCurrent()?.id;
    return (id && lastRead<{ sessions: SessionCard[] }>(`readingSessions:${id}`)?.sessions) || null;
  });
  const [editingTitle, setEditingTitle] = useState(false);
  const mounted = useRef(true);

  const load = useCallback(async () => {
    const id = asked ?? getCurrent()?.id;
    if (!id) return;
    // 대본 본문과 연습 기록을 같이 묻는다(전에는 본문이 온 뒤에 기록을 물었다).
    const settling = leavingSavesSettled();
    const sessionsRead = forScreen(() => listSessions(id)).catch(() => [] as SessionCard[]);
    const opened = await forScreen(() => openIntoCurrent(id)).then(
      (found) => ({ found, why: null }),
      (error: unknown) => ({ found: null, why: error instanceof ApiError && error.status === 404 ? ('gone' as const) : ('failed' as const) }),
    );
    if (!mounted.current) return;
    setMissing(opened.why);
    if (opened.why === 'gone') {
      resetReadingState();
      // 목록에 남아 있던 대본이 서버에는 없다. 돌아가면 목록을 새로 받는다.
      noteWrite();
      setScript(null);
    }
    // 연결이 끊긴 것이면 보이던 대본을 그대로 둔다.
    if (!opened.found) return;
    const s = opened.found;
    setScript({ ...s });
    const list = await sessionsRead;
    if (!mounted.current) return;
    setSessions(list);
    // 리딩에서 바로 나왔으면 마지막 위치 저장(또는 [시작] 전 회차 지우기)이 아직 가는 중일 수 있다 — 다 가면 한 번 더 불러온다.
    if (!settling) return;
    await settling;
    if (!mounted.current) return;
    const fresh = await listSessions(s.id).catch(() => null);
    if (fresh && mounted.current) setSessions(fresh);
  }, [asked]);

  useFocusEffect(
    useCallback(() => {
      mounted.current = true;
      void load();
      return () => {
        mounted.current = false;
      };
    }, [load]),
  );
  useKeptChange(load);

  if (!script && missing === 'failed') {
    const retry = () => {
      setMissing(null);
      void load();
    };
    return (
      <>
        <Stack.Screen options={{ title: '', headerShadowVisible: false }} />
        <StatusScreen title={t('reading.openFailTitle')} body={t('reading.loadFailBody')} primary={{ label: t('common.retry'), onPress: retry }} />
      </>
    );
  }
  if (!script && asked && !missing)
    return (
      <View style={styles.root}>
        <Stack.Screen options={{ title: '', headerShadowVisible: false }} />
        <SkeletonRows count={5} avatar={false} />
      </View>
    );
  if (!script) return <ReadingNoScript />;

  const removeScript = async () => {
    const ok = await confirm({
      title: t('reading.deleteTitle'),
      message: t('reading.deleteBody'),
      confirmLabel: t('common.delete'),
      destructive: true,
    });
    if (!ok) return;
    try {
      await deleteScript(script.id);
      router.dismissTo('/practice?mode=reading');
    } catch (e) {
      void alert({ title: t('reading.deleteFailTitle'), message: scriptErrorMessage(e) });
    }
  };

  const more = (e?: GestureResponderEvent) =>
    void sheet({
      anchor: pt(e),
      title: script.title,
      actions: [
        { label: t('reading.editAction'), icon: 'edit-2', onPress: () => setEditingTitle(true) },
        { label: t('reading.changeVoices'), icon: 'volume-2', onPress: () => router.push('/reading/roles') },
        { label: t('reading.deleteAction'), icon: 'trash-2', destructive: true, onPress: () => void removeScript() },
      ],
    });

  const removeSession = async (card: SessionCard) => {
    const ok = await confirm({
      title: t('reading.deleteSessionTitle'),
      message: t('reading.deleteSessionBody'),
      confirmLabel: t('common.delete'),
      destructive: true,
    });
    if (!ok) return;
    try {
      await deleteSession(card.id);
      void load();
    } catch (e) {
      void alert({ title: t('reading.deleteFailTitle'), message: scriptErrorMessage(e) });
    }
  };

  return (
    <GestureHandlerRootView style={styles.root}>
      <Stack.Screen
        options={{
          title: '',
          headerShadowVisible: false,
          headerRight: () => (
            <Pressable style={styles.moreBtn} hitSlop={8} accessibilityRole="button" accessibilityLabel={t('reading.more')} ph-label="reading_detail_more" onPress={more}>
              <Feather name="more-horizontal" size={22} color={palette.text} />
            </Pressable>
          ),
        }}
      />
      <ScrollView style={styles.scroll} contentContainerStyle={styles.content}>
        <View style={styles.head}>
          <Text style={styles.title}>{script.title}</Text>
          <Text style={styles.meta}>{t('reading.dialogueTotal', { count: script.dialogueCount })}</Text>
          <Pressable style={styles.viewScript} hitSlop={6} onPress={() => router.push('/reading/full')}>
            <Text style={styles.viewScriptText}>{t('reading.viewScript')}</Text>
            <Feather name="chevron-right" size={14} color={palette.blueDeep} />
          </Pressable>
          {/* 배역별 목소리 입구를 ⋯ 밖에도 둔다 — ⋯ 하나뿐이라 목소리 정하기가 없어진 것처럼 보였다(SOMA-860). */}
          <Button
            size="sm"
            label={t('reading.voicesButton')}
            accessibilityLabel={t('reading.changeVoices')}
            icon={<Feather name="volume-2" size={14} color={palette.blueDeep} />}
            phLabel="reading_detail_voices"
            style={styles.voices}
            onPress={() => router.push('/reading/roles')}
          />
        </View>

        <Text style={styles.sectionTitle}>{t('reading.sessionsTitle')}</Text>

        {sessions === null ? (
          <SkeletonRows count={3} />
        ) : sessions.length === 0 ? (
          <InlineEmpty title={t('reading.noSessions')} description={t('reading.noSessionsHint')} />
        ) : (
          sessions.map((card, i) => (
            <SessionRow
              key={card.id}
              card={card}
              last={i === sessions.length - 1}
              onOpen={() => router.push({ pathname: '/reading/session', params: { id: card.id } })}
              onDelete={() => void removeSession(card)}
            />
          ))
        )}
      </ScrollView>

      <CtaBar>
        <PrimaryButton
          label={t('reading.practice')}
          icon={<Feather name="play" size={16} color={palette.onAccent} />}
          onPress={() => router.push('/reading/range')}
        />
      </CtaBar>
      {dialog}
      <TitleEditDialog
        script={editingTitle ? script : null}
        onClose={(saved) => {
          setEditingTitle(false);
          if (saved) setScript(getCurrent());
        }}
      />
    </GestureHandlerRootView>
  );
}

function SessionRow({ card, last, onOpen, onDelete }: { card: SessionCard; last: boolean; onOpen: () => void; onDelete: () => void }) {
  const swipe = useRef<SwipeableMethods | null>(null);
  const chip = sessionChip(card.status, card.progress);
  const tone = CHIP_TONE[chip.tone];
  return (
    <ReanimatedSwipeable
      ref={swipe}
      friction={2}
      rightThreshold={40}
      overshootRight={false}
      renderRightActions={() => (
        <Pressable
          style={styles.swipeDelete}
          onPress={() => {
            swipe.current?.close();
            onDelete();
          }}
        >
          <Feather name="trash-2" size={18} color={palette.onAccent} />
          <Text style={styles.swipeDeleteText}>{t('common.delete')}</Text>
        </Pressable>
      )}
    >
      <Pressable ph-label="reading_detail_session" style={[styles.row, !last && styles.rowDivider]} onPress={onOpen} {...pressAhead(() => openAhead.session(card.id))}>
        <View style={styles.rowLeft}>
          <Text style={styles.rowOrdinal} numberOfLines={1}>{t('reading.sessionOrdinal', { n: card.ordinal })}</Text>
          <Text style={styles.rowSub} numberOfLines={1}>{relativeDay(card.started_at, Date.now())}</Text>
        </View>
        <View style={styles.rowBody}>
          <Text style={styles.rowRange} numberOfLines={1}>{rangeTitle(card.range_name, t)}</Text>
          <Text style={styles.rowSub} numberOfLines={1}>{sessionCardMeta(card)}</Text>
        </View>
        <View style={[styles.chip, { backgroundColor: tone.bg }]}>
          <Text style={[styles.chipText, { color: tone.color }]}>{chip.label}</Text>
        </View>
        <Feather name="chevron-right" size={18} color={palette.iconFaint} />
      </Pressable>
    </ReanimatedSwipeable>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  scroll: { flex: 1 },
  content: { paddingHorizontal: space.gutter, paddingTop: space[1], paddingBottom: space[6] },
  moreBtn: { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },
  head: { gap: space[1], paddingBottom: space[5] },
  title: { ...type.title1, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  viewScript: { flexDirection: 'row', alignItems: 'center', gap: space[1], alignSelf: 'flex-start', paddingTop: space[1] },
  viewScriptText: { ...type.body2Bold, color: palette.blueDeep },
  voices: { alignSelf: 'flex-start', marginTop: space[2] },
  sectionTitle: { ...type.headline, color: palette.text, paddingBottom: space[2] },
  row: {
    minHeight: 56,
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[3],
    backgroundColor: palette.bg,
  },
  rowDivider: { borderBottomColor: palette.border, borderBottomWidth: 1 },
  rowLeft: { minWidth: 56, flexShrink: 0, gap: space[1] },
  rowOrdinal: { ...type.body2Bold, color: palette.text },
  rowBody: { flex: 1, gap: space[1] },
  rowRange: { ...type.body2Bold, color: palette.text },
  rowSub: { ...type.caption, color: palette.textMeta },
  chip: { borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: space[1] },
  chipText: type.micro,
  swipeDelete: { width: 84, alignItems: 'center', justifyContent: 'center', gap: space[1], backgroundColor: palette.danger },
  swipeDeleteText: { ...type.captionBold, color: palette.onAccent },
});
