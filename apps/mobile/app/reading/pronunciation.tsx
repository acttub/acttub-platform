import Feather from '@expo/vector-icons/Feather';
import { useFocusEffect, useLocalSearchParams } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { Image } from 'expo-image';

import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { useAppDialog } from '@/components/app-dialog';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useRecordingPlayer } from '@/hooks/use-recording-player';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import {
  detailedMarks,
  lineScore,
  markScore,
  markSegments,
  markedLineCount,
  misheardRows,
  pronunciationSettled,
  type PronunciationLine,
  type PronunciationMark,
  type PronunciationState,
} from '@/lib/reading/pronunciation-report';
import { latestRecordings } from '@/lib/reading/recording-plan';
import { fetchSession, getCurrent } from '@/lib/reading/store';
import type { SessionRecording } from '@/lib/reading/types';

/**
 * 채점이 끝날 때까지 다시 묻는 간격과 기다리는 시간. 긴 리딩은 채점이 9분 가까이 걸린다(11/25 운영) — 서버는 만드는 중이면 답을
 * 최대 10초 붙잡고(SOMA-1169) 오래 걸린 보고서가 다 되면 알림을 보낸다. 화면이 보이는 시간으로 15분을 넘기면 묻기를 멈추고
 * 「다시 확인」을 보인다. 잠깐 끊긴 것은 다시 묻고, 이어서 세 번 실패해야 실패로 본다.
 */
const POLL_MS = 4_000;
const POLL_BUDGET_MS = 15 * 60_000;
const POLL_FAILURES_MAX = 3;
/** 어절만 들을 때 앞뒤로 더 트는 여유(10/22 시안 — 150ms). */
const PAD_MS = 150;

/**
 * 리딩 발음 보고서(SOMA-606, 실험·PRO 표시) — 리딩 완료 화면의 작은 줄에서 온다.
 * 대본대로 읽은 줄을 보이고, 이번 녹음에서 확실히 다르게 들린 어절만 주황으로 칠한다(한 줄에 최대 2개, 10/22 승인).
 * 들어 보기는 이번 녹음만 튼다 — 지난 녹음 비교·모범 음성은 넣지 않는다(10/22 사용자). 자동 판정이라 단정하지 않는다.
 */
