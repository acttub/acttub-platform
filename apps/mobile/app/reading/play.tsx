import { AdSlot } from '@/components/ad-slot';
import Feather from '@expo/vector-icons/Feather';
import { useNavigation, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { usePreventRemove } from 'expo-router/react-navigation';
import { AppState, Linking, Platform, Pressable, ScrollView, StyleSheet, Text, View, type LayoutChangeEvent, type ScrollViewInstance } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useAppDialog } from '@/components/app-dialog';
import { LineEditSheet } from '@/components/line-edit-sheet';
import { logEvent } from '@/lib/analytics';
import { hasMicPermission, micPermissionGranted, useReadingMic } from '@/hooks/use-reading-mic';
import { detectSttPolicy, useReadingStt } from '@/hooks/use-reading-stt';
import { hasSeenFirstReadingGuide, hideAutoAdvanceTip, isAutoAdvanceTipHidden, markFirstReadingGuideSeen } from '@/lib/reading/guide-flag';
import { Button, PrimaryButton } from '@/components/ui/buttons';
import { InfoBanner } from '@/components/ui/info-banner';
import { ReadingCoachMark } from '@/components/ui/reading-coach-mark';
import { ReadingStatus } from '@/components/ui/reading-status';
import { Toast } from '@/components/ui/toast';
import { COACH_MARKS, coachMarkFor, type CoachMark } from '@/lib/reading/redesign-748';
import { Image } from 'expo-image';
import Animated, { useAnimatedStyle, useReducedMotion, useSharedValue, withTiming } from 'react-native-reanimated';
import { Chip } from '@/components/ui/chip';
import { useWaitExit } from '@/hooks/use-wait-exit';
import { turnChip } from '@/lib/reading/turn-chip';
import type { LineDraft } from '@/lib/reading/line-edit';
import type { DialogueLine, ScriptLine } from '@/lib/reading/types';
import { roleLabel } from '@/lib/reading/session-plan';
import { monologueChunks, sentenceIndexes } from '@/lib/reading/monologue';
import { isLongLine, longCardHeight, nextSentence, splitSentences } from '@/lib/reading/long-line';
import { directionsBefore } from '@/lib/reading/direction-beat';
import { directionLabel } from '@/lib/reading/session-results';
import { isFirstReadingSession } from '@/lib/reading/first-reading';
import { aiReadsCurrent, canGoBack, isHidden, mmss, progressOf, shownText, turnSpan } from '@/lib/reading/session-run';
import { getCurrent, getCurrentSession, updateCurrent, type MaskMode, type SavedScript } from '@/lib/reading/store';
import { activeVariant, modelDownloadBytes } from '@/lib/reading/tts/assets';
import { formatDownloadProgress, loadPercent, type VoiceProgress } from '@/lib/reading/tts/download-progress';
import { hasPartnerLines, type VoiceSetup } from '@/lib/reading/partner-voice';
import { openPlayRunner, type PlayRunner } from '@/lib/reading/play-runner';
import { beatLines as beatLinesOf, elapsedAt, nextMonoChunk, type PlayState } from '@/lib/reading/play-state';
import { formatMegabytes } from '@/lib/reading/voice-policy';
import { markAppVoiceNoticed } from '@/lib/reading/voice-capability';
import { InviteLine } from '@/components/invite-card';
import { ReadingNoScript } from '@/components/reading/no-script';
import { ReadingDone } from '@/components/reading/play-done';
import { DirectionText, FirstWord, HiddenBars, ListeningBars, MeasureBox, PastLines, SentenceWindow, type WindowItem } from '@/components/reading/line-view';
import { translate as t } from '@/lib/i18n';
import { MASCOT as MASCOT_IMG, MASCOT_SIZE, type MascotPose } from '@/components/ui/mascot';
import { api } from '@/lib/api';
import { skipsFirstReadingGuide } from '@/lib/returning-account';
import { loadListenPrefs } from '@/lib/reading/listen-prefs';
import { useFullScreenAd } from '@/lib/full-screen-ad';

/**
 * 연습 실행(R9, reading.session). R8 시작·회차 상세 [이어서 연습]·완료의 [다시 연습]으로 들어온다.
 *
 * 화면은 「대본 흐름」 — 지나간 줄(지문 포함)이 위로 흐리게 쌓이고 지금 줄 카드가 맨 아래, 다음 대사는 보이지 않는다.
 * 읽기·듣기·녹음·넘김·진행 저장은 화면 밖의 실행기(play-runner)가 하고 규칙은 play-state 가 정한다. 이 화면은 그 상태를 그리고
 * 누른 것을 사건으로 보낸다. 1초마다 바뀌는 시간과 받아쓴 글은 그 칸(Elapsed·SaidText)만 다시 그린다.
 */

/** 시작하기 전의 화면. */
type Setup =
  | { kind: 'preparing'; progress: VoiceProgress | null }
  /** 마이크 권한이 없다 — 리딩은 녹음이 필수라 진행하지 않는다(SOMA-626). 「이어서 연습」·「다시 읽기」도 여기서 막힌다. */
  | { kind: 'need_mic' }
  | Exclude<VoiceSetup, { kind: 'ready' }>;

// 그릴 때 번역한다 — 언어를 바꾸면 껐다 켜지 않고 바로 바뀌어야 한다(lib/i18n onLanguageChange).
const masks = (): { key: MaskMode; label: string; desc: string }[] => [
  { key: 'none', label: t('reading.maskNone'), desc: t('reading.maskNoneDesc') },
  { key: 'mine', label: t('reading.maskMine'), desc: t('reading.maskMineDesc') },
  { key: 'all', label: t('reading.maskAll'), desc: t('reading.maskAllDesc') },
];
/** 아래 버튼 줄이 일시정지·이어서로 바뀐 뒤 누름을 받지 않는 시간. */
const CONTROLS_SWAP_LOCK_MS = 500;
/** 독백에서 읽는 문장을 둘 높이 — 화면 위에서 이만큼 아래(SOMA-934). */
const MONO_FOLLOW_TOP = 160;
/** 대사 카드에서 대사 글 밖의 높이 — 위아래 안쪽 여백(16·16)·머리와 글 사이(10)·테두리(1.5·1.5). 머리 높이는 따로 잰다(SOMA-1298). */
const CARD_CHROME = 45;
/** 준비 중에 기다리는 액티 자세(10/25 피드백 — 하트 눈 한 장이라 매번 같았다). */
const PREP_POSES: readonly MascotPose[] = ['breathe', 'reading', 'hamlet'];

const COACH_TEXT: Record<CoachMark, string> = {
  partner: 'reading.coachPartner',
  mine: 'reading.coachMine',
  next: 'reading.coachNext',
  alone: 'reading.coachAlone',
};

export default function ReadingPlay() {
  const router = useRouter();
  const [script] = useState(getCurrent);
  // 이 화면이 연 회차다 — 다시 연습으로 현재 회차가 바뀌어도 그대로다.
  const [play] = useState(() => {
    const session = getCurrentSession();
    return script && session ? openPlayRunner(script, session) : null;
  });
  if (!script || !play) return <ReadingNoScript header={t('reading.tabTitle')} onBack={() => router.dismissTo('/practice?mode=reading')} />;
  return <Play play={play} opened={script} />;
}

/** 진행 시간. 1초마다 이 글자만 다시 그린다. */
function Elapsed({ state, label }: { state: PlayState; label: (time: string) => string }) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    if (state.clock === null) return;
    let timer: ReturnType<typeof setTimeout>;
    /** 초가 바뀌는 때에 맞춘다 — 1초 간격으로만 걸면 조금씩 밀려 한 초를 건너뛰어 보인다. */
    const arm = () => {
      timer = setTimeout(() => {
        setNow(Date.now());
        arm();
      }, 1000 - (elapsedAt(state, Date.now()) % 1000));
    };
    arm();
    return () => clearTimeout(timer);
  }, [state]);
  return <Text style={styles.counter}>{label(mmss(elapsedAt(state, Math.max(now, state.clock ?? 0))))}</Text>;
}

