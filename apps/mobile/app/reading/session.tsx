import Feather from '@expo/vector-icons/Feather';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useMemo, useState } from 'react';
import { FlatList, Pressable, StyleSheet, Text, View, type GestureResponderEvent, type ListRenderItemInfo } from 'react-native';

import { useFocusRefresh } from '@/hooks/use-focus-refresh';
import { useKeptChange } from '@/hooks/use-focus-load';
import { forScreen } from '@/lib/kept-reads';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { ReadingNoScript } from '@/components/reading/no-script';
import { Button, PrimaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { StatusScreen } from '@/components/ui/status-screen';
import { UnderlineTabs } from '@/components/ui/underline-tabs';
import { SkeletonRows } from '@/components/ui/skeleton';
import { useAppDialog } from '@/components/app-dialog';
import { DiffText } from '@/components/diff-text';
import { refreshRecordings, useRecordingPlayer } from '@/hooks/use-recording-player';
import { CHIP_TONE } from '@/lib/reading/script-cards';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import {
  practiceAgainParams,
  sessionChip,
  sessionDetailMeta,
  sessionLines,
  shortTime,
  type SessionLine,
} from '@/lib/reading/session-cards';
import { rangeTitle } from '@/lib/reading/session-plan';
import { directionLabel } from '@/lib/reading/session-results';
import { deleteSession, fetchSession, getCurrent, setCurrentSession } from '@/lib/reading/store';
import type { SessionDetail, SessionRecording } from '@/lib/reading/types';
import { translate as t } from '@/lib/i18n';
import { pt } from '@/components/ui/anchored-menu';

type Tab = 'all' | 'mine';

/**
 * 회차 상세(R4.9~R4.16, reading.session · reading.recording). 구간·배역·날짜·길이·상태, [전체 듣기](내 녹음을 줄 순서로),
 * 「대본」 [구간 전체 | 내 녹음만](처음엔 늘 구간 전체). 녹음은 듣기만 한다.
 * 진행 중 → [이어서 연습 · K/N줄] → R9, 완료 → [이 구간으로 다시 연습] → R8(그 배역·구간이 골라진 채).
 * 재생 주소는 10분 서명이라 만료됐으면 회차를 다시 조회해 새 주소를 받는다.
 */
export default function ReadingSession() {
  const router = useRouter();
  const { id } = useLocalSearchParams<{ id: string }>();
  const { confirm, sheet, alert, dialog } = useAppDialog();
  const script = getCurrent();
  const [detail, setDetail] = useState<SessionDetail | null>(null);
  const [failed, setFailed] = useState(false);
  const [tab, setTab] = useState<Tab>('all');
  /** 전체 듣기의 자리. 틀고 있을 때만 뜻이 있다. */
  const [listen, setListen] = useState<{ at: number; total: number } | null>(null);

  const rows = useMemo(() => (script && detail ? sessionLines(script, detail) : []), [script, detail]);
  const recorded = useMemo(() => rows.filter((r) => r.recording), [rows]);

  const load = useCallback(async () => {
    if (!id) return;
    setFailed(false);
    const next = await forScreen(() => fetchSession(id));
    if (next) setDetail(next);
    else setFailed(true);
  }, [id]);

  useFocusRefresh(load);
  useKeptChange(load);

  const { playingKey, play, toggle, stop } = useRecordingPlayer({
    refresh: () => refreshRecordings(id, setDetail),
    onFailed: () => {
      void load();
      void alert({ title: t('reading.listenAll'), message: t('reading.playbackFailed') });
    },
  });

  if (!script) return <ReadingNoScript />;

  if (!detail) {
    const header = <Stack.Screen options={{ title: t('reading.sessionTitle') }} />;
    if (!failed) {
      return (
        <View style={styles.root}>
          {header}
          <SkeletonRows count={5} avatar={false} />
        </View>
      );
    }
    return (
      <>
        {header}
        <StatusScreen title={t('reading.sessionLoadFailed')} body={t('reading.loadFailBody')} primary={{ label: t('common.retry'), onPress: () => void load() }} />
      </>
    );
  }

  const { progress } = detail;
  const chip = sessionChip(detail.status, progress);
  const tone = CHIP_TONE[chip.tone];
  const all = tab === 'all';
  const shown = all ? rows : recorded;
  const playable = recorded.map((r) => r.recording).filter((rec): rec is SessionRecording => !!rec?.playback_url);

  const listening = playingKey ? listen : null;
  const listenAll = () => {
    if (listening) {
      stop();
      return;
    }
    const playAt = (at: number) => {
      if (at >= playable.length) {
        stop();
        return;
      }
      setListen({ at: at + 1, total: playable.length });
      void play(playable[at].id, playable[at], { onDone: () => playAt(at + 1) });
    };
    playAt(0);
  };

  const more = (e?: GestureResponderEvent) =>
    void sheet({
      anchor: pt(e),
      title: t('reading.sessionOrdinal', { n: detail.ordinal }),
      actions: [{ label: t('reading.deleteSession'), icon: 'trash-2', destructive: true, onPress: () => void removeSession() }],
    });

  const removeSession = async () => {
    const ok = await confirm({
      title: t('reading.deleteSessionTitle'),
      message: t('reading.deleteSessionBody'),
      confirmLabel: t('common.delete'),
      destructive: true,
    });
    if (!ok) return;
    try {
      stop();
      await deleteSession(detail.id);
      router.back();
    } catch (e) {
      void alert({ title: t('reading.deleteFailTitle'), message: scriptErrorMessage(e) });
    }
  };

  const resume = () => {
    setCurrentSession(detail);
    router.push('/reading/play');
  };

  const renderLine = ({ item: row, index }: ListRenderItemInfo<SessionLine>) => {
    if (all && row.type !== 'dialogue') {
      return (
        <Text style={row.type === 'scene' ? styles.scene : styles.direction}>
          {row.type === 'direction' ? directionLabel(row.text) : row.text}
        </Text>
      );
    }
    const rec = row.recording;
    const playing = !!rec && playingKey === rec.id;
    const button = rec && (
      <Pressable
        style={[styles.playBtn, playing && styles.playBtnOn]}
        hitSlop={6}
        accessibilityRole="button"
        accessibilityLabel={playing ? t('reading.nowPlaying') : t('reading.listenAll')}
        ph-label="reading_session_play"
        onPress={() => {
          setListen(null);
          toggle(rec.id, rec);
        }}
      >
        <Feather name={playing ? 'pause' : 'play'} size={16} color={playing ? palette.onAccent : palette.blueDeep} />
      </Pressable>
    );
    const label = !all && rec && [
      row.dialogueNo !== null ? t('reading.lineNo', { n: row.dialogueNo }) : null,
      shortTime(rec.duration_ms / 1000),
      playing ? t('reading.nowPlaying') : null,
    ].filter(Boolean).join(' · ');
    return (
      <View style={[styles.line, index < shown.length - 1 && styles.lineDivider]}>
        {!all && button}
        <View style={styles.lineBody}>
          {all ? (
            <View style={styles.roleRow}>
              <Text style={[styles.role, row.mine && styles.roleMine]}>{row.role}</Text>
              {row.resumeHere && (
                <View style={styles.resumeTag}>
                  <Text style={styles.resumeTagText}>{t('reading.resumeHere')}</Text>
                </View>
              )}
            </View>
          ) : (
            <Text style={[styles.recLabel, playing && styles.recLabelOn]}>{label}</Text>
          )}
          <DiffText text={row.text} different={row.different} />
        </View>
        {all && button}
      </View>
    );
  };

  return (
    <View style={styles.root}>
      <Stack.Screen
        options={{
          title: t('reading.sessionOrdinal', { n: detail.ordinal }),
          headerShadowVisible: false,
          headerRight: () => (
            <Pressable hitSlop={8} accessibilityRole="button" accessibilityLabel={t('reading.more')} ph-label="reading_session_more" onPress={more}>
              <Feather name="more-horizontal" size={22} color={palette.text} />
            </Pressable>
          ),
        }}
      />
      {/* 구간은 수천 줄일 수 있어 보이는 줄만 그린다. */}
      <FlatList
        contentContainerStyle={styles.content}
        initialNumToRender={20}
        data={shown}
        keyExtractor={(row) => row.lineId}
        renderItem={renderLine}
        ListEmptyComponent={
          !all ? (
            <View style={styles.empty}>
              <InlineEmpty title={t('reading.noRecordings')} description={t('reading.noRecordingsHint')} />
            </View>
          ) : undefined
        }
        ListHeaderComponent={
          <>
            <View style={styles.head}>
              <Text style={styles.title}>{rangeTitle(detail.range_name, t)}</Text>
              <View style={styles.metaRow}>
                <Text style={styles.meta}>{sessionDetailMeta(detail)}</Text>
                <View style={[styles.chip, { backgroundColor: tone.bg }]}>
                  <Text style={[styles.chipText, { color: tone.color }]}>{chip.label}</Text>
                </View>
              </View>
              {playable.length > 0 && (
                <Button
                  variant="secondary"
                  size="md"
                  label={listening ? t('reading.stopListening', { k: listening.at, n: listening.total }) : t('reading.listenAll')}
                  icon={<Feather name={listening ? 'pause' : 'play'} size={16} color={palette.textSub} />}
                  style={styles.listenAll}
                  onPress={listenAll}
                />
              )}
            </View>

            <Text style={styles.sectionTitle}>{t('reading.sessionScript')}</Text>
            <UnderlineTabs
              tabs={[
                { key: 'all', label: t('reading.rangeWhole') },
                { key: 'mine', label: t('reading.myRecordingsOnly') },
              ]}
              value={tab}
              onChange={setTab}
            />
          </>
        }
      />

      <CtaBar>
        <PrimaryButton
          label={progress ? t('reading.resumeSession', progress) : t('reading.practiceRangeAgain')}
          icon={<Feather name={progress ? 'play' : 'rotate-ccw'} size={16} color={palette.onAccent} />}
          onPress={progress ? resume : () => router.push({ pathname: '/reading/range', params: practiceAgainParams(detail) })}
        />
      </CtaBar>
      {dialog}
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  content: { paddingHorizontal: space.gutter, paddingTop: space[1], paddingBottom: space[6] },
  head: { gap: space[1], paddingTop: space[1], paddingBottom: space[6] },
  title: { ...type.title1, color: palette.text },
  metaRow: { flexDirection: 'row', alignItems: 'center', gap: space[2], flexWrap: 'wrap' },
  meta: { ...type.caption, color: palette.textMeta },
  chip: { borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: 2 },
  chipText: type.micro,
  listenAll: { marginTop: space[2] },
  sectionTitle: { ...type.headline, color: palette.text, paddingBottom: space[3] },
  line: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[3] },
  lineDivider: { borderBottomColor: palette.border, borderBottomWidth: 1 },
  lineBody: { flex: 1, gap: space[1] },
  roleRow: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  role: { ...type.captionBold, color: palette.textMeta },
  roleMine: { color: palette.blueDeep },
  resumeTag: { borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: 2, backgroundColor: palette.blueSoft },
  resumeTagText: { ...type.micro, color: palette.blueDeep },
  direction: { ...type.body2, color: palette.textMeta, paddingVertical: space[3] },
  scene: { ...type.body2Bold, color: palette.textSub, paddingVertical: space[3] },
  recLabel: { ...type.micro, color: palette.textMeta },
  recLabelOn: { color: palette.blueDeep },
  playBtn: { width: 40, height: 40, borderRadius: radius.full, backgroundColor: palette.blueSoft, alignItems: 'center', justifyContent: 'center' },
  playBtnOn: { backgroundColor: palette.blue },
  empty: { paddingTop: space[2] },
});