export default function PronunciationReportScreen() {
  const { sessionId } = useLocalSearchParams<{ sessionId?: string }>();
  const [state, setState] = useState<PronunciationState | null>(null);
  const [failed, setFailed] = useState(false);
  /** 기다리는 시간을 다 써서 묻기를 멈췄다 — 실패가 아니라 아직 만드는 중. */
  const [stalled, setStalled] = useState(false);
  /** 서버가 이 사람에게 아직 보고서를 열지 않았다(404 pronunciation_not_available) — 실패가 아니라 준비 중. */
  const [notReady, setNotReady] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [recordings, setRecordings] = useState<SessionRecording[]>([]);
  const { alert, dialog } = useAppDialog();
  /** 「상세 보고서」를 펼친 줄. 팝업 없이 줄 밑에 펼친다(10/24 팝업 규칙). */
  const [openLines, setOpenLines] = useState<ReadonlySet<number>>(new Set());
  const toggleLine = (lineNo: number) =>
    setOpenLines((prev) => {
      const next = new Set(prev);
      if (next.has(lineNo)) next.delete(lineNo);
      else next.add(lineNo);
      return next;
    });
  /** 이번 묻기에서 화면이 보인 시간과 이어서 실패한 수. [다시 확인]·[다시 시도]가 처음부터 센다. */
  const polled = useRef({ ms: 0, failures: 0 });
  const script = getCurrent();
  const latest = useMemo(() => latestRecordings(recordings), [recordings]);

  const loadRecordings = useCallback(async (): Promise<SessionRecording[]> => {
    if (!sessionId) return [];
    const detail = await fetchSession(sessionId).catch(() => null);
    if (detail) setRecordings(detail.recordings);
    return detail?.recordings ?? [];
  }, [sessionId]);

  useEffect(() => {
    void loadRecordings();
  }, [loadRecordings, attempt]);

  // 화면이 보이는 동안만 묻는다 — 다른 화면에 가렸거나 앱이 배경이면 멈추고, 돌아오면 바로 한 번 묻는다.
  const settled = !!state && pronunciationSettled(state.status);
  const asking = !!sessionId && !settled && !failed && !stalled && !notReady;
  useFocusEffect(
    useCallback(() => {
      if (!sessionId || !asking) return;
      let hide: (() => void) | null = null;
      const begin = () => {
        let shown = true;
        let timer: ReturnType<typeof setTimeout> | null = null;
        const from = Date.now();
        const spent = polled.current.ms;
        const poll = async () => {
          try {
            const next = await api.getPronunciationReport(sessionId);
            if (!shown) return;
            polled.current.failures = 0;
            setState(next);
            if (pronunciationSettled(next.status)) return;
          } catch (e) {
            if (!shown) return;
            if ((e as { code?: unknown } | null)?.code === 'pronunciation_not_available') {
              setNotReady(true);
              return;
            }
            polled.current.failures += 1;
            if (polled.current.failures >= POLL_FAILURES_MAX) {
              setFailed(true);
              return;
            }
          }
          if (spent + Date.now() - from < POLL_BUDGET_MS) timer = setTimeout(() => void poll(), POLL_MS);
          else setStalled(true);
        };
        void poll();
        hide = () => {
          shown = false;
          hide = null;
          polled.current.ms = spent + Date.now() - from;
          if (timer) clearTimeout(timer);
        };
      };
      if (AppState.currentState !== 'background') begin();
      const sub = AppState.addEventListener('change', (next) => {
        if (next === 'background') hide?.();
        else if (next === 'active' && !hide) begin();
      });
      return () => {
        sub.remove();
        hide?.();
      };
    }, [sessionId, asking]),
  );

  /** 보고서 줄의 대본 줄 id. 2026-12-25 이전 보고서에는 없어 열려 있는 대본에서 줄 번호와 글로 찾는다. */
  const lineIdOf = (line: PronunciationLine): string | null => {
    if (line.line_id) return line.line_id;
    if (!script) return null;
    const at = line.lineNo - 1;
    if (script.lines[at]?.text === line.text) return script.lineIds[at] ?? null;
    const found = script.lines.findIndex((l) => l.text === line.text);
    return found >= 0 ? script.lineIds[found] ?? null : null;
  };

  const { playingKey, toggle } = useRecordingPlayer({
    refresh: loadRecordings,
    onFailed: () => void alert({ title: t('pronReport.playLine'), message: t('reading.playbackFailed') }),
  });
  /** 줄을 튼다. 어절을 주면 그 어절만 앞뒤 여유를 두고 튼다. */
  const listen = (key: string, lineId: string, mark?: PronunciationMark) => {
    const rec = latest.get(lineId);
    if (!rec) return;
    const range = mark?.startMs != null && mark.endMs != null ? { fromMs: Math.max(0, mark.startMs - PAD_MS), toMs: mark.endMs + PAD_MS } : undefined;
    toggle(key, rec, { range });
  };

  if (notReady) {
    return <StatusScreen kind="empty" mascot={MASCOT.reading} title={t('pronReport.notReady')} />;
  }
  const retry = () => {
    setFailed(false);
    setStalled(false);
    setState(null);
    polled.current = { ms: 0, failures: 0 };
    setAttempt((n) => n + 1);
  };
  if (failed || !sessionId || (state && pronunciationSettled(state.status) && state.status !== 'skipped' && !(state.status === 'done' && state.report))) {
    return (
      <StatusScreen
        title={t('pronReport.failedTitle')}
        body={t('pronReport.failed')}
        primary={sessionId ? { label: t('common.retry'), onPress: retry } : undefined}
      />
    );
  }
  if (stalled && (!state || !pronunciationSettled(state.status))) {
    return (
      <StatusScreen
        kind="empty"
        mascot={MASCOT.reading}
        title={t('pronReport.stalledTitle')}
        body={t('pronReport.stalled')}
        primary={{ label: t('pronReport.checkAgain'), onPress: retry }}
      />
    );
  }
  if (!state || !pronunciationSettled(state.status)) {
    return (
      <View style={styles.waiting}>
        <Image source={MASCOT.reading} style={MASCOT_SIZE.xl} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
        <Text style={styles.waitingTitle}>{t('pronReport.waitingTitle')}</Text>
        <Text style={styles.waitingBody}>{t('pronReport.waiting')}</Text>
      </View>
    );
  }
  if (state.status === 'skipped' || !state.report) {
    return <StatusScreen kind="empty" mascot={MASCOT.reading} title={t('pronReport.skippedTitle')} body={t('pronReport.skipped')} />;
  }

  const report = state.report;
  const lines = report.lines ?? [];
  const markedCount = markedLineCount(report);
  const misheard = misheardRows(report);
  return (
    <>
      <ScrollView style={styles.root} contentContainerStyle={styles.content}>
        <Text style={styles.title}>{markedCount > 0 ? t('pronReport.titleSome', { count: markedCount }) : t('pronReport.titleNone')}</Text>
        <Text style={styles.sub}>{t('pronReport.sub')}</Text>
        {report.habit && (
          <View style={styles.habit}>
            <Text style={styles.habitKind}>{t('pronReport.habitKind')}</Text>
            <Text style={styles.habitText}>{report.habit.label}</Text>
          </View>
        )}

        {lines.map((line) => {
          const lineId = lineIdOf(line);
          const hasAudio = !!lineId && !!latest.get(lineId)?.playback_url;
          const lineKey = `line-${line.lineNo}`;
          const details = detailedMarks(line);
          const score = lineScore(line);
          const open = openLines.has(line.lineNo);
          return (
            <View key={line.lineNo} style={styles.line}>
              <Text style={styles.lineText}>
                {markSegments(line.text, line.marks).map((seg, i) => (
                  <Text key={i} style={seg.marked ? styles.marked : undefined}>
                    {seg.text}
                  </Text>
                ))}
              </Text>
              {score && <Text style={styles.lineScore}>{t('pronReport.lineScore', score)}</Text>}
              {(hasAudio || details.length > 0) && (
                <View style={styles.actions}>
                  {/* 상세 분석이 있는 어절은 단어 듣기를 펼친 칸 안에 둔다(11/1 사용자). 분석이 없는 어절만 여기 남긴다. */}
                  {hasAudio && line.marks.filter((mark) => !mark.detail).map((mark) => {
                    const key = `${lineKey}-${mark.index}`;
                    return (
                      <Pressable key={key} onPress={() => listen(key, lineId!, mark)} hitSlop={8} accessibilityRole="button" style={styles.chip}>
                        <Feather name={playingKey === key ? 'square' : 'play'} size={14} color={palette.amber} />
                        <Text style={styles.chipMarked}>{t('pronReport.playWord', { word: mark.word })}</Text>
                      </Pressable>
                    );
                  })}
                  {hasAudio && (
                    <Pressable onPress={() => listen(lineKey, lineId!)} hitSlop={6} accessibilityRole="button" style={styles.chip}>
                      <Feather name={playingKey === lineKey ? 'square' : 'play'} size={14} color={palette.blueDeep} />
                      <Text style={styles.chipText}>{t('pronReport.playLine')}</Text>
                    </Pressable>
                  )}
                  {details.length > 0 && (
                    <Pressable
                      onPress={() => toggleLine(line.lineNo)}
                      hitSlop={6}
                      accessibilityRole="button"
                      accessibilityState={{ expanded: open }}
                      style={[styles.chip, styles.chipDetail]}
                    >
                      <Text style={styles.chipMarked}>{t('pronReport.detail')}</Text>
                      <Feather name={open ? 'chevron-up' : 'chevron-down'} size={14} color={palette.amber} />
                    </Pressable>
                  )}
                </View>
              )}
              {open &&
                details.map((mark) => (
                  <View key={`detail-${mark.index}`} style={styles.detail}>
                    <View style={styles.detailTop}>
                      <Text style={[styles.detailHeard, styles.detailHeardText]}>
                        <Text style={styles.detailWord}>{mark.word} → </Text>
                        {mark.detail.heard}
                      </Text>
                      {hasAudio && (
                        <Pressable
                          onPress={() => listen(`${lineKey}-${mark.index}`, lineId!, mark)}
                          hitSlop={8}
                          accessibilityRole="button"
                          style={[styles.chip, styles.chipInCard]}
                        >
                          <Feather name={playingKey === `${lineKey}-${mark.index}` ? 'square' : 'play'} size={14} color={palette.amber} />
                          <Text style={styles.chipMarked}>{t('pronReport.playWord', { word: mark.word })}</Text>
                        </Pressable>
                      )}
                    </View>
                    <View style={styles.detailItem}>
                      <Text style={styles.detailKey}>{t('pronReport.detailScore')}</Text>
                      <Text style={styles.detailValue}>{t('pronReport.detailScoreValue', { score: markScore(mark.lpr) })}</Text>
                    </View>
                    <View style={styles.detailItem}>
                      <Text style={styles.detailKey}>{t('pronReport.detailWhere')}</Text>
                      <Text style={styles.detailValue}>
                        {mark.detail.where} · {mark.detail.kind}
                      </Text>
                    </View>
                    <View style={styles.detailItem}>
                      <Text style={styles.detailKey}>{t('pronReport.detailDiff')}</Text>
                      <Text style={styles.detailValue}>{mark.detail.diff}</Text>
                    </View>
                    <View style={styles.detailItem}>
                      <Text style={styles.detailKey}>{t('pronReport.detailPractice')}</Text>
                      <Text style={styles.detailValue}>{mark.detail.practice}</Text>
                    </View>
                  </View>
                ))}
            </View>
          );
        })}

        {misheard.length > 0 && (
          <View style={styles.misheard}>
            <Text style={styles.sectionTitle}>{t('pronReport.misheardTitle')}</Text>
            {misheard.map((m, i) => (
              <Text key={i} style={styles.misheardRow}>{t('pronReport.misheardRow', { word: m.word, heard: m.heard })}</Text>
            ))}
          </View>
        )}
        <Text style={styles.note}>{t('pronReport.note')}</Text>
      </ScrollView>
      {dialog}
    </>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  waiting: { flex: 1, backgroundColor: palette.bg, alignItems: 'center', paddingTop: 96, paddingHorizontal: space.gutter, gap: space[3] },
  waitingTitle: { ...type.title2, color: palette.text, textAlign: 'center' },
  waitingBody: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  content: { paddingHorizontal: space.gutter, paddingTop: space[4], paddingBottom: space[8], gap: space[6] },
  title: { ...type.title2, color: palette.text },
  sub: { ...type.body2, color: palette.textSub, marginTop: -space[5] },
  habit: { gap: space[1], backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4] },
  habitKind: { ...type.caption, color: palette.textMeta },
  habitText: { ...type.body1Bold, color: palette.text },
  line: { gap: space[2] },
  lineText: { ...type.body1, color: palette.text },
  lineScore: { ...type.caption, color: palette.textMeta },
  marked: { ...type.body1Bold, color: palette.amber, backgroundColor: palette.amberSoft },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  chip: { flexDirection: 'row', alignItems: 'center', gap: space[1], height: 32, backgroundColor: palette.bgSoft, borderRadius: radius.md, paddingHorizontal: space[3] },
  chipText: { ...type.body2Bold, color: palette.blueDeep },
  chipMarked: { ...type.body2Bold, color: palette.text },
  chipDetail: { backgroundColor: palette.amberSoft },
  detail: { gap: space[3], backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4], marginTop: space[1] },
  detailTop: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: space[2] },
  detailHeard: { ...type.body1Bold, color: palette.text },
  detailHeardText: { flexShrink: 1 },
  chipInCard: { backgroundColor: palette.bg, borderWidth: 1, borderColor: palette.border },
  detailWord: { ...type.body2Bold, color: palette.textMeta },
  detailItem: { gap: 2 },
  detailKey: { ...type.caption, color: palette.textMeta },
  detailValue: { ...type.body2, color: palette.text },
  misheard: { gap: space[2] },
  sectionTitle: { ...type.captionBold, color: palette.textMeta },
  misheardRow: { ...type.body2, color: palette.text },
  note: { ...type.caption, color: palette.textMeta },
});