/** 「방금 말한 것」 — 받아쓴 글이 올 때마다 이 칸만 다시 그린다. pinned 는 버튼 줄 위에 고정한 독백의 두 줄. */
function SaidBox({ play, pinned }: { play: PlayRunner; pinned?: boolean }) {
  const said = useSyncExternalStore(play.subscribe, () => play.state().said);
  return (
    <View style={[styles.saidBox, pinned && styles.monoSaidBar]}>
      <Text style={styles.saidLabel}>{t('reading.saidLabel')}</Text>
      <Text style={styles.saidText} {...(pinned ? { numberOfLines: 2, ellipsizeMode: 'head' as const } : {})}>
        {said || t('reading.noSpeechYet')}
      </Text>
    </View>
  );
}

/**
 * 첫 리딩 안내(SOMA-748, 10/29 되살림) — 화면을 덮지 않고 진행 상태에 맞는 말풍선을 하나씩 띄운다. 상대 차례 → 내 차례 → 읽은 뒤
 * 「다음」 → 가린 대사 순. 진행 규칙(자동 넘김·듣기)은 건드리지 않는다.
 */
function useFirstReadingCoach(play: PlayRunner, state: PlayState, scriptId: string, maskMode: MaskMode) {
  const [on, setOn] = useState(false);
  /** 이 계정의 첫 리딩이다. */
  const [first, setFirst] = useState(false);
  /** 이미 지나간 안내. */
  const [done, setDone] = useState<ReadonlySet<CoachMark>>(() => new Set());
  const shown = useRef<CoachMark | null>(null);
  const spoke = useSyncExternalStore(play.subscribe, () => play.state().said.trim().length > 0);
  // 이어 읽는 회차거나 다른 대본을 읽어 본 계정(앱을 다시 깐 기존 사용자)은 첫 리딩이 아니다 — 안내 없이 본 것으로 남긴다(10/26).
  const resumed = play.session.progress_seq > 0;
  useEffect(() => {
    let alive = true;
    void hasSeenFirstReadingGuide().then(async (seen) => {
      if (!alive || seen) return;
      const scripts = resumed
        ? null
        : await Promise.resolve()
            .then(() => api.listReadingScripts())
            .then((r) => r.scripts)
            .catch(() => null);
      if (!alive) return;
      if (skipsFirstReadingGuide({ resumed, scriptId, scripts })) {
        void markFirstReadingGuideSeen();
        return;
      }
      setOn(true);
      setFirst(true);
    });
    return () => {
      alive = false;
    };
  }, [resumed, scriptId]);

  const { run } = state;
  const line = run.lines[run.index];
  const hiddenMine = line?.type === 'dialogue' && run.myRoles.includes(line.role) && isHidden({ maskMode, line, isMine: true });
  const running = state.started && !state.closed && !state.ended && !state.hold;
  const mark = on && running ? coachMarkFor({ done, status: run.status, said: spoke, hiddenMine }) : null;
  const finish = useCallback((passed: CoachMark) => {
    setDone((prev) => {
      if (prev.has(passed)) return prev;
      const next = new Set(prev).add(passed);
      if (next.size === COACH_MARKS.length) {
        setOn(false);
        void markFirstReadingGuideSeen();
      }
      return next;
    });
  }, []);
  // 띄웠던 안내는 그 때(상대 차례·내 차례)가 지나가면 본 것으로 친다.
  useEffect(() => {
    const prev = shown.current;
    shown.current = mark;
    if (prev && prev !== mark) finish(prev);
  }, [mark, finish]);
  // 리딩을 끝까지 했으면 다 못 봤어도 다음부터는 띄우지 않는다.
  const ended = !!state.ended;
  useEffect(() => {
    if (ended && on) {
      setOn(false);
      void markFirstReadingGuideSeen();
    }
  }, [ended, on]);
  return { mark, finish, first };
}

function Play({ play, opened }: { play: PlayRunner; opened: SavedScript }) {
  // 떠날 때 마이크 훅의 정리보다 먼저 거둬야 듣던 녹음이 남는다 — 그래서 훅들보다 앞에 둔다.
  useEffect(() => play.mount(), [play]);
  const mic = useReadingMic();
  const stt = useReadingStt();
  useEffect(() => play.attach({ mic, stt }), [play, mic, stt]);
  const state = useSyncExternalStore(play.subscribe, play.shown);
  const { run, hold, aid, notice, rules, turnDone } = state;
  const { monologue, listenAll } = rules;
  /** 핸즈프리(SOMA-954) — 내 차례에 마이크를 열지 않고 대사 길이만큼 쉬고 넘어간다. */
  const handsFree = rules.advance === 'timed';
  const { session } = play;

  const router = useRouter();
  const navigation = useNavigation();
  const insets = useSafeAreaInsets();
  const { confirm, dialog } = useAppDialog();
  const showFullScreenAd = useFullScreenAd();
  // 한 번 들어온 동안은 같은 자세 — 다시 그릴 때마다 바뀌면 깜빡여 보인다.
  const [prepPose] = useState(() => PREP_POSES[Math.floor(Math.random() * PREP_POSES.length)]);
  /** 줄을 고치면 새것으로 바뀐다. */
  const [script, setScript] = useState(opened);
  // 진행은 함께 말하는 줄까지 내 차례로 센다(turnRoles). 화면에 「내 배역」으로 보이는 것은 고른 배역 이름만이다.
  const myNames = script.characters.filter((c) => session.my_character_ids.includes(c.id)).map((c) => c.name);
  /** 첫 리딩 모드로 시작한 회차(10/29) — 위에 「그만 읽기」를 두고, 멈춰도 첫 리딩 끝 화면으로 간다. */
  const firstReading = isFirstReadingSession(session.id);
  const [firstStopped, setFirstStopped] = useState(false);
  const [maskMode, setMaskMode] = useState<MaskMode>(opened.maskMode ?? 'none');
  const coach = useFirstReadingCoach(play, state, script.id, maskMode);
  const [setup, setSetup] = useState<Setup>({ kind: 'preparing', progress: null });
  /** 무료 배우의 두 번째 리딩부터 「Pro는 계속 이 목소리로」 한 줄을 보인다(SOMA-917). */
  const [proVoiceHint, setProVoiceHint] = useState(false);
  useEffect(() => {
    if (proVoiceHint) logEvent('pro_hint_shown', { trigger: 'reading_voice' });
  }, [proVoiceHint]);

  // ── 준비 → 시작 ────────────────────────────────────────────────────────────
  const prepare = useCallback(async () => {
    setSetup({ kind: 'preparing', progress: null });
    const failed = await play.prepare({
      askDownload: (size) =>
        confirm({
          title: t('reading.downloadAskTitle'),
          message: t('reading.downloadAskBody', { size }),
          confirmLabel: t('reading.downloadNow'),
          cancelLabel: t('reading.downloadLater'),
        }),
      onProgress: (progress) => setSetup({ kind: 'preparing', progress }),
      onProOnly: () => setProVoiceHint(true),
    });
    if (failed) setSetup(failed);
  }, [play, confirm]);

  // 전체 듣기·핸즈프리는 마이크를 열지 않는다 — 녹음·음성 인식 권한을 묻지 않고, 없어도 시작한다(11/1 폰 확인: 권한 창이 세 번 떴다).
  const listenOnly = listenAll || handsFree;
  const begin = async (micOk: boolean) => {
    // 묻는 동안 화면을 떠났으면 음성 인식 권한을 이어서 묻지 않는다.
    if (play.gone()) return;
    if (!micOk) {
      setSetup({ kind: 'need_mic' });
      return;
    }
    setSetup({ kind: 'preparing', progress: null });
    const [tipHidden, prefs, policy] = await Promise.all([isAutoAdvanceTipHidden(), loadListenPrefs(), listenOnly ? null : detectSttPolicy()]);
    if (play.gone()) return;
    play.configure({ tipHidden, prefs, stt: policy?.kind === 'stt' });
    await prepare();
  };
  useEffect(() => {
    void Promise.resolve(listenOnly || hasMicPermission()).then(begin);
    // 화면을 열 때 한 번만.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // 마이크 안내에서 설정을 열고 켠 뒤 돌아오면 그대로 이어서 준비한다.
  useEffect(() => {
    if (setup.kind !== 'need_mic') return;
    const sub = AppState.addEventListener('change', (next) => {
      if (next === 'active') void micPermissionGranted().then((granted) => (granted ? begin(true) : undefined));
    });
    return () => sub.remove();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [setup.kind]);

  // ── 누른 것 ────────────────────────────────────────────────────────────────
  const doPause = () => play.send({ type: 'pause', cut: false });
  const jumpBack = useCallback((index: number) => play.send({ type: 'jump', index }), [play]);

  /** 첫 리딩의 「그만 읽기」 — 읽는 중이면 멈춘 뒤 여기까지로 끝내고 첫 리딩 끝 화면으로 간다(10/29). */
  const firstStop = () => {
    setFirstStopped(true);
    doPause();
    play.send({ type: 'stop' });
  };

  // [시작]을 한 번 누르면 이 기기에서는 다음부터 시작 전 안내를 띄우지 않는다 — 따로 「숨기기」를 고르게 하지 않는다(10/29).
  const closeTip = () => {
    void hideAutoAdvanceTip();
    play.send({ type: 'release' });
  };

  // 고르면 바뀐 값을 저장하고 줄을 접는다 — 접히면서 멈췄던 자동 넘김이 다시 돈다.
  const changeMask = (mode: MaskMode) => {
    setMaskMode(mode);
    void updateCurrent({ maskMode: mode });
    play.send({ type: 'release' });
  };

  /** 리딩 중 줄 고치기(SOMA-728) — 고치는 줄과, 열기 전에 진행 중이었는지(닫으면 이어서 한다). */
  const [editing, setEditing] = useState<{ resumes: boolean; lineId: string; draft: LineDraft; choices?: { lineId: string; text: string }[]; drafts?: Record<string, LineDraft> } | null>(null);
  /**
   * 지금 대사 줄을 고친다 — 리딩을 멈추고 대본 전체와 같은 고치기 시트를 연다. 저장은 줄 단위라, 묶인 대사(SOMA-806)면 고칠 줄을 시트 안
   * 「고칠 줄」 칩으로 고른다(SOMA-821: 고르기 시트를 없앴다).
   */
  const openLineEdit = () => {
    if (run.lines[run.index]?.type !== 'dialogue') return;
    doPause();
    const { start, end } = turnSpan(run);
    const drafts: Record<string, LineDraft> = {};
    const choices: { lineId: string; text: string }[] = [];
    for (let i = start; i <= end; i++) {
      const { role, text } = run.lines[i] as DialogueLine;
      drafts[run.lineIds[i]] = { kind: 'dialogue', characterId: script.characters.find((c) => c.name === role)?.id ?? null, text };
      choices.push({ lineId: run.lineIds[i], text });
    }
    const lineId = run.lineIds[start];
    setEditing({ resumes: run.status !== 'paused', lineId, draft: drafts[lineId], ...(choices.length > 1 ? { choices, drafts } : {}) });
  };
  /** 시트를 닫으면 고친 대본을 진행에 반영하고, 진행 중이었으면 그 줄부터 이어서 한다. */
  const closeLineEdit = (saved: boolean) => {
    const fresh = getCurrent();
    if (saved && fresh) {
      setScript(fresh);
      play.edit(fresh);
    }
    if (editing?.resumes) play.send({ type: 'resume' });
    setEditing(null);
  };

  // ── 나가기 ─────────────────────────────────────────────────────────────────
  // 새 연습(R8)은 실행 화면으로 바뀌어 있어 replace 하면 상세가 하나 더 쌓인다 — 이미 있는 상세까지 내려간다.
  const exitToDetail = () => {
    play.discardIfUnstarted();
    router.dismissTo('/reading/detail');
  };
  // 버튼이 아닌 길(안드로이드 뒤로 가기·스와이프)로 [시작] 전에 내려가도 회차를 남기지 않는다.
  // SDK 58 에서 beforeRemove 가 빠졌다. removed 는 화면이 내려가고 effect 정리가 끝난 뒤에 오므로 해제를 다음 마이크로태스크로
  // 미룬다(expo-router 안내). 읽은 데까지 저장은 실행기의 정리가 한다.
  useEffect(() => {
    const unsubscribe = navigation.addListener('removed', play.discardIfUnstarted);
    return () => queueMicrotask(unsubscribe);
  }, [navigation, play]);

  // 「나가기」·뒤로 가기는 확인 없이 바로 저장하고 나간다(SOMA-821: 「리딩을 멈출까요?」 시트를 없앴다 — 읽은 데까지는 늘 저장되고,
  // [시작] 전이면 회차를 지운다). 막아 둔 뒤로 가기(usePreventRemove)가 풀린 다음 그림에서 넘어간다.
  const [exiting, setExiting] = useState(false);
  const leaveReading = () => {
    if (play.leave()) setExiting(true);
  };
  useEffect(() => {
    if (exiting) exitToDetail();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [exiting]);
  const preparing = !state.started && setup.kind === 'preparing';
  // 목소리를 내려받는(준비하는) 중에 뒤로 가면 안드로이드는 리딩 탭 첫 화면으로 간다(10-27 정함). 내려받기는 화면을 떠나도 이어진다.
  // iOS 는 막지 않고 아래 화면으로 내려간다 — 막으면 밀어서 나가기가 움직이다 취소된 뒤 다시 이동해 부자연스럽다(SOMA-966).
  useWaitExit(preparing && Platform.OS !== 'ios', '/practice?mode=reading');
  // 안드로이드 뒤로 가기도 확인 없이 같은 「저장하고 나가기」로 간다. 나가는 중(exiting)에는 풀어 준다. iOS 는 실행기의 정리가 저장한다.
  usePreventRemove(Platform.OS !== 'ios' && state.started && !state.closed && !state.ended && !exiting, leaveReading);

  // ── 대사 자리 재기와 따라 내리기 ───────────────────────────────────────────────
  const scrollRef = useRef<ScrollViewInstance | null>(null);
  const longScrollRef = useRef<ScrollViewInstance>(null);
  const monoItemY = useRef<Record<number, number>>({});
  const monoCardY = useRef(0);
  /** 독백 따라 내리기가 마지막으로 보낸 위치 — 같은 자리로 거듭 내리지 않는다(SOMA-934). */
  const monoScrolledTo = useRef<number | null>(null);
  // 대화 카드 위치 — 받아쓰기(인식 결과)가 늘어나 내용이 길어져도 맨 아래로 끌지 않고 지금 대사 카드 위쪽에 맞춘다(SOMA-913).
  const dialogueCardY = useRef(0);
  // 긴 대사(SOMA-1298) — 대사 영역(스크롤 칸)·카드 머리·대사를 통째로 펼쳤을 때의 높이를 잰다. 글자 수가 아니라 이 높이로
  // 「긴 대사」를 가르므로 글자 크기 설정·좁은 화면에서도 같은 규칙이다.
  const [areaH, setAreaH] = useState(0);
  const [headH, setHeadH] = useState(0);
  const [lineBodyH, setLineBodyH] = useState(0);
  const [monoBodyH, setMonoBodyH] = useState(0);
  const monoLong = monologue && isLongLine(monoBodyH + headH + CARD_CHROME, areaH);
  // 차례를 (다시) 열면 긴 대사를 그 문장의 처음부터 보인다(SOMA-1411).
  useEffect(() => {
    if (!monologue) longScrollRef.current?.scrollTo({ y: 0, animated: false });
  }, [monologue, state.turn]);

  // 새 말풍선(10줄 묶음)이 생기면 그 카드가 자리를 잡은 뒤에야 문장 위치를 안다 — 자리를 잡을 때 다시 따라 내린다(SOMA-934).
  // 스크롤 규칙은 하나다 — 읽는 문장을 늘 같은 높이(위에서 MONO_FOLLOW_TOP)에 둔다. 말풍선이 새로 생기면 그 카드·문장이 자리를 잡은
  // 뒤에야 위치를 알므로, 자리를 잡을 때(카드·문장 onLayout)와 읽는 문장이 바뀔 때 같은 계산으로 맞춘다(SOMA-934).
  const followMonoLine = () => {
    // 긴 말풍선(SOMA-1298)은 카드 높이가 묶여 있고 읽는 문장을 카드 안에서 옮긴다 — 카드 머리를 맨 위에 둔다.
    if (monoLong) {
      const top = Math.max(0, monoCardY.current - 12);
      if (monoScrolledTo.current !== null && Math.abs(monoScrolledTo.current - top) < 2) return;
      monoScrolledTo.current = top;
      scrollRef.current?.scrollTo({ y: top, animated: true });
      return;
    }
    const y = monoItemY.current[play.state().run.index];
    if (y === undefined) return;
    const target = Math.max(0, monoCardY.current + y - MONO_FOLLOW_TOP);
    if (monoScrolledTo.current !== null && Math.abs(monoScrolledTo.current - target) < 2) return;
    monoScrolledTo.current = target;
    scrollRef.current?.scrollTo({ y: target, animated: true });
  };
  const onMonoCardLayout = (e: LayoutChangeEvent) => {
    monoCardY.current = e.nativeEvent.layout.y;
    followMonoLine();
  };

  // 독백은 읽는 문장이 보이게 따라 내린다.
  useEffect(() => {
    if (monologue) followMonoLine();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [monologue, run.index]);

  // 「내 대사 AI로」를 켜고 끌 때 대사 카드가 짧게(200ms) 바뀐다(SOMA-1249). 동작 줄이기를 켰으면 바로 바뀐다.
  const aiMineOn = !!run.aiMine;
  const reduceMotion = useReducedMotion();
  const cardSwap = useSharedValue(1);
  const aiMineSeen = useRef(aiMineOn);
  useEffect(() => {
    if (aiMineSeen.current === aiMineOn) return;
    aiMineSeen.current = aiMineOn;
    if (reduceMotion) {
      cardSwap.value = 1;
      return;
    }
    cardSwap.value = 0.4;
    cardSwap.value = withTiming(1, { duration: 200 });
  }, [aiMineOn, reduceMotion, cardSwap]);
  const cardSwapStyle = useAnimatedStyle(() => ({ opacity: cardSwap.value }));

  /**
   * 일시정지·이어서로 아래 버튼 줄이 바뀐 직후 잠깐 누름을 받지 않는다(11/1 폰 확인). 일시정지를 두 번 빠르게 누르면 같은 자리에
   * 새로 생긴 「그만하기」가 눌려 확인 없이 리딩이 끝났다. 끝 화면 버튼의 잠금(DONE_LOCK_MS)과 같은 방식이다.
   */
  const [controlsLocked, setControlsLocked] = useState(false);
  // 버튼 줄이 바뀐 순간(일시정지 ↔ 이어서)부터 잠깐 잠근다. 첫 그림(멈춘 채 들어온 이어 하기)은 잠그지 않는다.
  const pausedNow = run.status === 'paused';
  const pausedSeen = useRef<boolean | null>(null);
  useEffect(() => {
    if (pausedSeen.current === null || pausedSeen.current === pausedNow) {
      pausedSeen.current = pausedNow;
      return;
    }
    pausedSeen.current = pausedNow;
    setControlsLocked(true);
    const timer = setTimeout(() => setControlsLocked(false), CONTROLS_SWAP_LOCK_MS);
    return () => clearTimeout(timer);
  }, [pausedNow]);

  // ── 화면 ────────────────────────────────────────────────────────────────────
  if (state.closed) {
    return <ReadingStatus title={t('reading.errorSessionClosed')} onBack={exitToDetail} primary={{ label: t('reading.toDetail'), onPress: exitToDetail }} />;
  }

  if (!state.started) {
    if (setup.kind === 'need_mic') {
      return (
        <ReadingStatus
          title={t('reading.micNeededTitle')}
          body={t('reading.micNeededBody')}
          onBack={exitToDetail}
          primary={{ label: t('reading.micOpenSettings'), onPress: () => void Linking.openSettings() }}
          secondary={{ label: t('reading.exitLeave'), onPress: exitToDetail }}
        />
      );
    }

    if (setup.kind === 'preparing') {
      const { progress } = setup;
      // pen R9.5·R9.6 — 가운데 액티와 큰 제목, 그 아래 진행 막대와 파란 진행 글. 내려받는 중이면 아래에 「처음 한 번만 받아요」 상자.
      const download = progress?.phase === 'download' ? progress : null;
      // 모델을 올리는 중·첫 대사를 만드는 중이면 끝난 단계를 퍼센트로 보인다(SOMA-631). 그 앞은 셀 것이 없어 제목만.
      const percent = download ? download.percent : loadPercent(progress);
      const title = download ? t('reading.voiceDownloadTitle') : percent !== null ? t('reading.voiceLoadTitle') : t('reading.voicePreparing');
      return (
        <View style={[styles.root, styles.prepRoot, { paddingTop: insets.top, paddingBottom: insets.bottom + 24 }]}>
          <View style={styles.prepBody}>
            <Image source={MASCOT_IMG[prepPose]} style={styles.prepMascot} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
            <Text style={styles.prepTitle}>{title}</Text>
            {percent !== null && (
              <>
                <View style={styles.downloadTrack} accessibilityRole="progressbar" accessibilityValue={{ min: 0, max: 100, now: percent }}>
                  <View style={[styles.downloadFill, { width: `${percent}%` }]} />
                </View>
                <Text style={styles.prepProgress}>{download ? `${percent}% · ${formatDownloadProgress(download, t)}` : `${percent}%`}</Text>
              </>
            )}
          </View>
          {/* 광고 칸(SOMA-876) — 연습 중 칸, 아래쪽 묶음 바로 위. */}
          <AdSlot slot="voice_prepare_wait" style={{ marginBottom: download ? 24 : 0 }} />
          {download && (
            <InfoBanner title={t('reading.voiceDownloadNoteTitle')} body={t('reading.voiceDownloadNoteBody')} />
          )}
          {dialog}
        </View>
      );
    }

    if (setup.kind === 'voice_failed') {
      const { failure, voice } = setup;
      // pen 「상대역 목소리를 못 만들었어요」 — [다시 시도] 또는 기기 목소리(없으면 글로 보기)로 그대로 시작한다.
      return (
        <View style={styles.root}>
          <ReadingStatus
            title={t('reading.voiceFailTitle')}
            body={t('reading.voiceFailBody')}
            note={
              failure.kind === 'storage'
                ? t('reading.voiceFailStorage', { size: formatMegabytes(failure.neededBytes ?? modelDownloadBytes(activeVariant())) })
                : failure.kind === 'network'
                  ? t('reading.voiceFailNetwork')
                  : undefined
            }
            onBack={exitToDetail}
            primary={{ label: t('reading.voiceRetry'), onPress: () => void prepare() }}
            secondary={{
              label: t('reading.voiceUseDevice'),
              onPress: () => play.start(voice),
            }}
          />
          {dialog}
        </View>
      );
    }

    if (setup.kind === 'voice_unsupported') {
      return (
        <ReadingStatus
          title={t('reading.voiceUnsupportedTitle')}
          body={t('reading.voiceUnsupportedBody')}
          onBack={exitToDetail}
          primary={{
            label: t('reading.continueAnyway'),
            onPress: () => {
              void markAppVoiceNoticed();
              play.start(setup.voice);
            },
          }}
        />
      );
    }
  }

  if (state.ended) {
    return (
      <ReadingDone
        run={run}
        session={session}
        script={script}
        myNames={myNames}
        maskMode={maskMode}
        monologue={monologue}
        listenAll={listenAll}
        handsFree={handsFree}
        compares={state.stt}
        monoResult={state.monoResult}
        different={state.different}
        completed={state.ended.counted}
        stoppedEarly={state.ended.early}
        first={coach.first || firstReading}
        firstStopped={firstReading && firstStopped}
        showFullScreenAd={showFullScreenAd}
      />
    );
  }

  // 읽는 중
  const line = run.lines[run.index];
  const isDialogue = !!line && line.type === 'dialogue';
  const myTurn = run.status === 'mine' || (run.status === 'paused' && run.resumeTo === 'mine');
  const paused = run.status === 'paused';
  const mineOf = (l: ScriptLine) => l.type === 'dialogue' && run.myRoles.includes(l.role);
  /** 내 배역 줄을 「내 대사 AI로」로 앱이 읽는 중(SOMA-1249). */
  const aiReading = aiReadsCurrent(run);
  // 전체 듣기·독백·상대 대사가 없는 회차에는 두지 않는다(상대역 목소리를 준비하지 않는다).
  const aiMineAvailable = !listenAll && !monologue && hasPartnerLines(run);
  const hiddenOf = (l: ScriptLine) => isHidden({ maskMode, line: l, isMine: mineOf(l) });
  // 내 차례를 끝냈으면 가린 내 대사도 원문으로 펼친다(SOMA-785). 말하기 전에는 가린 그대로다.
  const revealed = myTurn && turnDone;
  const currentText = line ? shownText(line.text, hiddenOf(line) && !revealed, aid) : null;
  const labelOf = (role: string) => roleLabel(script.characters, role, t('reading.together'));
  const masking = maskMode !== 'none';

  const chip = turnChip({
    hold,
    paused,
    interrupted: state.interrupted,
    myTurn,
    textOnly: (state.lineEngine ?? state.engine) === 'text_only',
    turnDone,
    turnNote: state.note,
    listening: state.listening,
    handsFree,
  });

  const coachElement = coach.mark ? (
    <ReadingCoachMark
      label={t('reading.coachLabel')}
      text={t(COACH_TEXT[coach.mark])}
      onClose={() => coach.mark && coach.finish(coach.mark)}
    />
  ) : null;

  const hint = paused ? t(state.interrupted ? 'reading.interruptedBody' : handsFree || listenAll ? 'reading.pausedBodyListen' : 'reading.pausedBody') : myTurn && state.note === 'silence' ? t('reading.silenceHint') : myTurn && state.note === 'limit' ? t('reading.limitHint') : null;

  /** 지금 줄 자리에 띄운 지문(SOMA-937) — 있으면 상대 읽기도 마이크도 열지 않는다. */
  const beatLines = beatLinesOf(state);
  const beatOn = beatLines.length > 0;
  // 첫 대사 앞 지문(구간 밖, 무대·인물 소개) — 시작 멈춤 동안은 카드에 있고, 그 밖에는 기록 맨 위에 둔다(SOMA-937).
  const leadLines = monologue ? [] : directionsBefore(run.lines, run.startIndex).filter((i) => !beatLines.includes(i));
  // 지금 차례의 나머지 줄 — 묶인 대사는 한 카드에 줄마다 이어 보인다. 「첫 단어」는 첫 줄에만, 「원문 보기」는 묶음 전체에 적용된다.
  const span = turnSpan(run);
  const restLines = isDialogue && !monologue ? run.lines.slice(span.start + 1, span.end + 1) : [];
  // 긴 대사(SOMA-1298, pen soma-121/1045 B안) — 대사를 통째로 펼친 카드가 대사 영역의 60%를 넘으면 카드 높이를 묶고 지금 읽는
  // 문장만 크게 보인다. 묶인 줄들의 문장을 이어 한 창에 두고, 「첫 단어」는 첫 문장에만, 「원문 보기」는 전부에 적용된다.
  const lineLong = isDialogue && !monologue && !beatOn && isLongLine(lineBodyH + headH + CARD_CHROME, areaH);
  const longItems: WindowItem[] = lineLong
    ? run.lines.slice(span.start, span.end + 1).flatMap((l, k) => {
        const hidden = hiddenOf(l) && !revealed;
        return splitSentences(l.text).map((text, j) => {
          const first = k === 0 && j === 0;
          const shown = shownText(text, hidden, first ? aid : aid === 'original' ? 'original' : 'none');
          return { key: `${run.lineIds[span.start + k]}-${j}`, kind: 'line' as const, text, shown, partial: first && hidden && aid === 'first_word' && shown !== null };
        });
      })
    : [];
  const longNow = Math.min(state.sentence, Math.max(0, longItems.length - 1));
  const nextLongSentence = () => play.send({ type: 'sentence', at: nextSentence(longNow, longItems.length) });
  const onHeadLayout = (e: LayoutChangeEvent) => setHeadH(Math.round(e.nativeEvent.layout.height));
  // 지금 차례 대사를 통째로 — 짧은 대사는 이것을 그대로 보이고, 긴 대사 판정은 이것의 높이로 한다.
  const lineBody = !line ? null : (
    <>
      {currentText === null ? (
        <HiddenBars text={line.text} tone="current" />
      ) : aid === 'first_word' && hiddenOf(line) && !revealed ? (
        <FirstWord shown={currentText} text={line.text} style={styles.lineText} />
      ) : (
        <Text style={styles.lineText}>{currentText}</Text>
      )}
      {restLines.map((l, k) => {
        const shown = shownText(l.text, hiddenOf(l) && !revealed, aid === 'original' ? 'original' : 'none');
        const key = run.lineIds[span.start + 1 + k];
        return shown === null ? <HiddenBars key={key} text={l.text} tone="current" /> : <Text key={key} style={styles.lineText}>{shown}</Text>;
      })}
    </>
  );
  const monoIndexes = monologue ? sentenceIndexes(run, run.startIndex) : [];
  const monoChunks = monologue ? monologueChunks(run.lines, run.startIndex, run.endIndex, run.chunkLines) : [];
  // 독백은 뒤에 말풍선이 남았으면 아래 주 버튼이 「다음 대사」, 마지막 말풍선에서만 「끝내기」다(SOMA-934).
  const monoNext = monologue && nextMonoChunk(run) !== null;
  // 긴 독백 말풍선(SOMA-1298)의 창 — 읽는 문장은 run.index 다(받아쓴 말로 play-state 가 옮긴다). 시작 전이면 첫 대사.
  const monoWindowItems = (c: { start: number; end: number }): WindowItem[] =>
    run.lines.slice(c.start, c.end + 1).map((l, k) => {
      const i = c.start + k;
      if (l.type !== 'dialogue') return { key: run.lineIds[i], kind: 'direction', text: l.type === 'direction' ? directionLabel(l.text) : l.text, shown: null };
      const hidden = hiddenOf(l) && i >= run.index && !(i === run.index && aid === 'original');
      return { key: run.lineIds[i], kind: 'line', text: l.text, shown: hidden ? null : l.text };
    });
  const monoWindowAt = (c: { start: number; end: number }) => {
    const at = run.index - c.start;
    if (at >= 0 && at <= c.end - c.start) return at;
    return Math.max(0, run.lines.slice(c.start, c.end + 1).findIndex((l) => l.type === 'dialogue'));
  };
  /** 긴 말풍선을 누르면 같은 말풍선의 다음 문장으로 — 받아쓰기가 없거나 말과 어긋날 때 손으로 옮긴다. 녹음은 끊지 않는다. */
  const nextMonoSentence = (end: number) => {
    const index = run.lines.findIndex((l, i) => i > run.index && i <= end && l.type === 'dialogue');
    if (index >= 0) play.send({ type: 'read_from', index });
  };
  const progress = progressOf(run);
  const counterLabel = (time: string) =>
    monologue
      ? t('reading.monologueProgress', { n: Math.max(0, monoIndexes.indexOf(run.index)) + 1, total: monoIndexes.length, time })
      : `${progress.done} / ${progress.total} · ${time}`;

  return (
    <View style={[styles.root, { paddingTop: insets.top }]}>
      <View style={styles.topBar}>
        <Pressable style={styles.exitBtn} onPress={leaveReading} hitSlop={8}>
          <Feather name="x" size={20} color={palette.textSub} />
          <Text style={styles.exitText}>{t('reading.exitLeave')}</Text>
        </Pressable>
        {notice?.kind === 'dropped' ? <Text style={styles.droppedText}>{t('reading.recordingDropped', { count: notice.count })}</Text> : <View />}
        <View style={styles.topRight}>
          <Elapsed state={state} label={counterLabel} />
          {firstReading && hold !== 'tip' && (
            // 첫 리딩은 대본 전체를 읽는다 — 긴 대본도 언제든 여기서 끝내고 첫 리딩 끝 화면으로 간다(10/29).
            <Pressable onPress={firstStop} hitSlop={8} accessibilityRole="button" ph-label="reading_first_stop">
              <Text style={styles.firstStopText}>{t('reading.firstStop')}</Text>
            </Pressable>
          )}
        </View>
      </View>
      <View style={styles.progressTrack}>
        <View style={[styles.progressFill, { width: `${Math.round((progress.done / Math.max(1, progress.total)) * 100)}%` }]} />
      </View>
      {proVoiceHint && (
        <Pressable style={styles.proHint} onPress={() => router.push({ pathname: '/pro', params: { from: 'reading_voice' } })} accessibilityRole="button" accessibilityLabel={t('reading.proVoiceHint')}>
          <Text style={styles.proHintText}>{t('reading.proVoiceHint')}</Text>
        </Pressable>
      )}
      {/* 둘째 줄 — Pro 화면 대신 바로 친구 초대 공유(SOMA-1270). */}
      {proVoiceHint && <InviteLine spot="reading_voice" />}

      <ScrollView
        ref={scrollRef}
        style={styles.flow}
        contentContainerStyle={styles.flowContent}
        onContentSizeChange={() => !monologue && scrollRef.current?.scrollTo({ y: Math.max(0, dialogueCardY.current - 12), animated: true })}
        // 멈추면 아래에 안내 한 줄이 생겨 목록 칸이 낮아진다 — 자리를 다시 맞추지 않으면 「방금 말한 것」 칸 아래가 안내 글에 가려졌다(11/3 폰 QA).
        onLayout={(e) => {
          setAreaH(Math.round(e.nativeEvent.layout.height));
          if (!monologue) scrollRef.current?.scrollTo({ y: Math.max(0, dialogueCardY.current - 12), animated: false });
        }}
        testID="reading-flow">
        {leadLines.map((i) => <DirectionText key={run.lineIds[i]} line={run.lines[i]} />)}
        {/* 독백은 문장 목록이 지금 카드 안에 다 있어 위로 쌓지 않는다(pen c1MiZ). */}
        {!monologue && (
          <PastLines
            run={run}
            upTo={beatOn ? beatLines[0] : run.index}
            characters={script.characters}
            masking={masking}
            compares={state.stt}
            onJump={jumpBack}
          />
        )}

        {coach.mark !== 'next' && coachElement}

        {monologue &&
          // 독백 — 문장 목록을 보이고 읽는 문장만 진하게(pen c1MiZ). 상대역 목소리는 없고 녹음은 끝낼 때까지 이어진다.
          // 대사 10줄씩 말풍선으로 끊어 지금 읽는 말풍선까지만 그린다 — 다 읽으면 다음 말풍선이 아래에 생기고, 지나간 건 흐리게 남는다(SOMA-934).
          monoChunks.filter((c) => c.start <= Math.max(run.index, run.startIndex)).map((c, ci, shown) => {
            const current = ci === shown.length - 1;
            return (
              <View
                key={run.lineIds[c.start]}
                testID={current ? 'reading-mono-card' : undefined}
                style={[styles.card, styles.cardMine, !current && styles.cardPast, current && monoLong && { height: longCardHeight(areaH) }]}
                onLayout={current ? onMonoCardLayout : undefined}>
                {current && (
                <View style={styles.cardHead} testID="reading-card-head" onLayout={onHeadLayout}>
                  <Text style={[styles.cardRole, styles.cardRoleMine]}>{t('reading.monologueRole', { role: myNames.join(', ') })}</Text>
                  <View style={styles.cardHeadRight}>
                    <View style={styles.chip}>
                      {hold === 'tip' || paused || !state.listening ? (
                        <Feather name={paused ? 'pause' : 'mic'} size={14} color={palette.blueDeep} />
                      ) : (
                        <ListeningBars />
                      )}
                      <Text style={[styles.chipText, styles.chipTextMine]}>
                        {hold === 'tip' ? t('reading.chipBeforeStart') : paused ? t('reading.pause') : state.listening ? t('reading.monologueRecording') : t('reading.chipMicOpening')}
                      </Text>
                    </View>
                    {hold !== 'tip' && (
                      <Pressable onPress={openLineEdit} hitSlop={10} accessibilityRole="button" accessibilityLabel={t('reading.lineEditTitle')} ph-label="reading_play_line_edit">
                        <Feather name="edit-2" size={16} color={palette.blueDeep} />
                      </Pressable>
                    )}
                  </View>
                </View>
                )}
                {current && monoLong ? (
                  // 긴 말풍선(SOMA-1298) — 카드 높이를 묶고 읽는 문장 둘레만 보인다. 10줄 묶음·「다음 대사」는 그대로다.
                  <SentenceWindow
                    scrollRef={longScrollRef}
                    items={monoWindowItems(c)}
                    current={monoWindowAt(c)}
                    follows={state.stt}
                    fade={palette.blueSoft}
                    onNext={() => nextMonoSentence(c.end)}
                  />
                ) : (
                  run.lines.slice(c.start, c.end + 1).map((l, k) => {
                    const i = c.start + k;
                    if (l.type !== 'dialogue') return <DirectionText key={run.lineIds[i]} line={l} />;
                    const now = i === run.index;
                    return (
                      <View
                        key={run.lineIds[i]}
                        onLayout={(e) => {
                          monoItemY.current[i] = e.nativeEvent.layout.y;
                          if (current && now) followMonoLine();
                        }}>
                        {hiddenOf(l) && i >= run.index && !(now && aid === 'original') ? (
                          <HiddenBars text={l.text} tone={now ? 'current' : 'past'} />
                        ) : (
                          <Text style={now ? styles.monoNow : styles.monoOther}>{l.text}</Text>
                        )}
                      </View>
                    );
                  })
                )}
                {current && hiddenOf(line) && aid !== 'original' && hold !== 'tip' && (
                  <View style={styles.aidRow}>
                    <Pressable style={styles.aidPill} onPress={() => play.send({ type: 'aid', aid: 'original' })}>
                      <Feather name="eye" size={14} color={palette.blueDeep} />
                      <Text style={styles.aidText}>{t('reading.showOriginal')}</Text>
                    </Pressable>
                  </View>
                )}
                {current && (
                  // 긴 말풍선 판정용 — 말풍선 문장을 모두 큰 글자로 펼쳤을 때의 높이. 읽는 문장이 옮겨도 판정이 흔들리지 않는다.
                  <MeasureBox testID="reading-mono-measure" onHeight={setMonoBodyH}>
                    {run.lines.slice(c.start, c.end + 1).map((l, k) => {
                      const i = c.start + k;
                      if (l.type !== 'dialogue') return <DirectionText key={run.lineIds[i]} line={l} />;
                      return hiddenOf(l) && i >= run.index ? <HiddenBars key={run.lineIds[i]} text={l.text} tone="past" /> : <Text key={run.lineIds[i]} style={styles.monoNow}>{l.text}</Text>;
                    })}
                  </MeasureBox>
                )}
              </View>
            );
          })}

        {beatOn && (
          // 지문 멈춤 카드(SOMA-937) — 읽을 줄이 아니라 상황이라 회색 카드에 지문 글을 그대로 보인다. [다음]으로 바로 넘어간다.
          <View style={[styles.card, styles.cardOther]} accessibilityLiveRegion="polite">
            <View style={styles.cardHead}>
              <Text style={styles.cardRole}>{t('reading.directionCard')}</Text>
            </View>
            {beatLines.map((i) => {
              const l = run.lines[i];
              return (
                <Text key={run.lineIds[i]} style={l.type === 'scene' ? styles.beatScene : styles.beatText}>
                  {l.text}
                </Text>
              );
            })}
          </View>
        )}

        {isDialogue && !monologue && !beatOn && (
          <Animated.View
            testID="reading-line-card"
            style={[styles.card, myTurn ? styles.cardMine : aiReading ? styles.cardAiMine : styles.cardOther, lineLong && { height: longCardHeight(areaH) }, cardSwapStyle]}
            onLayout={(e) => (dialogueCardY.current = e.nativeEvent.layout.y)}>
            <View style={styles.cardHead} testID="reading-card-head" onLayout={onHeadLayout}>
              <Text style={[styles.cardRole, myTurn && styles.cardRoleMine]}>
                {labelOf((line as DialogueLine).role)}
                {myTurn ? ` · ${t('reading.myTurn')}` : aiReading ? ` · ${t('reading.aiMineReading')}` : ''}
              </Text>
              <View style={styles.cardHeadRight}>
                <View style={styles.chip}>
                  {chip.icon === 'bars' ? <ListeningBars /> : <Feather name={chip.icon} size={14} color={myTurn ? palette.blueDeep : palette.textMeta} />}
                  <Text style={[styles.chipText, myTurn && styles.chipTextMine]}>{chip.label}</Text>
                </View>
                {hold !== 'tip' && (
                  <Pressable onPress={openLineEdit} hitSlop={10} accessibilityRole="button" accessibilityLabel={t('reading.lineEditTitle')} ph-label="reading_play_line_edit">
                    <Feather name="edit-2" size={16} color={myTurn ? palette.blueDeep : palette.textMeta} />
                  </Pressable>
                )}
              </View>
            </View>
            {lineLong ? (
              <SentenceWindow
                scrollRef={longScrollRef}
                items={longItems}
                current={longNow}
                follows={myTurn && state.stt}
                fade={myTurn ? palette.blueSoft : palette.bgSoft}
                onNext={nextLongSentence}
              />
            ) : (
              lineBody
            )}
            {myTurn && hiddenOf(line) && !revealed && aid !== 'original' && (
              <View style={styles.aidRow}>
                {aid === 'none' && (
                  <Pressable style={styles.aidPill} onPress={() => play.send({ type: 'aid', aid: 'first_word' })}>
                    <Feather name="type" size={14} color={palette.blueDeep} />
                    <Text style={styles.aidText}>{t('reading.firstWord')}</Text>
                  </Pressable>
                )}
                <Pressable style={styles.aidPill} onPress={() => play.send({ type: 'aid', aid: 'original' })}>
                  <Feather name="eye" size={14} color={palette.blueDeep} />
                  <Text style={styles.aidText}>{t('reading.showOriginal')}</Text>
                </Pressable>
              </View>
            )}
            {/* 긴 대사 판정용 — 대사를 통째로 펼쳤을 때의 높이(SOMA-1298). */}
            <MeasureBox testID="reading-line-measure" onHeight={setLineBodyH}>
              {lineBody}
            </MeasureBox>
          </Animated.View>
        )}

        {!monologue && isDialogue && myTurn && !beatOn && !handsFree && state.stt && (
          <SaidBox play={play} />
        )}
      </ScrollView>

      {/* 독백은 받아쓴 글이 끝까지 쌓여 스크롤 끝에 두면 길어지다 버튼 줄에 잘렸다 — 버튼 줄 바로 위에 고정하고 최근 두 줄만 보인다(SOMA-934). */}
      {monologue && isDialogue && myTurn && state.stt && (
        <SaidBox play={play} pinned />
      )}

      {!!hint && <Text style={styles.hint}>{hint}</Text>}
      {coach.mark === 'next' && <View style={styles.coachAboveControls}>{coachElement}</View>}

      {/* 시작 전에는 아래 버튼 줄을 숨기되 자리는 남긴다 — 빼 버리면 대사 카드가 폰 아래 버튼 줄 밑으로 내려가 잘렸다(10/26). */}
      <>
      {aiMineAvailable && hold !== 'tip' && (
        <View style={styles.aiMineRow}>
          <Chip
            size="sm"
            role="checkbox"
            label={t('reading.aiMine')}
            selected={!!run.aiMine}
            onPress={play.toggleAiMine}
            phLabel="reading_play_ai_mine"
          />
        </View>
      )}
      {hold === 'mask_sheet' && (
        // 대사 보기 고르기 — 시트 대신 컨트롤 바로 위에 세 칸으로 펼친다. 고르면 접히고, 펼친 동안은 자동 넘김이 멈춰 있다.
        <View style={styles.maskRow} accessibilityRole="radiogroup">
          {masks().map((m) => {
            const on = maskMode === m.key;
            return (
              <Pressable key={m.key} style={[styles.maskOpt, on && styles.maskOptOn]} onPress={() => changeMask(m.key)} accessibilityRole="radio" accessibilityState={{ checked: on }} ph-label="reading_play_mask_pick">
                <Text style={[styles.maskOptText, on && styles.maskOptTextOn]} numberOfLines={2}>{m.label}</Text>
              </Pressable>
            );
          })}
        </View>
      )}
      <View
        style={[styles.controls, { paddingBottom: insets.bottom + 12 }, hold === 'tip' && styles.controlsHidden]}
        pointerEvents={hold === 'tip' || controlsLocked ? 'none' : 'auto'}
        accessibilityElementsHidden={hold === 'tip'}
        importantForAccessibility={hold === 'tip' ? 'no-hide-descendants' : 'auto'}>
        <Pressable style={[styles.eyeBtn, masking && styles.eyeBtnOn]} onPress={() => play.send({ type: hold ? 'release' : 'open_sheet' })} hitSlop={4} accessibilityRole="button" accessibilityLabel={t('reading.maskSheetTitle')} ph-label="reading_play_mask">
          <Feather name={masking ? 'eye-off' : 'eye'} size={20} color={masking ? palette.blueDeep : palette.textSub} />
          {masking && <View style={styles.eyeDot} />}
        </Pressable>
        {paused ? (
          <>
            {/* 일시정지를 누른 자리에는 「이어서」가 온다 — 「그만하기」가 그 자리에 오면 잘못 눌러 끝내기 쉬웠다(SOMA-1119). */}
            <Button key="resume" style={styles.ctrl} onPress={() => play.send({ type: 'resume' })} label={t('reading.resume')} icon={<Feather name="play" size={16} color={palette.onAccent} />} />
            <Button
              key="stop"
              variant="secondary"
              style={styles.ctrl}
              onPress={() => play.send({ type: 'stop' })}
              label={t('reading.stopHere')}
              icon={<Feather name="square" size={16} color={palette.textSub} />}
              phLabel="reading_play_stop"
            />
          </>
        ) : (
          <>
            {/* 독백에는 [이전]이 없다 — 한 호흡으로 끝까지 읽고 끝난 뒤 문장부터 다시 한다. */}
            {!monologue && (
              <Pressable
                key="prev"
                style={[styles.eyeBtn, !canGoBack(run) && styles.backBtnOff]}
                onPress={() => play.send({ type: 'back' })}
                disabled={!canGoBack(run)}
                hitSlop={4}
                accessibilityRole="button"
                accessibilityLabel={t('reading.prev')}
                ph-label="reading_play_prev">
                <Feather name="skip-back" size={20} color={palette.textSub} />
              </Pressable>
            )}
            <Button variant="secondary" style={styles.ctrl} onPress={doPause} label={t('reading.pause')} icon={<Feather name="pause" size={16} color={palette.textSub} />} />
            <Button
              style={styles.ctrl}
              label={t(monoNext ? 'reading.monologueNextChunk' : monologue ? 'reading.monologueFinish' : 'reading.next')}
              iconAfter={<Feather name="arrow-right" size={16} color={palette.onAccent} />}
              // 내 차례를 닫는 동안(받아쓰기 마무리·마이크 정지, 최대 3초)은 눌린 것을 보이고 다시 누름을 받지 않는다(11/27 검토).
              loading={!monologue && myTurn && state.slow}
              loadingLabel={t('reading.nextClosing')}
              onPress={() => play.send({ type: 'next' })}
            />
          </>
        )}
      </View>
      </>
      {hold === 'tip' && (
        // 리딩 시작 전 — 자동 넘김 안내와 [시작]을 아래 조작 자리에 둔다(SOMA-839). 예전엔 화면을 어둡게 덮는 가운데 팝업이었는데
        // UX 가이드 「가운데 팝업은 되돌릴 수 없는 일에만」에 어긋나 화면 안 안내로 바꿨다(10/28). 대본 첫 줄이 가려지지 않는다.
        <View style={[styles.startDock, { paddingBottom: insets.bottom + 12 }]}>
          <View style={styles.startRow}>
            <Image source={MASCOT_IMG.reading} style={MASCOT_SIZE.bubble} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
            <View style={styles.startText}>
              <Text style={styles.startTitle} accessibilityRole="header">{t('reading.startTitle')}</Text>
              <Text style={styles.startHint}>{t(monologue ? 'reading.monologueStartHint' : 'reading.startHint')}</Text>
            </View>
          </View>
          <PrimaryButton label={t('reading.start')} onPress={closeTip} style={styles.startButton} />
        </View>
      )}

      {/* 토스트는 화면 아래 한 곳 — 아래 버튼 줄(위 12 · 높이 48 · 아래 안전영역+12) 위 12. */}
      {notice?.kind === 'cloud_fallback' && <Toast icon="info" message={t('reading.cloudFallbackToast')} bottom={insets.bottom + 84} />}
      {notice?.kind === 'jump' && <Toast icon="info" message={t('reading.jumpToast', { text: notice.text })} bottom={insets.bottom + 84} />}

      <LineEditSheet
        scriptId={script.id}
        lineId={editing?.lineId ?? null}
        original={editing?.draft ?? null}
        characters={script.characters}
        choices={editing?.choices}
        loadLine={(id) => editing?.drafts?.[id] ?? null}
        onClose={closeLineEdit}
      />
      {dialog}
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  downloadTrack: { alignSelf: 'stretch', height: 8, borderRadius: radius.full, backgroundColor: palette.bgSoft, overflow: 'hidden', marginTop: 8 },
  downloadFill: { height: 8, borderRadius: radius.full, backgroundColor: palette.blue },
  prepRoot: { paddingHorizontal: 24 },
  prepBody: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 12 },
  prepMascot: { width: 84, height: 94, marginBottom: 8 },
  prepTitle: { ...type.title1, color: palette.text, textAlign: 'center' },
  prepProgress: { ...type.body2Bold, color: palette.blueDeep, textAlign: 'center' },

  // 독백도 긴 대사와 같은 규칙 — 읽는 문장 title2(20/28 굵게), 나머지 body2(SOMA-1298).
  monoNow: { ...type.title2, color: palette.text, marginTop: 6 },
  monoOther: { ...type.body2, color: palette.textMeta, marginTop: 6 },
  // 완료 화면은 가운데 정렬이라, 평가 상자는 다른 카드처럼 폭을 채운다.
  aiMineRow: { flexDirection: 'row', justifyContent: 'flex-end', paddingHorizontal: 16, paddingTop: 6 },
  maskRow: { flexDirection: 'row', gap: 8, paddingHorizontal: 16, paddingTop: 10, paddingBottom: 12, backgroundColor: palette.bg },
  maskOpt: { flex: 1, alignItems: 'center', justifyContent: 'center', minHeight: 44, borderRadius: radius.md, borderWidth: 1, borderColor: palette.border, paddingHorizontal: 6, paddingVertical: 8, backgroundColor: palette.bg },
  maskOptOn: { borderColor: palette.blue, borderWidth: 1.5, backgroundColor: palette.blueSoft },
  maskOptText: { ...type.captionBold, textAlign: 'center', color: palette.textSub },
  maskOptTextOn: { color: palette.blueDeep },
  // 화면 흐름 안에 둔다(겹쳐 덮지 않는다) — 위 대사 칸이 이 안내 위로 올라가 첫 줄이 가려지지 않는다.
  startDock: { backgroundColor: palette.bg, paddingHorizontal: space.gutter, paddingTop: space[4], gap: space[2], borderTopWidth: StyleSheet.hairlineWidth, borderTopColor: palette.border },
  startRow: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  startText: { flex: 1, gap: space[1] },
  startTitle: { ...type.headline, color: palette.text },
  startHint: { ...type.body2, color: palette.textSub },
  startButton: { alignSelf: 'stretch', marginTop: space[2] },
  cardPast: { opacity: 0.55 },

  topBar: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: 16, paddingTop: 10, gap: 8 },
  exitBtn: { flexDirection: 'row', alignItems: 'center', gap: 3 },
  exitText: { ...type.body2Bold, color: palette.textSub },
  droppedText: { ...type.micro, color: palette.danger },
  counter: { ...type.micro, color: palette.textMeta },
  topRight: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  firstStopText: { ...type.body2Bold, color: palette.blueDeep },
  progressTrack: { height: 4, backgroundColor: palette.bgSoft, marginHorizontal: 16, borderRadius: 2, overflow: 'hidden', marginTop: 8 },
  progressFill: { height: 4, borderRadius: 2, backgroundColor: palette.blue },
  proHint: { marginHorizontal: space.gutter, marginTop: space[3], paddingVertical: space[2], alignItems: 'center' },
  proHintText: { ...type.body2Bold, color: palette.blueDeep },

  flow: { flex: 1 },
  flowContent: { flexGrow: 1, justifyContent: 'flex-end', paddingHorizontal: 20, paddingTop: 24, paddingBottom: 16, gap: 18 },
  beatText: { ...type.headline, color: palette.textSub },
  beatScene: { ...type.body2Bold, color: palette.textSub },
  card: { borderRadius: radius.lg, paddingVertical: 16, paddingHorizontal: 18, gap: 10, borderWidth: 1.5 },
  cardOther: { backgroundColor: palette.bgSoft, borderColor: palette.bgSoft },
  cardMine: { backgroundColor: palette.blueSoft, borderColor: palette.blue },
  /** 「내 대사 AI로」로 앱이 읽는 내 줄 — 상대 카드 바탕에 내 줄 테두리(SOMA-1249). */
  cardAiMine: { backgroundColor: palette.bgSoft, borderColor: palette.blue },
  cardHead: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 },
  cardRole: { ...type.captionBold, color: palette.text, flexShrink: 1 },
  cardRoleMine: { color: palette.blueDeep },
  cardHeadRight: { flexDirection: 'row', alignItems: 'center', gap: 14 },
  chip: { flexDirection: 'row', alignItems: 'center', gap: 5 },
  chipText: { ...type.micro, color: palette.textMeta },
  chipTextMine: { color: palette.blueDeep },
  saidBox: { backgroundColor: palette.bgSubtle, borderRadius: radius.md, padding: 12, gap: 4 },
  saidLabel: { ...type.micro, color: palette.textMeta },
  saidText: { ...type.body2, color: palette.text },
  lineText: { ...type.title2, color: palette.text },
  coachAboveControls: { paddingHorizontal: space[4], paddingBottom: space[2] },
  monoSaidBar: { marginHorizontal: space[4], marginBottom: space[2] },
  aidRow: { flexDirection: 'row', gap: 8, flexWrap: 'wrap' },
  aidPill: { flexDirection: 'row', alignItems: 'center', gap: 5, backgroundColor: palette.bg, borderRadius: radius.full, paddingHorizontal: 12, paddingVertical: 7 },
  aidText: { ...type.captionBold, color: palette.blueDeep },
  hint: { ...type.caption, color: palette.textMeta, textAlign: 'center', paddingHorizontal: 20, paddingTop: 8, paddingBottom: 10 },

  controls: { flexDirection: 'row', gap: space[2], paddingHorizontal: space.gutter, paddingTop: space[3], backgroundColor: palette.bg },
  // 시작 안내가 조작 자리를 대신하는 동안은 자리를 차지하지 않는다.
  controlsHidden: { display: 'none' },
  eyeBtn: { width: 48, height: 48, borderRadius: radius.lg, backgroundColor: palette.bgSoft, alignItems: 'center', justifyContent: 'center' },
  eyeBtnOn: { backgroundColor: palette.blueSoft },
  backBtnOff: { opacity: 0.4 },
  eyeDot: { position: 'absolute', top: 9, right: 9, width: 7, height: 7, borderRadius: 4, backgroundColor: palette.blue },
  ctrl: { flex: 1 },
});
