import { AdSlot } from '@/components/ad-slot';
import { clearReachedEnd, markReachedEnd } from '@/lib/reading/progress-display';
import Feather from '@expo/vector-icons/Feather';
import { useNavigation, useRouter } from 'expo-router';
import { Fragment, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { usePreventRemove } from 'expo-router/react-navigation';
import { AppState, Linking, Platform, Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent, type LayoutChangeEvent, type ScrollViewInstance } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useAppDialog } from '@/components/app-dialog';
import { DiffText } from '@/components/diff-text';
import { LineEditSheet } from '@/components/line-edit-sheet';
import { logEvent } from '@/lib/analytics';
import { hasMicPermission, micPermissionGranted, useReadingMic } from '@/hooks/use-reading-mic';
import { detectSttPolicy, useReadingStt } from '@/hooks/use-reading-stt';
import { deleteDeviceFile } from '@/lib/account-files';
import { hasSeenFirstReadingGuide, hideAutoAdvanceTip, isAutoAdvanceTipHidden, markFirstReadingGuideSeen } from '@/lib/reading/guide-flag';
import { Button, PrimaryButton, TextButton } from '@/components/ui/buttons';
import { DoneScreen } from '@/components/ui/done-screen';
import { InfoBanner } from '@/components/ui/info-banner';
import { ReadingCoachMark } from '@/components/ui/reading-coach-mark';
import { ReadingStatus } from '@/components/ui/reading-status';
import { Toast } from '@/components/ui/toast';
import { COACH_MARKS, coachMarkFor, readingCoachScene, wrapUpProgress, type CoachMark } from '@/lib/reading/redesign-748';
import { keepReadingInBackground } from '@/lib/reading/ios-audio-restore';
import { liveStateOf, sceneLabelAt, turnChip } from '@/lib/reading/live';
import { MIC_STOP_MAX_MS, settleWithin, STT_FINISH_MAX_MS } from '@/lib/reading/turn-close';
import { onReadingLiveEvent, startReadingLive, stopReadingLive, updateReadingLive } from '@/modules/reading-live';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { markSceneCoached } from '@/lib/practice/scene-takes';
import { currentFirstUseOwner } from '@/lib/practice/first-use-graduation';
import { Image } from 'expo-image';
import Animated, { useAnimatedStyle, useReducedMotion, useSharedValue, withTiming } from 'react-native-reanimated';
import { Chip } from '@/components/ui/chip';
import { useWaitExit } from '@/hooks/use-wait-exit';
import { currentNetworkType } from '@/lib/reading/network';
import { speakableText } from '@/lib/reading/tts/speakable';
import { guessLanguage, lineLanguage, speechLocaleFor, speechParts } from '@/lib/reading/line-language';
import type { LineDraft } from '@/lib/reading/line-edit';
import type { DialogueLine, ScriptLine } from '@/lib/reading/types';
import { closeProgressQueue, openProgressQueue, trackLeavingSave, type ProgressQueue } from '@/lib/reading/progress-queue';
import { RECORDING_MAX_MS, contentTypeFor, nextAttemptNo, transcriptFields } from '@/lib/reading/recording-plan';
import { enqueueLineRecording, onRecordingQueueChange, pendingRecordingUploads, retryRecordingUploads } from '@/lib/reading/recording-runner';
import { scriptErrorMessage } from '@/lib/reading/script-errors';
import { buildStartBody, roleLabel, turnRoles } from '@/lib/reading/session-plan';
import { fullAdvanceDelay, isWordless, saidEnough, spokenCoverage } from '@/lib/reading/line-coverage';
import { cueMyTurn } from '@/lib/reading/advance-cue';
import { tooSoonAfterLineChange } from '@/lib/reading/next-tap-guard';
import { logAdvance } from '@/lib/reading/advance-log';
import { diffWords } from '@/lib/reading/word-diff';
import { finishMonologueRun, isMonologue, livePosition, monologueChunks, monologueResults, sentenceIndexes } from '@/lib/reading/monologue';
import { isLongLine, liveSentence, longCardHeight, nextSentence, sentenceOverflows, splitSentences, turnSentences, windowStart } from '@/lib/reading/long-line';
import { lineGroups } from '@/lib/reading/line-groups';
import { BEAT_MIN_MS, beatMs, beatSpeechText, beatSpeechTimeoutMs, directionsBefore } from '@/lib/reading/direction-beat';
import { directionLabel, readDialogueCount, readMyDialogueCount, reportCompletion, type DifferentView } from '@/lib/reading/session-results';
import { readingRunCompleted, readingStopCounted, sessionHasRecognized } from '@/lib/practice/counted';
import { StreakCelebrationScreen } from '@/components/streak-celebration-screen';
import { buildRecentActivity } from '@/lib/practice-activity';
import { celebrationDots, readLastSeenStreak, readLastSeenStreakDay, writeLastSeenStreak, type CelebrationDot } from '@/lib/streak-celebration';
import { markFirstUseDone } from '@/lib/practice/first-use-graduation';
import { isFirstReadingSession, markReadingFinished } from '@/lib/reading/first-reading';
import {
  advance,
  aiReadsCurrent,
  applyLineEdit,
  back as backRun,
  canGoBack,
  createRun,
  discardOnExit,
  formatProgress,
  hiddenLineCount,
  isHidden,
  jumpTo,
  mmss,
  pause as pauseRun,
  progressOf,
  progressPayload,
  stoppedProgressPayload,
  recordSaid,
  resume as resumeRun,
  resumeRun as resumeAt,
  setAiMine,
  shownText,
  stopRun,
  tickElapsed,
  turnOf,
  turnSpan,
  type LineAid,
  type RunState,
} from '@/lib/reading/session-run';
import {
  deleteSession,
  fetchSession,
  getCurrent,
  getCurrentSession,
  saveProgress,
  setCurrentSession,
  setLastRunReview,
  startSession,
  updateCurrent,
  type MaskMode,
} from '@/lib/reading/store';
import type { SttPolicy } from '@/lib/reading/stt-policy';
import { activeVariant, missingModelBytes, modelDownloadBytes, removeDownloadedAssets } from '@/lib/reading/tts/assets';
import { formatDownloadProgress, loadPercent, type VoiceProgress } from '@/lib/reading/tts/download-progress';
import { playbackFailureFields, voiceErrorKind, type VoiceErrorKind } from '@/lib/reading/tts/voice-errors';
import { hasDeviceVoice, speakWithDevice, stopDeviceVoice } from '@/lib/reading/tts/device-voice';
import * as tts from '@/lib/reading/tts/engine';
import { aheadWindow } from '@/lib/reading/tts/ahead-window';
import { currentVad, type VadEvent } from '@/lib/reading/vad';
import { getAppConfig } from '@/lib/app-config';
import { formatMegabytes, modelDownloadPrompt } from '@/lib/reading/voice-policy';
import {
  choosePartnerVoice,
  markAppVoiceNoticed,
  markAppVoiceUnsupported,
  markModelLoadEnded,
  markModelLoadStarted,
  readAppVoiceSupport,
  type PartnerVoiceEngine,
} from '@/lib/reading/voice-capability';
import { CommunityPromptRows } from '@/components/community-prompt-rows';
import { InviteLine, InviteShareRow } from '@/components/invite-card';
import { ReadingAfterCard } from '@/components/reading-after-card';
import { ReadingNoScript } from '@/components/reading/no-script';
import { ReadingNextStep } from '@/components/reading/next-step';
import { coversWholeScript, pickNextStep } from '@/lib/reading/next-step';
import { translate as t } from '@/lib/i18n';
import { useAppRating } from '@/hooks/use-app-rating';
import { ReadingRating } from '@/components/reading-rating';
import { MASCOT as MASCOT_IMG, MASCOT_SIZE, type MascotPose } from '@/components/ui/mascot';
import { api } from '@/lib/api';
import { skipsFirstReadingGuide } from '@/lib/returning-account';
import { loadCloudVoiceEnabled, shouldUseCloudVoice } from '@/lib/reading/cloud-voice';
import { synthesizeCloudSpeech } from '@/lib/reading/cloud-voice-runtime';
import { exampleVoicesMatch, type ExampleAudio } from '@/lib/reading/example-audio';
import { exampleLineUri, loadExampleAudio, prefetchExampleLines } from '@/lib/reading/example-audio-runtime';
import { newRequestId } from '@/lib/request-id';
import { loadListenPrefs, pauseMsFor } from '@/lib/reading/listen-prefs';
import { readingPlaybackRate, setReadingPlaybackRate } from '@/lib/reading/tts/playback-rate';
import { useFullScreenAd } from '@/lib/full-screen-ad';

/**
 * 연습 실행(R9, reading.session). R8 시작·회차 상세 [이어서 연습]·완료의 [다시 연습]으로 들어온다.
 *
 * 화면은 「대본 흐름」 — 지나간 줄(지문 포함)이 위로 흐리게 쌓이고 지금 줄 카드가 맨 아래, 다음 대사는 보이지 않는다.
 * 상대 대사는 목소리(고품질 → 앱 모델 → 기기 기본 목소리 → 글로 보기, voice-capability)로 읽고 내 대사에서 멈춰
 * 기다린다. 내 차례는 1.8초 침묵이나 [다음]으로 넘어가고 늘 녹음된다. 말한 것은 전사해 진행 저장에 싣고, 서버가 원문과
 * 비교해 완료 저장 응답으로 돌려주면 완료 화면(R9.23)이 「원문과 다르게 말한 대사」로 그린다. 대사 보기 시트가 떠 있는
 * 동안은 자동 넘김만 멈춘다(녹음·상대 읽기는 계속). 진행 위치는 줄이 바뀔 때·일시정지·나가기·완료 때 서버에 남고(progress-queue),
 * 재개는 그 줄을 처음부터 다시 한다. 다른 앱으로 넘어가거나 화면을 잠가도 리딩은 이어지고(SOMA-802, modules/reading-live),
 * 전화 등으로 소리가 실제로 끊겼을 때만 멈춘다.
 *
 * 실기기 오디오(녹음·음성 합성·음성인식의 동시 사용)는 자동화 테스트로 검증하지 않는다 — 순수 규칙은
 * session-run·session-results·voice-capability·vad·progress-queue 가 지키고, 여기서는 그것들을 잇는다.
 */
type Phase =
  | { kind: 'preparing'; progress: VoiceProgress | null }
  /** 마이크 권한이 없다 — 리딩은 녹음이 필수라 진행하지 않는다(SOMA-626). 「이어서 연습」·「다시 읽기」도 여기서 막힌다. */
  | { kind: 'need_mic' }
  | { kind: 'voice_failed'; failure: { kind: VoiceErrorKind; neededBytes?: number } }
  /** 앱 목소리를 못 쓰는 기기의 처음 한 번 안내(R9.7). */
  | { kind: 'voice_unsupported' }
  /** hold 가 있으면 자동 넘김이 멈춘다 — tip 은 시작 팝업(첫 줄을 읽지 않음), mask_sheet 는 대사 보기 시트. */
  | { kind: 'running'; hold: 'tip' | 'mask_sheet' | null }
  | { kind: 'done' }
  | { kind: 'closed'; message: string };

/** 내 차례의 시간 넘김 안내 — 오래 말이 없음 · 녹음 180초. */
type TurnNote = null | 'silence' | 'limit';

/** 위쪽에 잠깐 보이는 알림. */
type Notice = null | { kind: 'dropped'; count: number } | { kind: 'cloud_fallback' } | { kind: 'jump'; text: string };

type Deferred = null | { kind: 'advance' | 'end_turn'; from: number };

/** 예시 음성이 그 줄의 것인지 가르는 값 — 배역과 글이 고른 때와 같아야 한다. */
function exampleLineSignature(line: ScriptLine | undefined): string {
  return line?.type === 'dialogue' ? `${line.role}\n${line.text}` : '';
}

// 그릴 때 번역한다 — 언어를 바꾸면 껐다 켜지 않고 바로 바뀌어야 한다(lib/i18n onLanguageChange).
const masks = (): { key: MaskMode; label: string; desc: string }[] => [
  { key: 'none', label: t('reading.maskNone'), desc: t('reading.maskNoneDesc') },
  { key: 'mine', label: t('reading.maskMine'), desc: t('reading.maskMineDesc') },
  { key: 'all', label: t('reading.maskAll'), desc: t('reading.maskAllDesc') },
];
const NOTICE_MS = 4000;
/** 지나간 대사로 돌아갈 때 안내에 보이는 대사 앞부분의 글자 수. */
const JUMP_PREVIEW = 15;
/** 완료 화면이 뜬 뒤 버튼을 받지 않는 시간. */
const DONE_LOCK_MS = 800;
/** 아래 버튼 줄이 일시정지·이어서로 바뀐 뒤 누름을 받지 않는 시간. */
const CONTROLS_SWAP_LOCK_MS = 500;
/** 독백에서 받아쓴 글로 읽는 위치를 다시 재는 간격 — 중간 결과마다 전체를 맞추지 않게. */
const MONO_POSITION_MS = 700;
/** 독백에서 읽는 문장을 둘 높이 — 화면 위에서 이만큼 아래(SOMA-934). */
const MONO_FOLLOW_TOP = 160;
/** 대사 카드에서 대사 글 밖의 높이 — 위아래 안쪽 여백(16·16)·머리와 글 사이(10)·테두리(1.5·1.5). 머리 높이는 따로 잰다(SOMA-1298). */
const CARD_CHROME = 45;
/**
 * 리딩 화면의 액티(10/22 20종). 예전엔 준비·마무리·결과가 모두 하트 눈 한 장이라 매번 같았다(10/25 피드백).
 * 준비 중은 기다리는 자세, 끝난 화면은 들어올 때마다 밝은 자세 하나, 세지 않은 회차는 민망한 자세.
 */
const PREP_POSES: readonly MascotPose[] = ['breathe', 'reading', 'hamlet'];
// 'smug'(팔짱·곁눈질)는 뺐다 — 리딩을 끝낸 칭찬 화면에서 못마땅해 보였다(10/28 폰 확인).
const DONE_POSES: readonly MascotPose[] = ['love', 'jump', 'dance', 'wink', 'bow'];
const NOT_COUNTED_POSE: MascotPose = 'flat';
const FIRST_DONE_POSE: MascotPose = 'jump';
function pickPose(poses: readonly MascotPose[]): MascotPose {
  return poses[Math.floor(Math.random() * poses.length)] ?? poses[0];
}

const COACH_TEXT: Record<CoachMark, string> = {
  partner: 'reading.coachPartner',
  mine: 'reading.coachMine',
  next: 'reading.coachNext',
  alone: 'reading.coachAlone',
};

/** 내 차례 닫기가 이보다 오래 걸릴 때만 [다음]을 「넘기는 중」으로 바꾼다(빠른 닫기에서 깜빡임 막기). */
const CLOSING_LABEL_DELAY_MS = 250;

export default function ReadingPlay() {
  const router = useRouter();
  // 한 번 들어온 동안은 같은 자세 — 다시 그릴 때마다 바뀌면 깜빡여 보인다.
  const [prepPose] = useState(() => pickPose(PREP_POSES));
  const [donePose] = useState(() => pickPose(DONE_POSES));
  const navigation = useNavigation();
  const insets = useSafeAreaInsets();
  const { confirm, alert, dialog } = useAppDialog();
  /** 묶인 대사에서 고칠 줄 고르기(R9.31b) — 열려 있으면 고를 줄 글과 고른 뒤 할 일. */
  const script = getCurrent();
  const session = getCurrentSession();
  /** 첫 리딩 모드로 시작한 회차(10/29) — 위에 「그만 읽기」를 두고, 멈춰도 첫 리딩 끝 화면으로 간다. */
  const firstReading = isFirstReadingSession(session?.id);
  const firstStoppedRef = useRef(false);
  /** 전체 듣기(1.1.1) — 내 배역 없이 시작한 회차. 모든 대사를 앱이 읽고 마이크를 열지 않는다. */
  const listenAll = !!session && session.my_character_ids.length === 0;
  /** 핸즈프리(SOMA-954) — 내 차례에 마이크를 열지 않고 대사 길이만큼 쉬고 넘어간다. */
  const handsFree = session?.advance === 'timed';
  /** 자동 넘김의 쉬는 시간(초) — 배역 고르기에서 고른 값. 기본 2초. */
  const pauseSecRef = useRef(2);
  /** 지문 읽어 주기(SOMA-1117) — 배역 고르기에서 고른 값. 기본은 끔. */
  const directionVoiceRef = useRef(false);
  /**
   * 일시정지·이어서로 아래 버튼 줄이 바뀐 직후 잠깐 누름을 받지 않는다(11/1 폰 확인). 일시정지를 두 번 빠르게 누르면 같은 자리에
   * 새로 생긴 「그만하기」가 눌려 확인 없이 리딩이 끝났다. 끝 화면 버튼의 잠금(DONE_LOCK_MS)과 같은 방식이다.
   */
  const [controlsLocked, setControlsLocked] = useState(false);
  const mic = useReadingMic();
  const stt = useReadingStt();

  const config = useMemo(() => {
    if (!script || !session) return null;
    const startIndex = script.lineIds.indexOf(session.start_line_id);
    const endIndex = script.lineIds.indexOf(session.end_line_id);
    if (startIndex < 0 || endIndex < 0) return null;
    // 진행은 함께 말하는 줄까지 내 차례로 센다(turnRoles). 화면에 「내 배역」으로 보이는 것은 고른 배역 이름만이다.
    const myNames = script.characters.filter((c) => session.my_character_ids.includes(c.id)).map((c) => c.name);
    return {
      lines: script.lines,
      lineIds: script.lineIds,
      myRoles: turnRoles(script.characters, session.my_character_ids),
      myNames,
      startIndex,
      endIndex,
      // 같은 배역 연속 대사는 한 차례로 묶는다(SOMA-806). 독백은 문장마다 따로 맞춘다.
      // 전체 듣기는 내 차례가 없다 — 독백 대본도 앱이 대사처럼 읽는다.
      monologue: isMonologue(script.characters) && session.my_character_ids.length > 0,
      // 말풍선 줄 수는 서버가 정한다(SOMA-938) — 바꿀 때 앱을 다시 내지 않는다.
      chunkLines: session.chunk_lines ?? undefined,
    };
  }, [script, session]);

  const [run, setRun] = useState<RunState | null>(() => {
    if (!config || !session) return null;
    let initial = createRun(config);
    // 이어하기 — 서버가 아는 위치·시간부터(줄별 결과는 서버가 들고 있다). 옛 암기 대조(quiz) 회차도 읽어주기로 이어 간다.
    if (session.current_line_id && session.progress_seq > 0) initial = resumeAt(initial, session.current_line_id);
    return { ...initial, elapsedMs: (session.elapsed_seconds ?? 0) * 1000 };
  });
  const runRef = useRef(run);
  runRef.current = run;

  const [phase, setPhase] = useState<Phase>({ kind: 'preparing', progress: null });
  const phaseKindRef = useRef(phase.kind);
  phaseKindRef.current = phase.kind;
  /** [시작]을 눌렀는지 — 누르기 전에 나가면 이번 회차를 남기지 않는다(discardOnExit). */
  const startedRef = useRef(false);
  /** 이 화면이 연 회차(다시 연습으로 현재 회차가 바뀌어도 이 화면 것만 지운다)와, 이미 지웠는지. */
  const ownSession = useRef(session).current;
  const discardedRef = useRef(false);
  /** 「나가기」를 눌렀다 — 화면을 떠나도 진행 저장 큐를 버리지 않고 마저 보낸다. */
  const leavingRef = useRef(false);
  /** 읽은 데까지 저장하고 나가는 중으로 표시한다(saveOnLeave). 진행 저장 큐를 닫을 때도 불러서 렌더마다 새로 넣는다. */
  const saveOnLeaveRef = useRef<() => void>(() => undefined);
  /** 멈춘 채 「그만하기」로 끝냈다 — 끝까지 간 게 아니므로 「끝까지 갔다」 표시를 남기지 않는다. */
  const stoppedEarlyRef = useRef(false);
  /** 「그만하기」로 끝냈는데 내 대사를 한 줄도 못 읽었다 — 연습으로 세지 않는다(10/29). */
  const stopUncountedRef = useRef(false);
  const [engine, setEngine] = useState<PartnerVoiceEngine>('supertonic');
  /** 지금 상대 줄을 실제로 내는 방식(서버 음성을 못 받은 줄은 engine 과 다르다). */
  const [lineEngine, setLineEngine] = useState<PartnerVoiceEngine | null>(null);
  const [maskMode, setMaskMode] = useState<MaskMode>(script?.maskMode ?? 'none');
  const [aid, setAid] = useState<LineAid>('none');
  const [turnNote, setTurnNote] = useState<TurnNote>(null);
  /** 지금 내 차례를 끝냈다(말이 끝남·[다음]·녹음 3분) — 가린 내 대사를 원문으로 펼친다(SOMA-785). 새 차례가 열리면 풀린다. */
  const [turnDone, setTurnDone] = useState(false);
  /** 다른 앱에 있는 동안 전화 등으로 끊겨 멈췄다 — 돌아온 화면에 그 까닭을 알린다(R9.18 변형). 이어서를 누르면 풀린다. */
  const [interrupted, setInterrupted] = useState(false);
  const [listening, setListening] = useState(false);
  /** 내 차례에 인식기가 지금까지 알아들은 글(중간 결과). 대사 아래 「방금 말한 것」에 보인다. */
  const [said, setSaid] = useState('');
  // 말 끝 판단은 다시 그리기 전에 온다 — 받아쓴 글을 바로 읽을 수 있게 따로 든다(SOMA-804).
  const saidRef = useRef('');
  const [notice, setNotice] = useState<Notice>(null);
  /** 무료 배우의 두 번째 리딩부터 「Pro는 계속 이 목소리로」 한 줄을 보인다(SOMA-917). */
  const [proVoiceHint, setProVoiceHint] = useState(false);
  /** 첫 리딩을 마치고 홈으로 가기 전에 띄우는 불꽃 축하(11/2 폰 QA: 끝 → 불꽃 → 기존 홈 순서). */
  const [firstFlame, setFirstFlame] = useState<CelebrationDot[] | null>(null);
  const proVoiceHintLogged = useRef(false);
  const [attempt, setAttempt] = useState(0);
  const [sttMode, setSttMode] = useState<SttPolicy | null>(null);
  // commit 은 정책이 바뀌어도 다시 만들지 않는다 — 완료 판정은 최신 정책을 ref 로 읽는다.
  const sttModeRef = useRef<SttPolicy | null>(null);
  sttModeRef.current = sttMode;
  const [pendingUploads, setPendingUploads] = useState(0);
  const [different, setDifferent] = useState<DifferentView>({ kind: 'waiting' });
  /** 리딩 중 줄 고치기(SOMA-728) — 고치는 줄과, 열기 전에 진행 중이었는지(닫으면 이어서 한다). */
  const [editing, setEditing] = useState<{ lineId: string; draft: LineDraft; choices?: { lineId: string; text: string }[]; drafts?: Record<string, LineDraft> } | null>(null);
  const editResumes = useRef(false);
  const engineRef = useRef<PartnerVoiceEngine>('supertonic');
  /** 내 차례를 닫는 중(받아쓰기 마무리·마이크 정지 대기) — [다음]을 「넘기는 중」으로 보인다. */
  const [closingTurn, setClosingTurn] = useState(false);
  const deviceVoiceRef = useRef(false);
  /**
   * 예시 대본의 미리 만든 음성(engine 'example'). text 는 고른 때의 줄(배역·글) — 리딩 중 줄을 고치면 음성과 글이 달라져
   * 그 줄은 기기 목소리로 읽는다.
   */
  const exampleRef = useRef<{ audio: ExampleAudio; text: Map<string, string> } | null>(null);
  const tipHiddenRef = useRef(true);
  const cloudFallbackNoticed = useRef(false);
  const holdRef = useRef<'tip' | 'mask_sheet' | null>(null);
  /** 자동 넘김이 멈춘 동안 일어난 넘김 — 시트를 닫으면 한다. */
  const deferredRef = useRef<Deferred>(null);
  const deferredTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const noticeTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const queueRef = useRef<ProgressQueue | null>(null);
  const speechQueue = useRef<tts.SpeechQueueHandle | null>(null);
  const mounted = useRef(true);
  const scrollRef = useRef<ScrollViewInstance | null>(null);
  // 끝난 화면 — 「이번 리딩 어땠나요?」 한 줄 칸을 누르면 키보드 위로 올린다(10/26 폰: 키보드에 가렸다).
  const doneScrollRef = useRef<ScrollViewInstance | null>(null);
  const liftRatingInput = useCallback(() => {
    setTimeout(() => doneScrollRef.current?.scrollToEnd({ animated: true }), 250);
  }, []);
  // 대본을 2번 완주할 때마다 앱 평가를 묻는다(7일 간격·최대 3번, SOMA-494·SOMA-661).
  // 대본을 끝까지 읽으면 앱 평가를 묻는다(7일 간격·최대 3번, SOMA-494).
  const { after: askRating, element: ratingCard } = useAppRating();
  const showFullScreenAd = useFullScreenAd();
  const sttActive = useRef(false);
  /** 줄별 시도 번호 — 같은 줄을 다시 말하면 1씩 늘어 이전 녹음을 대체한다(reading.recording). */
  const attempts = useRef<Record<string, number>>({});
  const turnStartedAt = useRef(0);
  /** 마지막으로 마이크를 못 연 때 — 상대 줄 재생 실패 기록에 싣는다(SOMA-1062). */
  const micFailedAt = useRef<number | null>(null);
  /** 180초에 이르러 이미 녹음을 멈추고 올린 줄 — 줄이 끝날 때 다시 올리지 않는다. */
  const recordingClosed = useRef(false);
  /** 내 차례의 전사·녹음을 거두는 중 — 침묵 넘김·[다음]·180초가 겹쳐도 한 번만 거둔다. 새 차례가 열리면 풀린다. */
  const turnClosing = useRef(false);
  /** goNext 로 내 대사가 온 줄 — 그 차례가 열릴 때 한 번 진동한다(SOMA-1421). */
  const cueTurnAt = useRef<number | null>(null);
  // [다시 연습]의 회차 요청 id(시작 줄마다) — 실패 뒤 다시 눌러도 같은 회차 하나가 된다.
  const readAgainRequestIds = useRef<Record<string, string>>({});
  const [restarting, setRestarting] = useState(false);
  /** 시작 전 [시작] 위에 자동 넘김 안내를 보일지 — 숨기지 않았고 자동 넘김 회차일 때만. */
  /** 시작 팝업의 어두운 덮개가 시작하는 높이 — 진행 막대 아래부터 덮는다. */
  /** 완료 화면이 뜬 직후 잠깐은 버튼을 받지 않는다 — 실행 중 [다음]을 연타하다 새 연습이 바로 시작되지 않게(SOMA-772). */
  const [doneLocked, setDoneLocked] = useState(true);
  /** 완료 화면 [완료] 뒤의 리딩 마무리(pen 「새 · 리딩 마무리」). */
  /** 첫 리딩 안내 — 본 적이 없을 때만. done 은 이미 지나간 안내. */
  const [coachOn, setCoachOn] = useState(false);
  const [coachDone, setCoachDone] = useState<ReadonlySet<CoachMark>>(() => new Set());
  const coachShown = useRef<CoachMark | null>(null);
  const firstRunRef = useRef(false);
  /**
   * 독백(SOMA-597) — 배역이 하나뿐인 대본은 처음부터 끝까지 끊지 않고 한 번에 녹음한다. 인식기가 스스로 끝나거나(오래 쉼·시간 한도)
   * 녹음이 3분에 이르면 그 조각만 거두고 곧바로 지금 문장에서 새 조각을 연다. 받아쓴 글은 조각을 넘어 이어 붙이고, 끝낸 뒤 문장별로 맞춘다.
   */
  const monologue = useMemo(() => !!script && isMonologue(script.characters) && !listenAll, [script, listenAll]);
  const monoDone = useRef('');
  const monoPiece = useRef('');
  /** 지금 조각을 연 줄 — 조각 녹음은 이 줄에 올린다. */
  const monoPieceAt = useRef(0);
  /** 이번 실행에서 처음 듣기 시작한 줄 — 맞춰 볼 문장은 여기부터다. */
  const monoFrom = useRef<number | null>(null);
  const monoPosAt = useRef(0);
  const monoPosTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [monoSeq, setMonoSeq] = useState(0);
  const [monoResult, setMonoResult] = useState<ReturnType<typeof monologueResults> | null>(null);
  const monoItemY = useRef<Record<number, number>>({});
  const monoCardY = useRef(0);
  /** 독백 따라 내리기가 마지막으로 보낸 위치 — 같은 자리로 거듭 내리지 않는다(SOMA-934). */
  const monoScrolledTo = useRef<number | null>(null);
  // 대화 카드 위치 — 받아쓰기(인식 결과)가 늘어나 내용이 길어져도 맨 아래로 끌지 않고 지금 대사 카드 위쪽에 맞춘다(SOMA-913).
  const dialogueCardY = useRef(0);
  // 긴 대사(SOMA-1298) — 대사 영역(스크롤 칸)·카드 머리·대사를 통째로 펼쳤을 때의 높이를 잰다. 글자 수가 아니라 이 높이로
  // 「긴 대사」를 가르므로 글자 크기 설정·좁은 화면에서도 같은 규칙이다. longAt 은 차례(첫 줄 id)마다 지금 읽는 문장이다.
  const [areaH, setAreaH] = useState(0);
  const [headH, setHeadH] = useState(0);
  const [lineBodyH, setLineBodyH] = useState(0);
  const [inlineDirH, setInlineDirH] = useState(0);
  const [monoBodyH, setMonoBodyH] = useState(0);
  const [longAt, setLongAt] = useState<{ key: string; at: number }>({ key: '', at: 0 });
  const longScrollRef = useRef<ScrollViewInstance>(null);
  /** 차례를 (다시) 열 때 긴 대사를 첫 문장, 그 문장의 처음부터 보인다(SOMA-1411). */
  const resetLongLine = () => {
    setLongAt({ key: '', at: 0 });
    longScrollRef.current?.scrollTo({ y: 0, animated: false });
  };
  const monoLong = monologue && isLongLine(monoBodyH + headH + CARD_CHROME, areaH);

  // 서버가 정한 「내 배역이 아닐 때 읽을 목소리」. 내 배역 줄은 읽지 않으니 빼지 않아도 된다.
  const voiceByName = useMemo(() => new Map((script?.characters ?? []).map((c) => [c.name, c.voice] as const)), [script]);
  const presetFor = useCallback((role: string) => voiceByName.get(role) ?? 'F1', [voiceByName]);

  const primeSpeech = useCallback((from: number) => {
    if (!script || !config) return null;
    if (!speechQueue.current) speechQueue.current = tts.createQueueFor(script.id, {
      cloud: engineRef.current === 'cloud',
      // 서버가 이 회차가 무료 첫 리딩인지 가리도록 회차 번호를 함께 보낸다(SOMA-917).
      synthesizeCloud: (text, scriptId, preset, lang) => synthesizeCloudSpeech(text, scriptId, preset, lang, session?.id),
    });
    const partners = config.lines.slice(from, config.endIndex + 1)
      // 「내 대사 AI로」를 켠 동안은 내 줄도 앱이 읽으니 함께 미리 만든다(SOMA-1249).
      .filter((line): line is DialogueLine => line.type === 'dialogue' && (!config.myRoles.includes(line.role) || !!runRef.current?.aiMine));
    // 고품질 목소리는 지금 줄부터 몇 줄만 미리 만든다 — 줄이 바뀔 때마다 다시 불러 창이 따라간다(SOMA-1000).
    const upcoming = aheadWindow(partners, engineRef.current === 'cloud')
      .flatMap((line) => speechParts(line).map((part) => ({ text: speakableText(part.text), preset: presetFor(line.role), lang: part.lang })))
      // 「...」처럼 소리 낼 글자가 없는 줄은 목소리를 만들지 않는다(SOMA-962).
      .filter((part) => !isWordless(part.text));
    speechQueue.current.prime(upcoming);
    return speechQueue.current;
  }, [script, config, presetFor, session?.id]);

  const flash = useCallback((next: Exclude<Notice, null>) => {
    setNotice((prev) => (next.kind === 'dropped' && prev?.kind === 'dropped' ? { kind: 'dropped', count: prev.count + next.count } : next));
    if (noticeTimer.current) clearTimeout(noticeTimer.current);
    noticeTimer.current = setTimeout(() => mounted.current && setNotice(null), NOTICE_MS);
  }, []);

  // ── 진행 저장 큐 ──────────────────────────────────────────────────────────
  useEffect(() => {
    if (!session) return;
    let live = true;
    const showDifferent = (view: DifferentView) => {
      const run = runRef.current;
      if (!live || !run) return;
      setDifferent(view);
      if (view.kind === 'ready') {
        setLastRunReview({ sessionId: session.id, startIndex: run.startIndex, endIndex: run.endIndex, myRoles: run.myRoles, different: view.lines });
      }
    };
    const queue = openProgressQueue(session.id, {
      send: reportCompletion((body) => saveProgress(session.id, body), { fetchDetail: () => fetchSession(session.id), onView: showDifferent }),
      initialSeq: session.progress_seq ?? 0,
      onClosed: () => {
        // 끝낸 뒤의 409 는 응답을 잃은 완료 저장이라 완료 화면을 그대로 둔다(칸은 reportCompletion 이 회차 상세로 채운다).
        if (mounted.current && runRef.current?.status !== 'done') setPhase({ kind: 'closed', message: t('reading.errorSessionClosed') });
      },
    });
    queueRef.current = queue;
    return () => {
      // iOS 는 밀어서 나가기를 막지 않아 화면이 바로 내려간다(SOMA-966). 화면이 내려간 뒤 오는 removed 때는 큐가 이미
      // 닫혀 있으므로, 닫기 전에 여기서 읽은 데까지 넣는다. 그러면 나가는 중이 되어 아래에서 큐를 버리지 않고 마저 보낸다.
      if (Platform.OS === 'ios' && runRef.current?.status !== 'done') saveOnLeaveRef.current();
      // 완료 저장이 아직 닿지 않았으면(끊김) 화면을 떠나도 몇 분 더 보내 결과가 회차 상세에 남는다. 앱을 끄면 잃는다.
      // 「나가기」로 떠날 때도 마지막 위치를 화면 밖에서 마저 보낸다 — 나가기는 저장을 기다리지 않고 바로 넘어간다.
      closeProgressQueue(session.id, queue, { keepSending: runRef.current?.status === 'done' || leavingRef.current });
      live = false;
      queueRef.current = null;
    };
  }, [session]);

  useEffect(() => {
    void pendingRecordingUploads().then((n) => mounted.current && setPendingUploads(n));
    return onRecordingQueueChange((n) => mounted.current && setPendingUploads(n));
  }, []);

  // 완료 화면은 큐가 빌 때까지 코칭 카드·발음 보고서 줄을 숨긴다. 마지막 올리기가 잠깐 실패해도 다음 녹음이 없으니
  // 이 화면이 떠 있는 동안 정해진 간격으로 다시 보낸다(SOMA-1175).
  const retryUploads = phase.kind === 'done' && pendingUploads > 0;
  useEffect(() => (retryUploads ? retryRecordingUploads() : undefined), [retryUploads]);


  /**
   * 내 차례의 녹음을 거둬 큐에 넣는다(reading.recording). STT 가 켜져 있으면 인식기가 남긴 파일(wav)을, 아니면
   * 녹음기 파일(m4a)을 쓴다. 상대역 재생·일시정지 구간의 소리는 마이크가 닫혀 있어 들어가지 않는다.
   * 너무 길거나 커서 보내지 못한 녹음은 위쪽에 「녹음 N개 저장 못 함」으로 잠깐 알리고 진행은 막지 않는다.
   *
   * 인식기 녹음은 여기서 동기로 떼어 내고(다음 줄과 섞이지 않게) 녹음기는 닫는 데까지만 기다린다. 파일이 다
   * 써지기를 기다리고 큐에 넣는 일은 돌려준 settled 에서 뒤에 한다 — 부르는 쪽은 그걸 기다리지 않고 다음 줄로
   * 넘긴다(SOMA-631: audioend 대기 때문에 자동 넘김이 느려졌다).
   */
  const enqueueTurn = useCallback(
    async (lineId: string, text: string, sttUsed: boolean, uri: string, kind: 'recorder' | 'stt_persist', durationMs: number) => {
      if (!session) return;
      const attemptNo = nextAttemptNo(attempts.current, lineId);
      attempts.current[lineId] = attemptNo;
      const fields = transcriptFields({ sttUsed, text });
      const outcome = await enqueueLineRecording({
        requestId: newRequestId(),
        sessionId: session.id,
        lineId,
        attemptNo,
        uri,
        contentType: contentTypeFor(uri, kind),
        durationMs,
        transcript: fields.transcript,
        transcriptSource: fields.transcript_source,
      });
      if (outcome.kind === 'rejected' && (outcome.reason === 'empty' || outcome.reason === 'missing')) {
        logEvent('reading_recording_empty', { kind, reason: outcome.reason, platform: Platform.OS });
      }
      if (outcome.kind === 'rejected' && (outcome.reason === 'too_large' || outcome.reason === 'too_long')) {
        flash({ kind: 'dropped', count: 1 });
      }
    },
    [flash, session],
  );

  const endTurnRecording = useCallback(
    async (lineId: string, text: string): Promise<{ settled: Promise<void> }> => {
      const sttUsed = sttActive.current;
      const detached = sttUsed ? stt.detachRecording() : Promise.resolve(null);
      const closed = recordingClosed.current;
      const startedAt = turnStartedAt.current;
      const fromMic = await mic.stop();
      const settled = (async () => {
        let uri: string | null = null;
        let durationMs = Math.max(0, Date.now() - startedAt);
        let kind: 'recorder' | 'stt_persist' = 'recorder';
        if (sttUsed) {
          uri = await detached;
          kind = 'stt_persist';
        }
        if (fromMic) {
          uri = fromMic.uri ?? uri;
          durationMs = fromMic.durationMs || durationMs;
          kind = fromMic.uri ? 'recorder' : kind;
        }
        if (!uri) return;
        if (!session?.record || closed) {
          await deleteDeviceFile(uri).catch(() => undefined);
          return;
        }
        await enqueueTurn(lineId, text, sttUsed, uri, kind, durationMs);
      })().catch(() => undefined);
      return { settled };
    },
    [enqueueTurn, mic, session, stt],
  );

  // 다시 들어와 이어 읽으면 이전의 「끝까지 갔다」 표시는 지운다.
  const sessionIdForEnd = session?.id;
  useEffect(() => {
    if (sessionIdForEnd) void clearReachedEnd(sessionIdForEnd);
  }, [sessionIdForEnd]);

  const commit = useCallback((next: RunState) => {
    const prev = runRef.current;
    runRef.current = next;
    setRun(next);
    if (!prev || !session) return;
    if (next.status === 'done') {
      // 대본(고른 구간) 끝까지 갔거나, 「그만하기」 전에 내 대사를 한 줄이라도 읽었으면 완료다. 내 대사를 못 읽고 그만한 회차는
      // 열린 채 남고 별점도 묻지 않는다(SOMA-773, 10/29).
      const completed = !stopUncountedRef.current && readingRunCompleted({
        reachedEnd: true,
        said: next.said,
        priorRecognized: sessionHasRecognized(session),
        recognition: sttModeRef.current?.kind ?? null,
      });
      if (completed) queueRef.current?.push(progressPayload(next));
      // 서버는 열어 둔 회차를 마지막 직전(9/10)에 두므로, 끝까지 갔다는 표시를 이 기기에 남겨 홈이 10/10 으로 보이게 한다.
      if (completed) void clearReachedEnd(session.id);
      else if (!stoppedEarlyRef.current) void markReachedEnd(session.id);
      // 마지막 줄까지 가 봤으면(인식된 대사가 없어도) 첫 사용자 화면은 졸업이다(SOMA-827). 중간에 멈춘 건 아니다.
      if (!stoppedEarlyRef.current) {
        void markFirstUseDone('read');
        void markReadingFinished();
      }
      setPhase({ kind: 'done' });
      // 결과로 넘어갈 때 전면 광고(SOMA-1085) — 별점 묻기는 광고를 닫은 뒤에 한다(둘이 겹치지 않게).
      void (async () => {
        await showFullScreenAd('reading_done_full');
        if (completed) void askRating({ kind: 'reading' });
      })();
      return;
    }
    // 이어하기의 앞 상대 대사(leadIn)는 저장하지 않는다 — 서버 위치가 뒤로 가지 않게.
    if (next.index !== prev.index && next.leadInUntil === null) queueRef.current?.push(progressPayload(next));
  }, [askRating, session]);

  const goNext = useCallback(
    (from: number) => {
      const cur = runRef.current;
      if (!cur) return;
      const next = advance(cur, from);
      if (next === cur) return;
      // 앞 줄이 끝나 내 대사가 왔으면 그 차례가 열릴 때 진동으로 알린다(SOMA-1421). [이전]·지나간 대사 누르기·이어서는 화면을 보고 있으니 알리지 않는다.
      cueTurnAt.current = next.status === 'mine' ? next.index : null;
      commit(next);
    },
    [commit],
  );

  /**
   * [이전] — 바로 앞 대사로 돌아가 그 줄을 다시 한다. 줄이 바뀌면 상대 읽기·마이크 효과가 지금 줄을 닫고(하던 녹음 조각은
   * 지운다) 앞 줄로 다시 연다. 내 차례를 닫는 중(녹음 거두기)이면 그 넘김이 끝날 때까지 받지 않는다.
   */
  const goBack = useCallback(() => {
    const cur = runRef.current;
    // turnClosing 은 다음 내 차례가 열릴 때 풀리므로 내 차례일 때만 본다.
    if (!cur || (cur.status === 'mine' && turnClosing.current)) return;
    const next = backRun(cur);
    if (next === cur) return;
    cueTurnAt.current = null; // 손으로 돌아간 차례는 진동하지 않는다(SOMA-1421)
    commit(next);
  }, [commit]);

  /**
   * 지나간 대사를 누르면 그 줄부터 다시 한다(SOMA-785). [이전]과 같은 길이다 — 줄이 바뀌면 상대 읽기·마이크 효과가 지금 줄을
   * 닫고(하던 녹음 조각은 지운다) 누른 줄로 다시 연다. 멈춘 채 누르면 그 줄에서 이어 한다.
   */
  const jumpBack = useCallback((index: number) => {
    const cur = runRef.current;
    if (!cur || (cur.status === 'mine' && turnClosing.current)) return;
    const next = jumpTo(cur, index);
    if (next === cur) return;
    cueTurnAt.current = null; // 손으로 고른 차례는 진동하지 않는다(SOMA-1421)
    commit(next);
    const text = [...cur.lines[index].text.trim()];
    flash({ kind: 'jump', text: text.length > JUMP_PREVIEW ? `${text.slice(0, JUMP_PREVIEW).join('').trimEnd()}…` : text.join('') });
  }, [commit, flash]);

  const hasPartnerLines = useMemo(() => {
    if (!config) return false;
    for (let i = config.startIndex; i <= config.endIndex; i++) {
      const l = config.lines[i];
      if (l?.type === 'dialogue' && !config.myRoles.includes(l.role)) return true;
    }
    return false;
  }, [config]);

  const chooseEngine = useCallback((next: PartnerVoiceEngine) => {
    engineRef.current = next;
    setEngine(next);
  }, []);

  const startRunning = useCallback(() => {
    const hold = !tipHiddenRef.current && session?.advance === 'silence' ? 'tip' : null;
    if (!hold) startedRef.current = true;
    holdRef.current = hold;
    setPhase({ kind: 'running', hold });
  }, [session?.advance]);

  // ── 목소리 준비 → 실행 ─────────────────────────────────────────────────────
  const prepare = useCallback(async () => {
    // 모든 배역이 내 배역이면 상대 대사가 없어 목소리를 준비하지 않는다.
    if (!hasPartnerLines) {
      // 지문 읽어 주기(SOMA-1117)는 상대 대사가 없어도 기기 목소리를 쓴다.
      if (directionVoiceRef.current) {
        deviceVoiceRef.current = await hasDeviceVoice();
        if (!mounted.current) return;
      }
      startRunning();
      return;
    }
    // 예시 대본인지는 서버가 안다(입력 경로 sample 은 짐작일 뿐) — 임시 주소라 시작할 때마다 새로 받는다.
    const [cloudEnabled, cloudStatus, support, deviceVoice, example] = await Promise.all([
      loadCloudVoiceEnabled(), api.getCloudVoiceStatus(session ? { sessionId: session.id } : undefined).catch(() => null), readAppVoiceSupport(), hasDeviceVoice(),
      script ? loadExampleAudio(script.id, { fresh: true }) : Promise.resolve(null),
    ]);
    if (!mounted.current) return;
    deviceVoiceRef.current = deviceVoice;
    if (cloudStatus?.pro_only) {
      setProVoiceHint(true);
      if (!proVoiceHintLogged.current) {
        proVoiceHintLogged.current = true;
        logEvent('pro_hint_shown', { trigger: 'reading_voice' });
      }
    }
    // 이번 회차에 서버 음성으로 만들 상대 대사 수 — 남은 한도로 끝까지 못 읽으면 서버 음성을 쓰지 않는다(SOMA-912).
    const cloudLines = new Set<string>();
    if (config) {
      for (let i = runRef.current?.index ?? config.startIndex; i <= config.endIndex; i++) {
        const l = config.lines[i];
        if (l?.type !== 'dialogue' || config.myRoles.includes(l.role)) continue;
        for (const part of speechParts(l)) {
          // 기호만 있는 조각은 소리를 만들지 않으니 세지 않는다(SOMA-951).
          if (!isWordless(speakableText(part.text))) cloudLines.add(`${presetFor(l.role)}\u0000${speakableText(part.text)}`);
        }
      }
    }
    if (shouldUseCloudVoice({ enabled: cloudEnabled, status: cloudStatus, lines: cloudLines.size })) {
      chooseEngine('cloud');
      startRunning();
      await primeSpeech(runRef.current?.index ?? 0)?.first();
      return;
    }
    // 예시 대본이고 상대역 목소리를 바꾸지 않았으면 미리 만든 서버 음성으로 읽는다 — 모델을 받지도 묻지도 않는다.
    // 음성이 없는 줄은 기기 목소리로 읽는다(모델로 가지 않는다). 목소리를 바꿨으면 아래 보통 길이다.
    if (example && config) {
      const partners: Record<string, string> = {};
      const from = runRef.current?.index ?? config.startIndex;
      const ahead: string[] = [];
      for (let i = config.startIndex; i <= config.endIndex; i++) {
        const l = config.lines[i];
        if (l?.type !== 'dialogue' || config.myRoles.includes(l.role)) continue;
        partners[l.role] = presetFor(l.role);
        if (i >= from) ahead.push(config.lineIds[i]);
      }
      if (exampleVoicesMatch(example, partners)) {
        exampleRef.current = {
          audio: example,
          text: new Map(config.lineIds.map((id, i) => [id, exampleLineSignature(config.lines[i])])),
        };
        chooseEngine('example');
        void prefetchExampleLines(example, ahead, () => !mounted.current);
        startRunning();
        return;
      }
    }
    if (support.unsupported) {
      chooseEngine(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice }));
      if (support.noticed) startRunning();
      else setPhase({ kind: 'voice_unsupported' });
      return;
    }
    // 받아 둔 만큼은 빼고 남은 양으로 판단한다 — 다 받아 둔 기기는 이동통신이어도 묻지 않고, Wi-Fi 미리 받기가
    // 중간에 끊긴 기기에는 남은 양만 묻는다(SOMA-772).
    const missing = missingModelBytes(activeVariant());
    if (missing > 0) {
      const prompt = modelDownloadPrompt({ assetsPresent: false, networkType: await currentNetworkType(), bytes: missing });
      if (prompt.ask) {
        const ok = await confirm({
          title: t('reading.downloadAskTitle'),
          message: t('reading.downloadAskBody', { size: prompt.sizeLabel }),
          confirmLabel: t('reading.downloadNow'),
          cancelLabel: t('reading.downloadLater'),
        });
        if (!ok) {
          // 받지 않으면 이 회차는 기기 기본 목소리로 읽고, 다음에 다시 물어본다(플래그를 남기지 않는다).
          chooseEngine(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice }));
          startRunning();
          return;
        }
      }
    }
    setPhase({ kind: 'preparing', progress: null });
    try {
      await tts.ensureReady((progress) => {
        // 불러오는 중에 앱이 꺼지면 다음 실행이 이 표시로 알아챈다(voice-capability). 이 화면에서 시작한 불러오기만
        // 센다 — 배경 미리 받기 중에 사용자가 앱을 끄는 것까지 꺼짐으로 보지 않으려고. 여기서도 스와이프로 끈 경우는 가려내지 못한다.
        // 화면을 떠난 뒤에도 불러오기는 이어지므로 끝 표시는 화면과 상관없이 남긴다 — 안 남기면 다음 실행이 「못 씀」으로 굳힌다.
        if (progress.phase === 'load') void markModelLoadStarted();
        if (progress.phase === 'ready') void markModelLoadEnded();
        if (mounted.current) setPhase({ kind: 'preparing', progress });
      });
      if (!mounted.current) return;
      chooseEngine('supertonic');
      await primeSpeech(runRef.current?.index ?? 0)?.first();
      if (mounted.current) startRunning();
    } catch (e) {
      // 원문(메시지·경로)은 보내지 않는다 — 종류만(SOMA-494).
      const kind = voiceErrorKind(e);
      logEvent('reading_voice_failed', { kind });
      if (kind === 'model_load') {
        await markAppVoiceUnsupported();
        removeDownloadedAssets('fp32');
        removeDownloadedAssets('fp16');
      }
      if (!mounted.current) return;
      if (kind === 'model_load') {
        chooseEngine(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice }));
        setPhase({ kind: 'voice_unsupported' });
        return;
      }
      const neededBytes = (e as { neededBytes?: unknown } | null)?.neededBytes;
      setPhase({ kind: 'voice_failed', failure: { kind, neededBytes: typeof neededBytes === 'number' ? neededBytes : undefined } });
    }
  }, [confirm, session, hasPartnerLines, primeSpeech, startRunning, chooseEngine, script, config, presetFor, showFullScreenAd]);

  useEffect(() => {
    mounted.current = true;
    void (async () => {
      // 전체 듣기·자동 넘김은 마이크를 열지 않는다 — 녹음·음성 인식 권한을 묻지 않는다(11/1 폰 확인: 권한 창이 세 번 떴다).
      const listenOnly = listenAll || handsFree;
      const [micOk, tipHidden, listenPrefs] = await Promise.all([
        listenOnly ? Promise.resolve(true) : hasMicPermission(),
        isAutoAdvanceTipHidden(),
        loadListenPrefs(),
      ]);
      if (!mounted.current) return;
      tipHiddenRef.current = tipHidden;
      // 읽는 속도(SOMA-952)는 배역 고르기에서 고른 값 — 이 회차의 모든 목소리에 든다.
      setReadingPlaybackRate(listenPrefs.rate);
      pauseSecRef.current = listenPrefs.pauseSec;
      directionVoiceRef.current = listenPrefs.directionVoice;
      // 전체 듣기·핸즈프리는 마이크를 열지 않으므로 권한이 없어도 시작한다.
      if (!micOk) {
        setPhase({ kind: 'need_mic' });
        return;
      }
      setSttMode(listenOnly ? { kind: 'typing', reason: 'unavailable' } : await detectSttPolicy());
      void prepare();
    })();
    return () => {
      mounted.current = false;
      setReadingPlaybackRate(1);
      speechQueue.current?.cancel();
      speechQueue.current = null;
      tts.stop();
      stopDeviceVoice();
      stt.abort();
      void mic.stop();
      if (noticeTimer.current) clearTimeout(noticeTimer.current);
      if (deferredTimer.current) clearTimeout(deferredTimer.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // 마이크 안내에서 설정을 열고 켠 뒤 돌아오면 그대로 이어서 준비한다.
  useEffect(() => {
    if (phase.kind !== 'need_mic') return;
    const sub = AppState.addEventListener('change', (state) => {
      if (state !== 'active') return;
      void (async () => {
        if (!(await micPermissionGranted()) || !mounted.current) return;
        setPhase({ kind: 'preparing', progress: null });
        setSttMode(await detectSttPolicy());
        void prepare();
      })();
    });
    return () => sub.remove();
  }, [phase.kind, prepare]);

  useEffect(() => {
    if (phase.kind === 'running' && (engine === 'cloud' || (engine === 'supertonic' && tts.isReady()))) primeSpeech(run?.index ?? 0);
  }, [phase.kind, engine, run?.index, primeSpeech]);

  const tipOpen = phase.kind === 'running' && phase.hold === 'tip';

  // ── 지문 멈춤(SOMA-937) — 다음 대사 바로 앞의 지문·장면을 지금 줄 자리에 띄우고 잠깐 멈춘다. 멈춘 동안은 상대 읽기·마이크를
  // 열지 않는다. 렌더에서 바로 셈해야 상대 읽기가 한 번 시작됐다 끊기지 않는다. 같은 줄의 멈춤은 한 번만(멈춤·재개로 다시 뜨지 않는다).
  const [beatDoneAt, setBeatDoneAt] = useState<number | null>(null);
  const runEnded = !run || run.status === 'done';
  const nearDirections = useMemo(
    () => (monologue || runEnded || !run || phase.kind !== 'running' ? [] : directionsBefore(run.lines, run.index)),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [monologue, runEnded, run?.index, run?.lines, phase.kind],
  );
  // 다음 줄이 내 대사면 지문에서 멈추지 않고 내 대사 카드 위에 같이 띄운 채 바로 차례를 연다(SOMA-1421, 12/25 사용자
  // 「내 대사·지문·내 대사일 때 지문 멈추는 게 느리다」). 지문대로 움직이는 것도 나라서 따로 멈출 까닭이 적다.
  // 구간 첫 줄 앞 지문(무대·인물 소개)과 상대 대사·AI가 대신 읽는 내 대사 앞 지문, 지문 읽어 주기를 켠 회차는 지금처럼 멈춘다.
  // 지문 읽어 주기를 켰으면(기기 목소리가 있을 때) 지문을 듣고 싶은 것이라 지금처럼 멈춰 읽는다.
  const directionsSpoken = directionVoiceRef.current && deviceVoiceRef.current;
  const directionsWithMine = !!run && nearDirections.length > 0 && run.index !== run.startIndex && turnOf(run) === 'mine' && !directionsSpoken;
  const inlineDirections = directionsWithMine ? nearDirections : [];
  const beatLines = directionsWithMine || tipOpen || beatDoneAt === run?.index ? [] : nearDirections;
  const beatDuration = beatLines.length > 0 && run ? beatMs(beatLines.map((i) => run.lines[i].text)) : 0;
  const beatOn = beatDuration > 0;
  // 줄이 바뀌거나 지문 멈춤이 끝난 때 — 그 직후의 [다음]은 두 번 누름으로 본다(lib/reading/next-tap-guard).
  const lineShownAt = useRef(0);
  useEffect(() => {
    lineShownAt.current = Date.now();
  }, [run?.index, beatOn]);
  /** 시작 전 안내나 지문 멈춤 — 상대 읽기·내 차례 마이크를 열지 않는다. */
  const turnGated = tipOpen || beatOn;
  const runPaused = run?.status === 'paused';
  // 지문 읽어 주기(SOMA-1117)를 켰으면 지문을 기기 목소리로(서버·앱 목소리 아님, 비용 없음) 읽고, 다 읽으면 넘긴다. 기기 목소리가
  // 없거나 독백이면 지금처럼 정한 시간만 띄운다. 읽기가 바로 끝나도(실패) 최소 시간은 보이고, 끝을 알리지 않으면 넉넉한 시간 뒤에
  // 놓아 준다. [다음]·일시정지·화면 나가기는 이 정리에서 읽기를 멈춘다. 멈춤이 끝나기 전엔 turnGated 라 마이크를 열지 않는다.
  useEffect(() => {
    if (!beatOn || !run || runPaused) return;
    const at = run.index;
    let alive = true;
    const done = () => {
      // 일시정지가 끊은 읽기도 끝난 것으로 돌아온다 — 정리보다 먼저 와도 다 읽은 것으로 치지 않는다(상대 차례의 stale 과 같다).
      if (alive && runRef.current?.status !== 'paused') setBeatDoneAt(at);
    };
    const texts = beatLines.map((i) => run.lines[i].text);
    const text = beatSpeechText(texts);
    const speak = directionVoiceRef.current && deviceVoiceRef.current && !!script && !isMonologue(script.characters) && text.length > 0;
    if (!speak) {
      const timer = setTimeout(done, beatDuration);
      return () => {
        alive = false;
        clearTimeout(timer);
      };
    }
    let speaking = true;
    let minTimer: ReturnType<typeof setTimeout> | undefined;
    const startedAt = Date.now();
    const cap = setTimeout(done, beatSpeechTimeoutMs(texts, readingPlaybackRate()));
    // 목소리의 말은 상대 대사처럼 글자로 정한다 — 앱 표시 언어가 영어여도 한국어 지문은 한국어 목소리로 읽는다(SOMA-751).
    void speakWithDevice(text, '', { locale: speechLocaleFor(guessLanguage(text)) }).then(() => {
      speaking = false;
      const left = BEAT_MIN_MS - (Date.now() - startedAt);
      if (left > 0) minTimer = setTimeout(done, left);
      else done();
    });
    return () => {
      alive = false;
      clearTimeout(cap);
      if (minTimer) clearTimeout(minTimer);
      if (speaking) stopDeviceVoice();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [beatOn, run?.index, runPaused]);

  // ── 첫 리딩 안내(SOMA-748) — 진행 상태를 보고 띄울 뿐, 진행 규칙은 건드리지 않는다 ─────────────
  useEffect(() => {
    let alive = true;
    // 이어 읽는 회차거나 다른 대본을 읽어 본 계정(앱을 다시 깐 기존 사용자)은 첫 리딩이 아니다 — 안내 없이 본 것으로 남긴다(10/26).
    const resumed = !!session && session.progress_seq > 0;
    const scriptId = script?.id;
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
      setCoachOn(true);
      firstRunRef.current = true;
    });
    return () => {
      alive = false;
    };
    // 화면을 열 때 한 번만 정한다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // 첫 리딩 안내(SOMA-748, 10/29 되살림) — 화면을 덮지 않고 진행 상태에 맞는 말풍선을 하나씩 띄운다.
  // 상대 차례 → 내 차례 → 읽은 뒤 「다음」 → 가린 대사 순. 진행 규칙(자동 넘김·듣기)은 건드리지 않는다.
  const coachLine = run ? run.lines[run.index] : undefined;
  const coachHiddenMine =
    !!run && !!coachLine && coachLine.type === 'dialogue' && run.myRoles.includes(coachLine.role) &&
    isHidden({ maskMode, line: coachLine, isMine: true });
  const coachMark =
    coachOn && phase.kind === 'running' && !phase.hold && run
      ? coachMarkFor({ done: coachDone, status: run.status, said: said.trim().length > 0, hiddenMine: coachHiddenMine })
      : null;
  const finishCoachMark = useCallback((mark: CoachMark) => {
    setCoachDone((prev) => {
      if (prev.has(mark)) return prev;
      const next = new Set(prev);
      next.add(mark);
      if (next.size === COACH_MARKS.length) {
        setCoachOn(false);
        void markFirstReadingGuideSeen();
      }
      return next;
    });
  }, []);
  // 띄웠던 안내는 그 때(상대 차례·내 차례)가 지나가면 본 것으로 친다.
  useEffect(() => {
    const prev = coachShown.current;
    coachShown.current = coachMark;
    if (prev && prev !== coachMark) finishCoachMark(prev);
  }, [coachMark, finishCoachMark]);
  // 리딩을 끝까지 했으면 다 못 봤어도 다음부터는 띄우지 않는다.
  useEffect(() => {
    if (phase.kind === 'done' && coachOn) {
      setCoachOn(false);
      void markFirstReadingGuideSeen();
    }
  }, [phase.kind, coachOn]);

  // ── 상대 차례: 목소리로 읽고 넘어간다 ─────────────────────────────────────────
  useEffect(() => {
    const current = runRef.current;
    if (phase.kind !== 'running' || turnGated || !current || current.status !== 'partner') return;
    // 상대 긴 대사도 다시 읽을 때는 첫 문장부터다(SOMA-1298).
    resetLongLine();
    const line = current.lines[current.index] as DialogueLine;
    const from = current.index;
    const span = turnSpan(current);
    // 줄의 말과 소리 낼 글(SOMA-751). 로마자 아랍어 줄은 서버가 바꿔 둔 아랍 문자를 아랍어로 읽고, 한 줄에 다른 말이
    // 이어지면(「고맙습니다. شكراً」) 조각마다 그 말로 차례로 읽는다. 묶인 대사(SOMA-806)는 줄들을 끊지 않고 이어 읽는다.
    const parts = (current.lines.slice(span.start, span.end + 1) as DialogueLine[])
      .flatMap((l) => speechParts(l))
      .map((part) => ({ ...part, text: speakableText(part.text) }));
    // 「?」「!」「?!」처럼 기호만 있는 조각은 읽지 않는다 — 기기·고품질 목소리 모두 기호를 이상한 소리로 읽었다(SOMA-951).
    const voiced = parts.filter((part) => !isWordless(part.text));
    const preset = presetFor(line.role);
    let cancelled = false;
    // 멈춤(일시정지·배경)이 끊은 재생은 끝난 것으로 돌아온다 — 정리(cleanup)보다 먼저 와도 남은 조각·대체 목소리·넘김을 하지
    // 않는다. 이어서가 그 줄을 처음부터 같은 목소리로 다시 읽는다(SOMA-1062).
    const stale = () => {
      const now = runRef.current;
      return cancelled || !mounted.current || !now || now.status !== 'partner' || now.index !== from;
    };
    const finish = () => {
      if (stale()) return;
      if (holdRef.current) deferredRef.current = { kind: 'advance', from };
      else goNext(from);
    };
    // 「...」처럼 소리 낼 글자가 없는 상대 줄은 목소리 없이 잠깐 쉬었다 넘긴다(SOMA-962). 글로 보기는 그대로 버튼을 기다리고,
    // 예시 대본은 줄마다 녹음된 소리가 있어 그대로 튼다.
    if (engine !== 'text_only' && engine !== 'example' && voiced.length === 0) {
      const pause = setTimeout(finish, beatMs(parts.map((part) => part.text)));
      return () => {
        cancelled = true;
        clearTimeout(pause);
      };
    }
    // 저장해 둔 소리를 틀지 못하면(재생 실패·시작 안 됨) 그 파일을 지우고 이 줄은 기기 목소리로 읽는다(SOMA-906).
    // 지운 파일은 다음에 다시 받거나 만든다. 기기 목소리도 없으면 그대로 다음 줄로 넘어간다.
    const playSaved = async (uri: string, readInstead: () => Promise<void>) => {
      try {
        await tts.play(uri);
        return;
      } catch (e) {
        // 원인을 가르려고 어느 경우인지·문구·앱이 화면 밖이었는지·직전 마이크 실패를 싣는다(SOMA-1062).
        const micFailed = micFailedAt.current;
        logEvent('reading_line_voice_failed', {
          engine,
          kind: voiceErrorKind(e),
          ...playbackFailureFields(e),
          app_state: String(AppState.currentState),
          ...(micFailed !== null ? { mic_failed_ms_ago: Date.now() - micFailed } : {}),
        });
        tts.discardSpeechFile(uri);
        // 지운 파일을 큐가 기억하면 같은 대사가 다시 나올 때 또 꺼내 틀다 실패한다(11/5 문의).
        speechQueue.current?.forget(uri);
      }
      if (stale()) return;
      await readInstead();
    };
    // 소리 낼 길이 없으면 그 줄을 글로 보이고 버튼을 기다린다 — 소리 없이 넘기면 대사가 씹힌 것처럼 들린다(11/5 문의).
    let waitForTap = false;
    const showAsText = () => {
      waitForTap = true;
      setLineEngine('text_only');
    };
    const readWithDeviceVoice = async (read: () => Promise<void>) => {
      if (!deviceVoiceRef.current) {
        showAsText();
        return;
      }
      setLineEngine('device_voice');
      await read();
    };
    /**
     * 서버 음성을 못 쓴 줄(받지 못함·틀지 못함) — 앱 목소리가 이미 준비돼 있으면 같은 프리셋으로 읽어 그 배역 목소리가 중간에
     * 바뀌지 않게 한다(SOMA-937, Play 리뷰 「한 캐릭터를 중간중간 다른 성우가 읽음」). 준비돼 있지 않을 때만 기기 기본 목소리다.
     * 어느 쪽으로 갔는지 남긴다. 앱 목소리로 읽었으면 true.
     */
    const readWithAppVoice = async (text: string, lang: string | undefined, reason: 'missing' | 'play_failed'): Promise<boolean> => {
      const to = tts.isReady() ? 'supertonic' : deviceVoiceRef.current ? 'device_voice' : 'text_only';
      logEvent('reading_line_voice_fallback', { engine, to, reason });
      if (to !== 'supertonic') return false;
      setLineEngine('supertonic');
      await tts.speak(text, preset, { scriptId: script?.id, lang });
      return true;
    };
    let at = 0;
    void (async () => {
      try {
        if (engine === 'text_only') {
          setLineEngine('text_only'); // 글로 보기 — 버튼으로 넘긴다
          return;
        }
        if (engine === 'example') {
          // 예시 음성은 줄마다 하나다 — 묶인 대사는 줄마다 차례로 튼다. 음성이 없거나 받지 못했거나 리딩 중 고친 줄은 기기 목소리.
          const example = exampleRef.current;
          for (let i = span.start; i <= span.end; i++) {
            const l = current.lines[i] as DialogueLine;
            const id = current.lineIds[i];
            const usable = !!example && example.audio.lines.has(id) && example.text.get(id) === exampleLineSignature(l);
            const uri = usable ? await exampleLineUri(example!.audio, id).catch(() => null) : null;
            if (stale()) return;
            if (uri) {
              setLineEngine('example');
              await playSaved(uri, () =>
                readWithDeviceVoice(async () => {
                  for (const part of speechParts(l)) {
                    if (stale()) return;
                    if (isWordless(speakableText(part.text))) continue;
                    await speakWithDevice(speakableText(part.text), presetFor(l.role), { locale: speechLocaleFor(part.lang) });
                  }
                }),
              );
              if (waitForTap) return;
              continue;
            }
            if (!deviceVoiceRef.current) {
              setLineEngine('text_only');
              return;
            }
            setLineEngine('device_voice');
            for (const part of speechParts(l)) {
              if (stale()) return;
              if (isWordless(speakableText(part.text))) continue;
              await speakWithDevice(speakableText(part.text), presetFor(l.role), { locale: speechLocaleFor(part.lang) });
            }
          }
          finish();
          return;
        }
        for (; at < voiced.length; at++) {
          const { text, lang } = voiced[at];
          if (stale()) return;
          if (engine === 'device_voice') {
            setLineEngine('device_voice');
            await speakWithDevice(text, preset, { locale: speechLocaleFor(lang) });
            continue;
          }
          // 큐가 아직 못 만든 줄(건너뛰기·앞 줄 실패)은 기기 목소리로 바로 넘기지 않고 이 엔진으로 지금 만든다 — 같은 배역을
          // 다른 목소리가 중간중간 읽지 않게(SOMA-912). 앱 목소리는 아래 tts.speak 가 같은 일을 한다.
          const queue = primeSpeech(from);
          let ready = (await queue?.take({ text, preset, lang })) ?? null;
          if (!ready && engine === 'cloud' && !cancelled && mounted.current) ready = (await queue?.make?.({ text, preset, lang })) ?? null;
          if (stale()) return;
          if (ready) {
            setLineEngine(engine);
            await playSaved(ready, async () => {
              if (engine === 'cloud' && (await readWithAppVoice(text, lang, 'play_failed'))) return;
              await readWithDeviceVoice(() => speakWithDevice(text, preset, { locale: speechLocaleFor(lang) }));
            });
            if (waitForTap) return;
          } else if (engine === 'supertonic') {
            setLineEngine('supertonic');
            await tts.speak(text, preset, { scriptId: script?.id, lang });
          } else {
            // 서버 음성을 못 받은 줄 — 앱 목소리가 준비돼 있으면 그것으로(SOMA-937), 아니면 기기 기본 목소리로 읽고 회차에서
            // 처음일 때 알린다. 기기 음성도 없으면 글로 보기.
            if (await readWithAppVoice(text, lang, 'missing')) continue;
            if (stale()) return;
            if (!deviceVoiceRef.current) {
              setLineEngine('text_only');
              return;
            }
            setLineEngine('device_voice');
            if (!cloudFallbackNoticed.current) {
              cloudFallbackNoticed.current = true;
              flash({ kind: 'cloud_fallback' });
            }
            await speakWithDevice(text, preset, { locale: speechLocaleFor(lang) });
          }
        }
      } catch (e) {
        // 앱 목소리로 못 읽은 줄은 남은 조각을 기기 목소리로 읽고, 기기 목소리도 없으면 글로 보이고 버튼을 기다린다 —
        // 기록만 남기고 넘기면 그 대사가 씹혔다(11/5 문의 「인원이 많은 대본에서 한 줄이 씹힘」).
        const to = deviceVoiceRef.current ? 'device_voice' : 'text_only';
        logEvent('reading_line_voice_failed', { engine, kind: voiceErrorKind(e), to });
        if (stale()) return;
        if (to === 'text_only') {
          showAsText();
          return;
        }
        setLineEngine('device_voice');
        try {
          for (const { text, lang } of voiced.slice(at)) {
            if (stale()) return;
            await speakWithDevice(text, preset, { locale: speechLocaleFor(lang) });
          }
        } catch {
          // 기기 목소리마저 못 읽으면 다음 줄로 넘긴다.
        }
      }
      if (waitForTap) return;
      finish();
    })();
    return () => {
      cancelled = true;
      setLineEngine(null);
      tts.stop();
      stopDeviceVoice();
    };
  }, [phase.kind, turnGated, run?.index, run?.status, engine, goNext, presetFor, primeSpeech, script?.id, flash]);

  // ── 내 차례: 마이크(침묵 감지)와 STT ─────────────────────────────────────────
  /**
   * 내 차례를 끝낸다(침묵·[다음]) — 그때까지의 녹음을 거둔 뒤 넘긴다.
   *
   * 손으로 누른 [다음]도 줄을 먼저 넘기지 않는다(11/27 검토). 넘기면 ① 줄이 바뀌며 내 차례 효과의 정리가 인식기를 abort 해
   * 마무리 중인 받아쓰기와 녹음 조각을 버리고, ② 줄 넘김의 진행 저장(line_results)에 그 줄의 받아쓴 글이 빠지며(마지막 줄이면
   * 완료 판정도), ③ 상대 목소리가 인식기의 iOS 오디오 세션이 재생으로 돌아오기(restorePlaybackAudio) 전에 시작된다.
   * 대신 닫는 동안 [다음]을 「넘기는 중」으로 보여 눌린 것을 알린다(closingTurn).
   */
  const endMyTurn = useCallback(
    async (from: number) => {
      const cur = runRef.current;
      if (!cur || !session || cur.index !== from || cur.status !== 'mine' || turnClosing.current) return;
      turnClosing.current = true;
      setTurnDone(true);
      // 빨리 닫히는 대부분의 차례에서 버튼이 깜빡이지 않게, 닫기가 잠깐(CLOSING_LABEL_DELAY_MS) 넘게 걸릴 때만 「넘기는 중」을 보인다.
      const closingLabel = setTimeout(() => {
        if (mounted.current) setClosingTurn(true);
      }, CLOSING_LABEL_DELAY_MS);
      try {
        // 받아쓰기 마무리·마이크 정지가 늦거나 실패해도 [다음]은 정한 시간 안에 넘어간다(11/2 QA). 녹음 올리기는 원래 뒤에서 한다.
        const text = sttActive.current ? await settleWithin(stt.finish(), STT_FINISH_MAX_MS, '') : '';
        await settleWithin(endTurnRecording(cur.lineIds[cur.index], text), MIC_STOP_MAX_MS, null);
        sttActive.current = false;
        setListening(false);
        const now = runRef.current;
        if (!now || now.index !== from) return;
        if (text.trim()) commit(recordSaid(now, text));
        goNext(from);
      } finally {
        clearTimeout(closingLabel);
        if (mounted.current) setClosingTurn(false);
      }
    },
    [session, stt, commit, goNext, endTurnRecording],
  );
  const endMyTurnRef = useRef(endMyTurn);
  endMyTurnRef.current = endMyTurn;

  /** 자동 넘김을 다시 켠다. 멈춘 동안 미뤄 둔 넘김은 지금 하고, 내 차례였으면 침묵을 한 번 더 잰 뒤 넘긴다. */
  const releaseHold = useCallback(() => {
    holdRef.current = null;
    setPhase((p) => (p.kind === 'running' ? { kind: 'running', hold: null } : p));
    const deferred = deferredRef.current;
    deferredRef.current = null;
    if (!deferred || runRef.current?.status === 'paused') return;
    if (deferred.kind === 'advance') goNext(deferred.from);
    else deferredTimer.current = setTimeout(() => void endMyTurnRef.current(deferred.from), currentVad().silenceMs);
  }, [goNext]);

  useEffect(() => {
    if (monologue || phase.kind !== 'running' || turnGated || !run || run.status !== 'mine' || !session) return;
    const from = run.index;
    if (cueTurnAt.current === from) {
      cueTurnAt.current = null;
      cueMyTurn();
    }
    const span = turnSpan(run);
    const turnText = run.lines.slice(span.start, span.end + 1).map((l) => l.text).join(' ');
    setAid('none');
    setSaid('');
    saidRef.current = '';
    setTurnNote(null);
    setTurnDone(false);
    // 차례를 (다시) 열면 긴 대사는 첫 문장부터다 — [이전]·지나간 대사 누르기·이어서는 같은 줄을 처음부터 다시 한다(SOMA-1298).
    resetLongLine();
    // 「...」처럼 소리 낼 글자가 없는 내 줄은 쉬는 줄이다(SOMA-962, 리딩 평가 「...만 있으면 지문으로 인식했으면」).
    // 침묵을 재려면 먼저 소리가 나야 해서, 말없이 있으면 줄이 넘어가지 않았다. 마이크·받아쓰기를 켜지 않고 잠깐 보여 준 뒤
    // 넘긴다. [다음]으로 넘기는 회차는 지금처럼 버튼을 기다린다.
    if (session.advance === 'silence' && isWordless(turnText)) {
      turnClosing.current = false;
      recordingClosed.current = true;
      const pause = setTimeout(() => {
        if (holdRef.current) deferredRef.current = { kind: 'advance', from };
        else goNext(from);
      }, beatMs([turnText]));
      return () => clearTimeout(pause);
    }
    let cancelled = false;
    // 인식기가 스스로 멈춘 뒤에는 받아쓴 글이 더 늘지 않는다 — 90% 대조를 기다리면 줄이 멈추므로 침묵만으로 넘긴다.
    let sttStopped = false;
    const sttGaveUp = () => sttStopped || stt.failed() || !saidRef.current.trim();
    // 말 끝에 받아쓴 글이 모자라 넘기지 않았다. 인식기의 마지막 결과는 말 끝보다 늦게 오기도 해서(SOMA-646), 그 뒤에
    // 글이 기준을 넘으면 다시 소리가 나지 않아도 넘긴다. 이 표시가 없으면 조용한 채로 줄이 멈췄다(SOMA-804).
    let shortAtEnd = false;
    let lateTimer: ReturnType<typeof setTimeout> | null = null;
    const clearLate = () => {
      if (lateTimer) clearTimeout(lateTimer);
      lateTimer = null;
    };
    const advanceNow = () => {
      if (holdRef.current) deferredRef.current = { kind: 'end_turn', from };
      else void endMyTurn(from);
    };
    /** 늦게 온 글로 넘기기 전에 조금 기다린다. 그사이 글이 더 오면(다시 말하는 중) 처음부터 다시 잰다. */
    const armLate = (ms: number) => {
      clearLate();
      lateTimer = setTimeout(() => {
        lateTimer = null;
        if (cancelled || !shortAtEnd) return;
        shortAtEnd = false;
        logAdvance('advance_late', { line: from, chars: saidRef.current.length });
        advanceNow();
      }, ms);
    };
    // 말 끝(speech_end)이 오지 않아도 글이 기준을 넘긴 채 한동안 새 글이 없으면 넘긴다(11/27). 침묵 넘김 회차의 unmatched
    // 6,514줄 중 3,946줄은 글이 90% 넘게 찼는데 말 끝이 안 잡혀(잡음 등) 손으로 넘겼다. 대사 중간의 사이는 글이 기준에
    // 못 미쳐 걸리지 않는다(0.7 로 낮췄다가 「말하는 중에 넘어간다」로 되돌린 11/5). 받아쓰기 있는 침묵 넘김에서만 건다.
    let stableTimer: ReturnType<typeof setTimeout> | null = null;
    const clearStable = () => {
      if (stableTimer) clearTimeout(stableTimer);
      stableTimer = null;
    };
    /** 새 글이 올 때마다 처음부터 잰다. 기준에 못 미치거나 꺼져 있으면(0) 걸지 않는다. 끝까지 말했으면 더 빨리 넘긴다(SOMA-1421). */
    const armStable = () => {
      clearStable();
      if (session.advance !== 'silence' || !sttActive.current || turnClosing.current) return;
      const ms = fullAdvanceDelay(turnText, saidRef.current);
      if (ms === null) return;
      const isFull = ms < getAppConfig().reading.stableAdvanceMs;
      stableTimer = setTimeout(() => {
        stableTimer = null;
        // 말 끝·늦은 넘김이 먼저 넘겼거나(turnClosing) 시트를 연 동안 이미 미뤄 뒀으면 두 번 넘기지 않는다.
        if (cancelled || turnClosing.current || deferredRef.current) return;
        shortAtEnd = false;
        clearLate();
        logAdvance(isFull ? 'advance_full' : 'advance_stable', {
          line: from,
          chars: saidRef.current.length,
          coverage: Math.round(spokenCoverage(turnText, saidRef.current) * 100) / 100,
        });
        advanceNow();
      }, ms);
    };
    const onEvent = (event: VadEvent) => {
      if (cancelled) return;
      if (event === 'timeout') setTurnNote('silence');
      if (event === 'speech_start') {
        shortAtEnd = false;
        clearLate();
        // 다시 처음부터 잰다(끊지 않는다) — 잡음이 「말 시작」으로 잡히고 말 끝은 끝내 안 오는 차례가 이 보조 넘김의 대상이다.
        // 정말 다시 말하는 중이면 새 중간 결과가 계속 와서 타이머가 계속 밀린다.
        armStable();
      }
      if (event === 'speech_start' && deferredTimer.current) {
        // 시트를 닫은 뒤 다시 말하기 시작했다 — 미뤄 둔 넘김은 버리고 이번 말이 끝나기를 기다린다.
        clearTimeout(deferredTimer.current);
        deferredTimer.current = null;
      }
      if (event === 'speech_end' && session.advance === 'silence') {
        // 받아쓰기가 켜져 있으면 대본 글자 수의 90% 이상 말한 뒤의 침묵만 넘긴다 — 대사 중간의 사이에 넘어가지 않게(SOMA-804).
        // 못 미치면 계속 듣는다. 다시 말하고 멈추면 또 잰다. 받아쓰기 없이 음량만 재는 녹음기는 글자를 몰라 예전처럼 넘긴다.
        // 묶인 차례(SOMA-806)는 묶음 줄 전체 글자로 잰다.
        // 인식기가 오류를 냈거나 글을 하나도 못 줬으면 90% 대조는 믿을 수 없다 — 예전처럼 침묵만으로 넘긴다.
        clearLate();
        const short = sttActive.current && !sttGaveUp() && !saidEnough(turnText, saidRef.current);
        logAdvance(short ? 'wait_short' : 'advance', {
          line: from,
          stt: sttActive.current,
          gaveUp: sttGaveUp(),
          chars: saidRef.current.length,
          coverage: Math.round(spokenCoverage(turnText, saidRef.current) * 100) / 100,
          need: getAppConfig().reading.advanceCoverage,
        });
        if (short) {
          shortAtEnd = true;
          return;
        }
        shortAtEnd = false;
        clearStable();
        advanceNow();
      }
    };
    recordingClosed.current = false;
    turnClosing.current = false;
    turnStartedAt.current = Date.now();
    if (handsFree) {
      // 자동 넘김(SOMA-954): 마이크를 열지 않고 고른 시간(기본 2초)만큼 쉰 뒤 넘긴다.
      // 멈춤·나가기·[다음]으로 차례가 바뀌면 아래 정리가 타이머를 끊는다. 시트를 연 동안이면 닫을 때 넘긴다.
      const pauseTimer = setTimeout(() => {
        const cur = runRef.current;
        if (cancelled || !cur || cur.index !== from || cur.status !== 'mine') return;
        setTurnDone(true);
        if (holdRef.current) deferredRef.current = { kind: 'advance', from };
        else goNext(from);
      }, pauseMsFor(pauseSecRef.current));
      return () => {
        cancelled = true;
        clearTimeout(pauseTimer);
        if (deferredTimer.current) clearTimeout(deferredTimer.current);
        deferredTimer.current = null;
        deferredRef.current = null;
      };
    }
    let limitTimer: ReturnType<typeof setTimeout> | null = null;
    void (async () => {
      let opened = false;
      // 녹음이 켜진 회차인데 이 기기의 인식기가 소리를 남기지 못하면 녹음기로 받는다 — 받아쓰기보다 녹음이 먼저다.
      const recordOverStt = !!(session.record && !stt.canPersist());
      if (sttMode?.kind === 'stt' && !recordOverStt) {
        // 받아쓰기는 내 줄의 말로 듣는다(SOMA-751).
        const mine = run.lines[from] as DialogueLine;
        const ok = stt.start(
          {
            onEvent,
            onInterim: (text) => {
              saidRef.current = text;
              setSaid(text);
              followLongLine(run.lineIds[span.start], run.lines.slice(span.start, span.end + 1).map((l) => l.text), text);
              if (shortAtEnd && session.advance === 'silence' && saidEnough(turnText, text)) armLate(getAppConfig().reading.speechEndGraceMs);
              armStable();
            },
            // 인식기가 스스로 끝났거나 오류로 멈추면 음량·말 끝 이벤트도 끊긴다 — 침묵 감지를 마이크로 이어받는다.
            // 이미 말이 끝났는데 글이 모자라 기다리던 중이면, 더 올 글이 없으니 침묵을 한 번 더 잰 뒤 넘긴다.
            onEnd: () => {
              if (cancelled || turnClosing.current || recordingClosed.current) return;
              sttStopped = true;
              logAdvance('stt_end', { line: from, shortAtEnd, chars: saidRef.current.length });
              if (shortAtEnd) armLate(currentVad().silenceMs);
              void mic.start(onEvent);
            },
          },
          { persist: !!session.record, locale: speechLocaleFor(lineLanguage(mine)) },
        );
        sttActive.current = ok;
        opened = ok;
      }
      if (!opened) opened = await mic.start(onEvent);
      if (cancelled) return;
      setListening(opened);
      if (!opened) {
        micFailedAt.current = Date.now();
        setTurnNote('silence'); // 마이크를 못 열었다 — 버튼으로 넘긴다
        return;
      }
      if (session.record) {
        // 180초에 이르면 녹음을 멈추고 현재 줄은 그대로다 — 버튼으로 넘긴다.
        limitTimer = setTimeout(() => {
          const cur = runRef.current;
          if (cancelled || turnClosing.current || !cur || cur.index !== from) return;
          // 한도에서는 줄을 그대로 두고 [다음]을 기다린다 — 걸어 둔 보조·늦은 넘김이 뒤에 줄을 넘기지 않게 끊는다.
          clearStable();
          clearLate();
          turnClosing.current = true;
          setTurnDone(true);
          void (async () => {
            const text = sttActive.current ? await settleWithin(stt.finish(), STT_FINISH_MAX_MS, '') : '';
            await settleWithin(endTurnRecording(cur.lineIds[cur.index], text), MIC_STOP_MAX_MS, null);
            recordingClosed.current = true;
            sttActive.current = false;
            setListening(false);
            setTurnNote('limit');
            const now = runRef.current;
            if (now && now.index === from && text.trim()) commit(recordSaid(now, text));
            // 줄은 그대로라 [다음]으로 넘길 수 있게 푼다.
            if (!cancelled) turnClosing.current = false;
          })();
        }, RECORDING_MAX_MS);
      }
    })();
    return () => {
      cancelled = true;
      clearLate();
      clearStable();
      if (limitTimer) clearTimeout(limitTimer);
      if (deferredTimer.current) clearTimeout(deferredTimer.current);
      deferredTimer.current = null;
      deferredRef.current = null;
      stt.abort();
      sttActive.current = false;
      // 줄이 끝나기 전에 닫히면(일시정지·나가기) 그 소리는 녹음에 들어가지 않는다 — 조각 파일은 지운다.
      void mic.stop().then((r) => {
        if (r?.uri) void deleteDeviceFile(r.uri).catch(() => undefined);
      });
      const leftover = stt.takeRecordingUri();
      if (leftover) void deleteDeviceFile(leftover).catch(() => undefined);
      setListening(false);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [phase.kind, turnGated, run?.index, run?.status, attempt]);

  // ── 독백: 끊지 않고 한 번에 듣는다(SOMA-597) ─────────────────────────────────────
  const monoHeard = () => [monoDone.current, monoPiece.current].filter(Boolean).join(' ');

  /** 받아쓴 글로 읽는 위치를 재 강조를 옮긴다. 판정은 하지 않는다 — 넘김·녹음은 그대로다. */
  const followMonologue = useCallback(() => {
    if (monoPosTimer.current) clearTimeout(monoPosTimer.current);
    const wait = MONO_POSITION_MS - (Date.now() - monoPosAt.current);
    if (wait > 0) {
      monoPosTimer.current = setTimeout(() => followMonologue(), wait);
      return;
    }
    monoPosAt.current = Date.now();
    const cur = runRef.current;
    if (!cur || cur.status !== 'mine' || monoFrom.current === null) return;
    const idx = sentenceIndexes(cur, monoFrom.current);
    const pos = livePosition(idx.map((i) => cur.lines[i].text), monoHeard(), Math.max(0, idx.indexOf(cur.index)));
    if (idx[pos] !== undefined && idx[pos] !== cur.index) commit({ ...cur, index: idx[pos] });
  }, [commit]);

  /** 독백 말풍선 아래 「다음 대사로」(SOMA-934) — 읽는 위치를 다음 말풍선의 첫 대사로 옮긴다. 녹음·받아쓰기는 끊지 않는다. */
  const nextMonoChunk = useCallback(
    (start: number) => {
      const cur = runRef.current;
      if (!cur || cur.status !== 'mine') return;
      let i = start;
      while (i <= cur.endIndex && cur.lines[i]?.type !== 'dialogue') i += 1;
      if (i > cur.endIndex || i <= cur.index) return;
      commit({ ...cur, index: i });
    },
    [commit],
  );

  /** [끝내기] — 녹음을 거두고 받아쓴 글 전체를 문장별로 맞춰 결과를 낸다. 읽는 동안에는 판정하지 않았다. */
  const finishMonologue = useCallback(async () => {
    const cur = runRef.current;
    if (!cur || !session || cur.status !== 'mine' || turnClosing.current) return;
    turnClosing.current = true;
    setTurnDone(true);
    if (monoPosTimer.current) clearTimeout(monoPosTimer.current);
    const text = sttActive.current ? await settleWithin(stt.finish(), STT_FINISH_MAX_MS, '') : '';
    if (text) monoPiece.current = text;
    await settleWithin(endTurnRecording(cur.lineIds[monoPieceAt.current], monoPiece.current), MIC_STOP_MAX_MS, null);
    sttActive.current = false;
    setListening(false);
    const heard = monoHeard();
    monoDone.current = heard;
    monoPiece.current = '';
    const now = runRef.current;
    if (!now || now.status === 'done') return;
    const idx = sentenceIndexes(now, monoFrom.current ?? now.index);
    const result = monologueResults(idx.map((i) => now.lineIds[i]), idx.map((i) => now.lines[i].text), heard);
    setMonoResult(result);
    commit(finishMonologueRun(now, sttModeRef.current?.kind === 'stt' ? result.said : {}));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [session, stt, commit, endTurnRecording]);

  useEffect(() => {
    if (!monologue || phase.kind !== 'running' || tipOpen || !run || run.status !== 'mine' || !session) return;
    const at = run.index;
    if (monoFrom.current === null) monoFrom.current = at;
    monoPieceAt.current = at;
    monoPiece.current = '';
    setTurnDone(false);
    setTurnNote(null);
    setSaid(monoHeard());
    recordingClosed.current = false;
    turnClosing.current = false;
    turnStartedAt.current = Date.now();
    let cancelled = false;
    let limitTimer: ReturnType<typeof setTimeout> | null = null;
    /** 지금 조각을 거두고 지금 문장에서 새 조각을 연다 — 인식기가 스스로 끝났거나(오래 쉼) 녹음 3분. 녹음이 잘리지 않게 바로 다시 듣는다. */
    const rotate = async () => {
      if (cancelled || turnClosing.current) return;
      turnClosing.current = true;
      const text = sttActive.current ? await settleWithin(stt.finish(), STT_FINISH_MAX_MS, '') : '';
      if (text) monoPiece.current = text;
      await settleWithin(endTurnRecording(runRef.current?.lineIds[monoPieceAt.current] ?? '', monoPiece.current), MIC_STOP_MAX_MS, null);
      monoDone.current = monoHeard();
      monoPiece.current = '';
      sttActive.current = false;
      if (!cancelled) setMonoSeq((n) => n + 1);
    };
    void (async () => {
      let opened = false;
      const recordOverStt = !!(session.record && !stt.canPersist());
      if (sttMode?.kind === 'stt' && !recordOverStt) {
        const ok = stt.start(
          {
            // 말이 멈춰도 넘기지 않는다 — 독백의 침묵은 대부분 일부러 쉬는 연기다.
            onEvent: () => undefined,
            onInterim: (text) => {
              monoPiece.current = text;
              setSaid(monoHeard());
              followMonologue();
            },
            onEnd: () => void rotate(),
          },
          { persist: !!session.record, locale: speechLocaleFor(lineLanguage(run.lines[at] as DialogueLine)) },
        );
        sttActive.current = ok;
        opened = ok;
      }
      if (!opened) opened = await mic.start(() => undefined);
      if (!opened) micFailedAt.current = Date.now();
      if (cancelled) return;
      setListening(opened);
      if (opened && session.record) limitTimer = setTimeout(() => void rotate(), RECORDING_MAX_MS);
    })();
    return () => {
      cancelled = true;
      if (limitTimer) clearTimeout(limitTimer);
      if (monoPosTimer.current) clearTimeout(monoPosTimer.current);
      // 일시정지·나가기로 닫히면 받아쓴 글은 남기고(이어서 하면 뒤에 붙는다) 그 조각의 녹음은 버린다 — 보통 줄과 같다.
      if (!turnClosing.current) {
        monoDone.current = monoHeard();
        monoPiece.current = '';
      }
      stt.abort();
      sttActive.current = false;
      void mic.stop().then((r) => {
        if (r?.uri) void deleteDeviceFile(r.uri).catch(() => undefined);
      });
      const leftover = stt.takeRecordingUri();
      if (leftover) void deleteDeviceFile(leftover).catch(() => undefined);
      setListening(false);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [monologue, phase.kind, tipOpen, run?.status, attempt, monoSeq]);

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
    const index = runRef.current?.index;
    const y = index === undefined ? undefined : monoItemY.current[index];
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

  // 독백은 읽는 문장이 보이게 따라 내린다. 「원문 보기」는 그 문장에만 적용된다.
  useEffect(() => {
    if (!monologue || !run) return;
    setAid('none');
    followMonoLine();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [monologue, run?.index]);

  // 긴 대사(SOMA-1298)는 내 차례에 받아쓴 말로 지금 읽는 문장을 옮긴다 — 독백과 같은 글자 맞추기다. 상대 줄은 목소리가 문장 경계를
  // 알려 주지 않아(한 줄을 파일 하나로 만든다) 첫 문장에 두고, 카드를 누르면 다음 문장으로 간다.
  // 받아쓰기 중간 결과마다 부른다. key 는 차례의 첫 줄 id, texts 는 차례에 묶인 줄들의 글.
  const followLongLine = (key: string, texts: string[], heard: string) => {
    const sentences = turnSentences(texts).map((x) => x.text);
    setLongAt((prev) => {
      const from = prev.key === key ? prev.at : 0;
      const at = liveSentence(sentences, heard, from);
      return prev.key === key && prev.at === at ? prev : { key, at };
    });
  };

  // ── 흐른 시간(일시정지 제외) ─────────────────────────────────────────────────
  useEffect(() => {
    if (phase.kind !== 'running' || tipOpen) return;
    const timer = setInterval(() => {
      const cur = runRef.current;
      if (!cur || cur.status === 'paused' || cur.status === 'done') return;
      const next = tickElapsed(cur, 1000);
      runRef.current = next;
      setRun(next);
    }, 1000);
    return () => clearInterval(timer);
  }, [phase.kind, tipOpen]);

  // ── 「내 대사 AI로」(SOMA-1249): 켠 동안 내 줄도 상대 줄처럼 읽고 마이크를 열지 않는다 ─────────────────────
  // 켜면 지금 내 차례도 그 줄부터 앱이 읽는다(닫는 중인 차례는 그대로 마무리). 끄면 지금 읽는 줄은 마저 읽고 다음 내 대사부터 내가 읽는다.
  const toggleAiMine = useCallback(() => {
    const cur = runRef.current;
    if (!cur || cur.status === 'done') return;
    const on = !cur.aiMine;
    const next = setAiMine(cur, on, { keepTurn: turnClosing.current });
    if (next === cur) return;
    commit(next);
    if (on) primeSpeech(next.index);
    logEvent('reading_ai_mine_toggled', { on, at: cur.status, reading_session_id: session?.id ?? '' });
  }, [commit, primeSpeech, session?.id]);

  // ── 멈춤: 위치를 저장한다. 돌아오면 배우가 이어서를 누른다 ─────────────────────────────
  const doPause = useCallback(() => {
    const cur = runRef.current;
    if (!cur || (cur.status !== 'mine' && cur.status !== 'partner')) return;
    tts.stop();
    stopDeviceVoice();
    // 시트가 떠 있는 동안 미뤄 둔 넘김은 버린다 — 이어서는 그 줄을 처음부터 다시 한다.
    deferredRef.current = null;
    if (deferredTimer.current) clearTimeout(deferredTimer.current);
    deferredTimer.current = null;
    const next = pauseRun(cur);
    runRef.current = next;
    setRun(next);
    queueRef.current?.push(progressPayload(next));
  }, []);
  // 배경으로 가면(화면 끔·다른 앱) 어느 회차든 멈춘다 — 리딩 백그라운드 재생은 1.1.1 출시 전에 iOS·안드로이드 모두 뺐다(11/3 사용자 결정).
  // iOS 의 inactive 는 멈추지 않는다 — 권한 창이 만든 inactive 가 권한 응답 뒤 시작한 다음에야 와서 첫 리딩이 멈춘 채 시작했다(SOMA-1052,
  // 시뮬레이터 로그로 확인). 화면 끔·다른 앱은 background 까지 가고, 전화는 소리가 끊겨 onInterrupt 가 멈춘다.
  useEffect(() => {
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'background' && phase.kind === 'running') doPause();
    });
    return () => sub.remove();
  }, [phase.kind, doPause]);
  // 잠금 화면·알림의 [일시정지], 그리고 전화 등으로 소리가 실제로 끊긴 때.
  useEffect(() => {
    const offPause = onReadingLiveEvent('onPause', doPause);
    const offInterrupt = onReadingLiveEvent('onInterrupt', () => {
      const cur = runRef.current;
      if (!cur || (cur.status !== 'mine' && cur.status !== 'partner')) return;
      if (AppState.currentState === 'background') setInterrupted(true);
      doPause();
    });
    return () => {
      offPause();
      offInterrupt();
    };
  }, [doPause]);

  const doResume = () => {
    const cur = runRef.current;
    if (!cur || cur.status !== 'paused') return;
    const next = resumeRun(cur);
    runRef.current = next;
    setRun(next);
    setInterrupted(false);
    setAttempt((a) => a + 1);
  };

  /**
   * 지금 대사 줄을 고친다 — 리딩을 멈추고 대본 전체와 같은 고치기 시트를 연다. 묶인 대사(SOMA-806)면 먼저 고칠 줄을 고른다 —
   * 저장은 줄 단위다. 고르다 닫으면 멈춘 채 둔다(재개로 이어 한다).
   */
  const openLineEdit = () => {
    const cur = runRef.current;
    const line = cur?.lines[cur.index];
    if (!cur || !script || line?.type !== 'dialogue') return;
    editResumes.current = cur.status === 'mine' || cur.status === 'partner';
    doPause();
    const draftOf = (index: number): LineDraft => {
      const target = cur.lines[index] as DialogueLine;
      const characterId = script.characters.find((c) => c.name === target.role)?.id ?? null;
      return { kind: 'dialogue', characterId, text: target.text };
    };
    const { start, end } = turnSpan(cur);
    if (start === end) {
      setEditing({ lineId: cur.lineIds[start], draft: draftOf(start) });
      return;
    }
    // 묶인 대사면 줄 고치기 페이지를 바로 열고, 고칠 줄은 그 안 「고칠 줄」 칩으로 고른다(SOMA-821: 고르기 시트를 없앴다).
    const drafts: Record<string, LineDraft> = {};
    const choices: { lineId: string; text: string }[] = [];
    for (let i = start; i <= end; i++) {
      drafts[cur.lineIds[i]] = draftOf(i);
      choices.push({ lineId: cur.lineIds[i], text: cur.lines[i].text });
    }
    setEditing({ lineId: cur.lineIds[start], draft: drafts[cur.lineIds[start]], choices, drafts });
  };

  /** 시트를 닫으면 고친 대본을 진행에 반영하고, 진행 중이었으면 그 줄부터 이어서 한다. */
  const closeLineEdit = (saved: boolean) => {
    setEditing(null);
    const cur = runRef.current;
    const fresh = getCurrent();
    if (saved && cur && fresh && session) {
      const myRoles = turnRoles(fresh.characters, session.my_character_ids);
      const next = applyLineEdit(cur, { lines: fresh.lines, lineIds: fresh.lineIds, myRoles });
      if (next.status === 'done') {
        commit(next);
        return;
      }
      runRef.current = next;
      setRun(next);
      queueRef.current?.push(progressPayload(next));
    }
    if (editResumes.current) doResume();
  };

  // 고르면 바뀐 값을 저장하고 줄을 접는다 — 접히면서 멈췄던 자동 넘김이 다시 돈다.
  const changeMask = (mode: MaskMode) => {
    setMaskMode(mode);
    void updateCurrent({ maskMode: mode });
    releaseHold();
  };

  const openMaskSheet = () => {
    if (phase.kind !== 'running') return;
    // 눈 버튼을 다시 누르면 접는다. 다른 멈춤(시작 안내·첫 버튼 안내) 중에는 열지 않는다.
    if (phase.hold === 'mask_sheet') {
      releaseHold();
      return;
    }
    if (phase.hold) return;
    holdRef.current = 'mask_sheet';
    setPhase({ kind: 'running', hold: 'mask_sheet' });
  };

  // [시작]을 한 번 누르면 이 기기에서는 다음부터 시작 전 안내를 띄우지 않는다 — 따로 「숨기기」를 고르게 하지 않는다(10/29).
  const closeTip = async () => {
    startedRef.current = true;
    tipHiddenRef.current = true;
    await hideAutoAdvanceTip();
    releaseHold();
  };

  const shouldDiscard = useCallback(
    () =>
      !!ownSession &&
      !discardedRef.current &&
      discardOnExit({
        started: startedRef.current,
        progressSeq: ownSession.progress_seq,
        recordingCount: ownSession.recordings?.length ?? 0,
        closed: phaseKindRef.current === 'closed',
      }),
    [ownSession],
  );

  /** [시작] 전에 나가면 회차를 지운다 — 상세 목록·이어 읽기에 「진행 중 · 0/N」이 쌓이지 않게. 실패해도 나가기는 막지 않는다. */
  const discardIfUnstarted = useCallback(async () => {
    if (!ownSession || !shouldDiscard()) return;
    discardedRef.current = true;
    // 지우기는 기다리지 않는다 — 회차 상세가 다 끝난 뒤 목록을 다시 불러온다(trackLeavingSave).
    trackLeavingSave(deleteSession(ownSession.id));
  }, [ownSession, shouldDiscard]);

  // 버튼이 아닌 길(안드로이드 뒤로 가기·스와이프)로 [시작] 전에 내려가도 회차를 남기지 않는다.
  // SDK 58 에서 beforeRemove 가 빠졌다. removed 는 화면이 내려가고 effect 정리가 끝난 뒤에 오므로 해제를 다음 마이크로태스크로
  // 미룬다(expo-router 안내). 이때는 화면 상태를 바꾸지 않고 ref 만 읽는다. iOS 의 읽은 데까지 저장은 진행 저장 큐 정리가 한다.
  useEffect(() => {
    const unsubscribe = navigation.addListener('removed', () => void discardIfUnstarted());
    return () => queueMicrotask(unsubscribe);
  }, [navigation, discardIfUnstarted]);

  // 새 연습(R8)은 실행 화면으로 바뀌어 있어 replace 하면 상세가 하나 더 쌓인다 — 이미 있는 상세까지 내려간다.
  const exitToDetail = () => {
    void discardIfUnstarted();
    router.dismissTo('/reading/detail');
  };

  // 「나가기」·뒤로 가기는 확인 없이 바로 저장하고 나간다(SOMA-821: 「리딩을 멈출까요?」 시트를 없앴다 — 읽은 데까지는 늘 저장되고,
  // [시작] 전이면 leaveReading 이 회차를 지운다. 저장 안 함 갈래는 그대로다).
  const [exiting, setExiting] = useState(false);
  const onExit = () => leaveReading();
  // 저장은 기다리지 않는다 — 큐에 넣고 바로 넘어가면 화면을 떠난 뒤에도 마저 보낸다(leavingRef). 예전에는 저장이 닿을 때까지
  // 최대 3초를 아무 표시 없이 기다려 버퍼링처럼 보였다.
  const saveOnLeave = () => {
    if (leavingRef.current) return false;
    leavingRef.current = true;
    const cur = runRef.current;
    if (cur && cur.status !== 'done') {
      tts.stop();
      stopDeviceVoice();
      stt.abort();
      void mic.stop();
      if (!shouldDiscard()) {
        const paused = cur.status === 'paused' ? cur : pauseRun(cur);
        runRef.current = paused;
        // 나가는 화면은 멈춤 모양으로 다시 그리지 않는다 — 「나가기」를 누른 그 순간 멈춤 버튼·안내 줄을 새로 끼우면서
        // 화면을 닫으면 안드로이드(Fabric)가 떨어져 나간 화면에 뷰를 넣다가 addViewAt 예외로 앱을 껐다(11/2 폰 QA).
        // 저장은 아래 paused 값으로 하고, 남는 화면 상태는 runRef 로 충분하다.
        const queue = queueRef.current;
        if (queue) {
          queue.push(progressPayload(paused));
          trackLeavingSave(queue.flushed());
        }
      }
    }
    return true;
  };
  saveOnLeaveRef.current = saveOnLeave;
  const leaveReading = () => {
    // 막아 둔 뒤로 가기(usePreventRemove)가 풀린 다음 그림에서 넘어간다.
    if (saveOnLeave()) setExiting(true);
  };
  useEffect(() => {
    if (exiting) exitToDetail();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [exiting]);

  /**
   * 멈춘 채 「그만하기」 — 여기까지로 이번 회차를 끝낸다. 내 대사를 한 줄이라도 읽었으면 연습으로 세고(완료로 보낸다),
   * 한 줄도 못 읽었으면 세지 않고 멈춘 위치만 저장해 다음에 이어 읽게 한다(10/29 정함).
   */
  const stopHere = () => {
    const cur = runRef.current;
    if (!cur || cur.status !== 'paused' || !session) return;
    let next: RunState;
    if (monologue) {
      // 독백은 지금 문장까지만 맞춰 본다 — 아직 안 간 문장을 「빠뜨림」으로 세지 않는다.
      const heard = monoHeard();
      monoDone.current = heard;
      monoPiece.current = '';
      // 아무것도 못 알아들었으면 지금 문장도 읽지 않은 것으로 센다 — 끝 화면과 이어 읽기 카드가 같은 줄 수를 보이게(10/29).
      const upTo = heard.trim() ? cur.index : cur.index - 1;
      const idx = sentenceIndexes(cur, monoFrom.current ?? cur.index).filter((i) => i <= upTo);
      const result = monologueResults(idx.map((i) => cur.lineIds[i]), idx.map((i) => cur.lines[i].text), heard);
      setMonoResult(result);
      const trimmed: RunState = { ...cur, endIndex: Math.max(cur.startIndex - 1, Math.min(cur.endIndex, upTo)) };
      next = finishMonologueRun(trimmed, sttModeRef.current?.kind === 'stt' ? result.said : {});
    } else {
      next = stopRun(cur);
    }
    tts.stop();
    stopDeviceVoice();
    stt.abort();
    void mic.stop();
    stoppedEarlyRef.current = true;
    // 전체 듣기는 내 배역이 없다 — 들은 대사 줄로 센다.
    stopUncountedRef.current = !readingStopCounted(
      listenAll ? readDialogueCount(next.lines, next.startIndex, next.endIndex) : readMyDialogueCount(next.lines, next.startIndex, next.endIndex, next.myRoles),
    );
    // 세지 않는 회차는 끝 화면이 센 마지막 읽은 줄 다음을 저장한다 — 이어 읽기 카드의 「K/N줄」이 끝 화면과 같아진다(10/29).
    // 세는 회차는 commit 이 완료(complete)로 보낸다.
    if (stopUncountedRef.current) queueRef.current?.push(stoppedProgressPayload(cur, next));
    commit(next);
  };
  /** 첫 리딩의 「그만 읽기」 — 읽는 중이면 멈춘 뒤 여기까지로 끝내고 첫 리딩 끝 화면으로 간다(10/29). */
  const firstStop = () => {
    const cur = runRef.current;
    if (!cur || cur.status === 'done') return;
    if (cur.status !== 'paused') doPause();
    firstStoppedRef.current = true;
    stopHere();
  };

  // 목소리를 내려받는(준비하는) 중에 뒤로 가면 안드로이드는 리딩 탭 첫 화면으로 간다(10-27 정함). 내려받기는 화면을 떠나도 이어진다.
  // iOS 는 막지 않고 아래 화면으로 내려간다 — 막으면 밀어서 나가기가 움직이다 취소된 뒤 다시 이동해 부자연스럽다(SOMA-966).
  useWaitExit(phase.kind === 'preparing' && Platform.OS !== 'ios', '/practice?mode=reading');
  // 안드로이드 뒤로 가기도 확인 없이 같은 「저장하고 나가기」로 간다. 나가는 중(exiting)에는 풀어 준다. iOS 는 진행 저장 큐 정리가 저장한다.
  usePreventRemove(Platform.OS !== 'ios' && phase.kind === 'running' && !exiting && run?.status !== 'done', () => leaveReading());

  // 완료 화면이 뜨면 잠깐(DONE_LOCK_MS) 버튼을 막는다.
  useEffect(() => {
    if (phase.kind !== 'done') return;
    setDoneLocked(true);
    const timer = setTimeout(() => setDoneLocked(false), DONE_LOCK_MS);
    return () => clearTimeout(timer);
  }, [phase.kind]);

  /** 리딩 마무리 → 코칭 새 연습. 대본 제목·장면·내 배역을 장면 칸에 채워 넘긴다(SOMA-772). */
  const toCoach = () => {
    const cur = runRef.current;
    if (script && cur) {
      setContinueOrigin({
        kind: 'reading',
        scene: readingCoachScene({ title: script.title, lineIds: cur.lineIds, scenes: script.scenes, startIndex: cur.startIndex, myRoles: config?.myNames ?? [], t }),
      });
    }
    // 연습 탭 대본 단계 ③(코칭 받기) — 이 기기에만 남는다(lib/practice/scene-takes).
    if (script) void markSceneCoached(currentFirstUseOwner(), script.id);
    logEvent('reading_to_coach', { reading_session_id: session?.id ?? '' });
    router.replace({ pathname: '/record-video', params: { mode: 'ai', next: 'upload' } });
  };

  /** @param startLineId 독백 결과의 「여기부터 다시」 — 그 문장부터 구간 끝까지 새 회차(SOMA-597). 없으면 같은 구간. */
  const readAgain = async (startLineId?: string) => {
    if (doneLocked || !script || !session || restarting) return;
    setRestarting(true);
    try {
      const from = startLineId ?? session.start_line_id;
      readAgainRequestIds.current[from] ??= newRequestId();
      const next = await startSession(
        script.id,
        buildStartBody({
          requestId: readAgainRequestIds.current[from],
          myCharacterIds: session.my_character_ids,
          startLineId: from,
          endLineId: session.end_line_id,
          // 다시 읽기도 같은 방식으로 — 자동 넘김(timed)·전체 듣기 회차가 말하기 회차로 바뀌어 마이크를 묻지 않게(11/1 폰 확인).
          advance: session.advance,
          record: session.record,
        }),
      );
      setCurrentSession(next);
      router.replace('/reading/play');
    } catch (e) {
      void alert({ title: t('reading.startFailed'), message: scriptErrorMessage(e) });
    } finally {
      if (mounted.current) setRestarting(false);
    }
  };

  // ── 잠금 화면·알림의 진행(SOMA-802) ─────────────────────────────────────────────
  const holdNow = phase.kind === 'running' ? phase.hold : null;
  const myTurnNow = !!run && (run.status === 'mine' || (run.status === 'paused' && run.resumeTo === 'mine'));
  const chip = turnChip({
    hold: holdNow,
    paused: run?.status === 'paused',
    interrupted,
    myTurn: myTurnNow,
    textOnly: (lineEngine ?? engine) === 'text_only',
    turnDone,
    turnNote,
    listening,
    handsFree,
  });
  // 1초마다 바뀌는 시간은 싣지 않으므로 글이 같으면 네이티브를 다시 부르지 않는다.
  const liveJson = useMemo(() => {
    if (!run || !script) return null;
    const live = liveStateOf({
      run,
      maskMode,
      revealed: myTurnNow && turnDone,
      showOriginal: aid === 'original',
      chipLabel: chip.label,
      scene: sceneLabelAt({ title: script.title, scenes: script.scenes, lineIds: run.lineIds, index: run.index }),
      labelOf: (role) => roleLabel(script.characters, role, t('reading.together')),
    });
    return live && JSON.stringify(live);
  }, [run, script, maskMode, myTurnNow, turnDone, aid, chip.label]);

  // 「내 대사 AI로」를 켜고 끌 때 대사 카드가 짧게(200ms) 바뀐다(SOMA-1249). 동작 줄이기를 켰으면 바로 바뀐다.
  const aiMineOn = !!run?.aiMine;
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
  const liveOn = phase.kind === 'running' && !tipOpen && !!run && run.status !== 'done';
  const liveJsonRef = useRef(liveJson);
  liveJsonRef.current = liveJson;
  // 리딩이 시작되면(앱이 화면에 있을 때 — 안드로이드 14+ 의 마이크 서비스 조건) 띄우고, 끝나거나 화면을 떠나면 내린다.
  useEffect(() => {
    if (!liveOn) return;
    keepReadingInBackground();
    if (liveJsonRef.current) startReadingLive(JSON.parse(liveJsonRef.current), t('reading.liveChannel'));
    return () => stopReadingLive();
  }, [liveOn]);
  useEffect(() => {
    if (liveOn && liveJson) updateReadingLive(JSON.parse(liveJson));
  }, [liveOn, liveJson]);

  // 버튼 줄이 바뀐 순간(일시정지 ↔ 이어서)부터 잠깐 잠근다. 첫 그림(멈춘 채 들어온 이어 하기)은 잠그지 않는다.
  const pausedNow = run?.status === 'paused';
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
  if (!script || !session || !config || !run) {
    return <ReadingNoScript header={t('reading.tabTitle')} onBack={() => router.dismissTo('/practice?mode=reading')} />;
  }

  if (phase.kind === 'need_mic') {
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

  if (phase.kind === 'preparing') {
    const progress = phase.progress;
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

  if (phase.kind === 'voice_failed') {
    const { failure } = phase;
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
            onPress: () => {
              chooseEngine(choosePartnerVoice({ cloud: false, appVoice: false, deviceVoice: deviceVoiceRef.current }));
              startRunning();
            },
          }}
        />
        {dialog}
      </View>
    );
  }

  if (phase.kind === 'voice_unsupported') {
    return (
      <ReadingStatus
        title={t('reading.voiceUnsupportedTitle')}
        body={t('reading.voiceUnsupportedBody')}
        onBack={exitToDetail}
        primary={{
          label: t('reading.continueAnyway'),
          onPress: () => {
            void markAppVoiceNoticed();
            startRunning();
          },
        }}
      />
    );
  }

  if (phase.kind === 'closed') {
    return <ReadingStatus title={phase.message} onBack={exitToDetail} primary={{ label: t('reading.toDetail'), onPress: exitToDetail }} />;
  }

  if (phase.kind === 'done') {
    const completed = !stopUncountedRef.current && readingRunCompleted({
      reachedEnd: true,
      said: run.said,
      priorRecognized: sessionHasRecognized(session),
      recognition: sttMode?.kind ?? null,
    });
    const busy = doneLocked || restarting;
    const roles = listenAll ? t('reading.listenAllRole') : config.myNames.join(', ');
    // 「홈으로 가기」·「다른 대본으로」 — replace 하면 탭 묶음이 하나 더 쌓여 뒤로가기가 엉뚱한 탭으로 가서, 이미 있는 탭까지 내려간다(SOMA-853).
    const goHome = () => router.dismissTo('/(tabs)');
    // 다음 행동 순서(SOMA-1048 D안): 요약 바로 아래 「다른 대본으로」(Button/Text), 아래 고정 바에 「↻ 다시 읽기」(Button/Text-link)와
    // 맨 아래 주 버튼 「홈으로 가기」. 다시 읽기가 있는 끝 상태는 모두 이 규칙을 쓴다.
    const otherScript = <TextButton label={t('reading.otherScript')} onPress={() => router.dismissTo('/practice?mode=reading')} />;
    const readAgainButton = (
      <TextButton
        tone="accent"
        label={t('reading.readAgain')}
        icon={<Feather name="rotate-ccw" size={16} color={palette.blueDeep} />}
        onPress={() => void readAgain()}
        disabled={busy}
        loading={restarting}
        loadingLabel={t('loadingText.preparing')}
      />
    );
    const summary = (line: string, extra?: ReactNode) => (
      <View style={styles.doneSummary}>
        <Text style={styles.doneSummaryText}>{line}</Text>
        {pendingUploads > 0 && <Text style={styles.doneMeta}>{t('reading.recordingPending', { count: pendingUploads })}</Text>}
        {extra}
      </View>
    );
    // 「내일 할 것」·알림 행(SOMA-1234) — 센 회차로 끝난 화면의 요약 상자 안에만 넣는다.
    const nextStep = (
      <ReadingNextStep
        step={pickNextStep({ lines: run.lines, lineIds: run.lineIds, scenes: script.scenes, startIndex: run.startIndex, endIndex: run.endIndex, maskMode, t })}
      />
    );
    const note = (text: string, icon?: 'info' | 'wifi-off') => <InfoBanner body={text} icon={icon} />;
    const rating = completed && <ReadingRating sessionId={session.id} onInputFocus={liftRatingInput} />;
    // 발음 보고서는 녹음한 회차에만 — 자동 넘김·듣기만은 녹음이 없어 「읽은 줄이 없어요」만 나온다(11/2 QA).
    const recorded = !listenAll && !handsFree && session.record !== false;
    const reportRow = completed && recorded ? <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="report" /> : null;
    // 게시판으로 이어 주기(SOMA-1054) — 센 회차에만, 코칭 카드 아래. 회원이 아니면 줄이 그려지지 않는다.
    const communityRows = completed && (
      <CommunityPromptRows
        input={{
          work: script.title,
          role: listenAll ? null : config.myNames.join(', '),
          scene: sceneLabelAt({ title: script.title, scenes: script.scenes, lineIds: run.lineIds, index: run.startIndex }),
        }}
      />
    );

    const firstStopped = firstReading && firstStoppedRef.current;
    if (!completed && !firstStopped) {
      return (
        <>
          <DoneScreen mascot={MASCOT_IMG[NOT_COUNTED_POSE]} mascotMotion="none" title={t('reading.notCountedTitle')} onHome={goHome} homeDisabled={doneLocked} footer={readAgainButton}>
            <View style={styles.doneBody}>
              <View style={styles.doneHead}>
                <Text style={styles.doneDesc}>{t('reading.notCountedBody')}</Text>
                <Text style={styles.doneDesc}>{script.title}</Text>
              </View>
              {summary(`${roles} · ${mmss(run.elapsedMs)}`)}
              {otherScript}
              {ratingCard}
            </View>
          </DoneScreen>
          {dialog}
        </>
      );
    }
    if (firstRunRef.current || firstReading) {
      const total = wrapUpProgress(run.lines, run.endIndex).total;
      // 첫 연습으로 센 회차(끝까지 갔거나 멈췄어도 내 대사를 읽은 회차)면 첫 사용자를 벗어난 것이다. 홈에 가기 전에 여기서
      // 불꽃을 먼저 보여 준다 — 전에는 끝 → 첫 사용자 홈 → 기존 홈 → 불꽃 순서로 바뀌어 어색했다(11/2 폰 QA).
      // 이미 불꽃을 본 계정(마지막으로 본 연속일이 있음)은 홈이 규칙대로 축하한다.
      const homeAfterFirst = async () => {
        if (!completed) return goHome();
        void markFirstUseDone('read');
        const [seen, seenDay] = await Promise.all([readLastSeenStreak(), readLastSeenStreakDay()]);
        if (seen >= 1 && seenDay !== null) return goHome();
        setFirstFlame(celebrationDots(buildRecentActivity([{ created_at: new Date().toISOString() }]).days));
      };
      return (
        <>
          <DoneScreen mascot={MASCOT_IMG[FIRST_DONE_POSE]} mascotMotion={completed ? 'celebrate' : 'none'} title={t(completed && !stoppedEarlyRef.current ? 'reading.firstDoneTitle' : 'reading.firstStopTitle')} scriptName={script.title} onHome={() => void homeAfterFirst()} homeDisabled={doneLocked} footer={readAgainButton}>
            <View style={styles.doneBody}>
              {summary(
                t('reading.firstDoneMeta', { roles, total, count: readDialogueCount(run.lines, run.startIndex, run.endIndex) }),
                completed && !stoppedEarlyRef.current ? nextStep : null,
              )}
              {otherScript}
              {ratingCard}
            </View>
          </DoneScreen>
          {dialog}
          {firstFlame && (
            <StreakCelebrationScreen
              streak={1}
              dots={firstFlame}
              onDone={() => {
                void writeLastSeenStreak(1);
                setFirstFlame(null);
                goHome();
              }}
            />
          )}
        </>
      );
    }
    if (monologue) {
      const compared = sttMode?.kind === 'stt' && !!monoResult;
      const total = monoResult?.rows.length ?? 0;
      // 한 문장도 못 받아썼으면 축하 대신 소리를 못 들었다고 말한다(SOMA-1235, 12/9 폰 QA).
      const noneHeard = compared && total > 0 && monoResult!.missed === total;
      const statusLabel = { read: t('reading.monologueStatusRead'), missed: t('reading.monologueStatusMissed'), different: t('reading.monologueStatusDifferent') };
      return (
        <>
          <DoneScreen mascot={MASCOT_IMG[noneHeard ? NOT_COUNTED_POSE : donePose]} mascotMotion={noneHeard ? 'none' : undefined} title={t(noneHeard ? 'reading.monologueNoneHeardTitle' : 'reading.monologueDoneTitle')} onHome={goHome} homeDisabled={doneLocked} mascotTop scrollRef={doneScrollRef} footer={<>{reportRow}{readAgainButton}</>}>
            <View style={styles.doneBody}>
              <View style={styles.doneHead}>
                {compared && (
                  <Text style={styles.doneDesc}>
                    {monoResult!.missed > 0 ? t('reading.monologueMissed', { total, count: monoResult!.missed }) : t('reading.monologueAllRead', { total })}
                  </Text>
                )}
                <Text style={styles.doneDesc}>{script.title}</Text>
              </View>
              {summary(`${roles} · ${mmss(run.elapsedMs)}`, completed ? nextStep : null)}
              {otherScript}
              {completed && (
                <>
                  <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="coach" />
                  <Button
                    size="md"
                    label={t('reading.recordForCoach')}
                    icon={<Feather name="video" size={16} color={palette.onAccent} />}
                    onPress={toCoach}
                    disabled={doneLocked}
                    style={styles.doneCoach}
                  />
                </>
              )}
              {communityRows}
              {!compared ? (
                note(t('reading.noSttNote'), 'info')
              ) : (
                <View style={styles.resultCard}>
                  {monoResult!.rows.map((r, k) =>
                    r.status === 'missed' ? (
                      <Pressable
                        key={r.lineId}
                        style={[styles.monoRow, k < total - 1 && styles.monoDivider]}
                        onPress={() => void readAgain(r.lineId)}
                        disabled={busy}
                        accessibilityRole="button"
                        ph-label="reading_monologue_retry_from">
                        <Text style={styles.monoRowText}>{`${k + 1}. ${r.text}`}</Text>
                        <Text style={styles.monoTagMissed}>{`${statusLabel.missed} · ${t('reading.monologueRetryFrom')}`}</Text>
                      </Pressable>
                    ) : (
                      <View key={r.lineId} style={[styles.monoRow, k < total - 1 && styles.monoDivider]}>
                        <Text style={styles.monoRowText}>{`${k + 1}. ${r.text}`}</Text>
                        <Text style={styles.monoTag}>{statusLabel[r.status]}</Text>
                      </View>
                    ),
                  )}
                </View>
              )}
              {rating}
              {ratingCard}
              {completed && <InviteShareRow />}
            </View>
          </DoneScreen>
          {dialog}
        </>
      );
    }
    const readCount = readDialogueCount(run.lines, run.startIndex, run.endIndex);
    const wholeScript = coversWholeScript(run.lines, run.startIndex, run.endIndex);
    // 전체 듣기·핸즈프리는 말하지 않았으니 비교하지 않는다.
    const listened = listenAll || handsFree;
    const compared = sttMode?.kind === 'stt' && !listened;
    const textOf = (lineId: string) => run.lines[run.lineIds.indexOf(lineId)]?.text ?? '';
    return (
      <>
        <DoneScreen mascot={MASCOT_IMG[donePose]} title={t('reading.completeTitle')} scriptName={script.title} onHome={goHome} homeDisabled={doneLocked} mascotTop scrollRef={doneScrollRef} footer={<>{reportRow}{readAgainButton}</>}>
          <View style={styles.doneBody}>
            {summary(t('reading.doneLineStats', { roles, count: readCount, time: mmss(run.elapsedMs) }), completed ? nextStep : null)}
            {!wholeScript && <Text style={styles.doneMeta}>{t('reading.donePartialNote')}</Text>}
            {otherScript}
            {completed && !listened && <ReadingAfterCard sessionId={session.id} ready={pendingUploads === 0} part="coach" />}
            {communityRows}
            {listened ? (
              note(t('reading.listenDoneNote'), 'info')
            ) : !compared ? (
              note(t('reading.noSttNote'), 'info')
            ) : different.kind === 'waiting' ? (
              note(t('reading.differentWaiting'))
            ) : different.kind === 'later' ? (
              note(t('reading.differentLater'), 'wifi-off')
            ) : different.kind === 'ready' && different.lines.length > 0 ? (
              <View style={styles.resultCard}>
                <View style={styles.diffHead}>
                  <Text style={styles.diffTitle}>{t('reading.differentTitle')}</Text>
                  <Text style={styles.diffCount}>{t('reading.differentCount', { count: different.lines.length })}</Text>
                </View>
                {different.lines.slice(0, 2).map((d) => (
                  <View key={d.line_id} style={styles.diffRow}>
                    <Text style={styles.doneMeta}>{t('reading.lineNo', { n: d.dialogue_no })}</Text>
                    <DiffText text={textOf(d.line_id)} different={d} />
                  </View>
                ))}
                <TextButton tone="accent" label={t('reading.seeAll')} onPress={() => router.push('/reading/diff')} />
              </View>
            ) : null}
            {rating}
            {ratingCard}
            {/* 친구 초대(SOMA-865) — 센 회차로 끝났을 때만. 서버가 기능을 닫아 두었으면 그리지 않는다. */}
            {completed && <InviteShareRow />}
          </View>
        </DoneScreen>
        {dialog}
      </>
    );
  }

  // running
  const hold = phase.hold;
  const line = run.lines[run.index];
  const isDialogue = !!line && line.type === 'dialogue';
  const myTurn = myTurnNow;
  const paused = run.status === 'paused';
  const mineOf = (l: ScriptLine) => l.type === 'dialogue' && run.myRoles.includes(l.role);
  /** 내 배역 줄을 「내 대사 AI로」로 앱이 읽는 중(SOMA-1249). */
  const aiReading = aiReadsCurrent(run);
  // 전체 듣기·독백·상대 대사가 없는 회차에는 두지 않는다(상대역 목소리를 준비하지 않는다).
  const aiMineAvailable = !listenAll && !monologue && hasPartnerLines;
  const hiddenOf = (l: ScriptLine) => isHidden({ maskMode, line: l, isMine: mineOf(l) });
  // 내 차례를 끝냈으면 가린 내 대사도 원문으로 펼친다(SOMA-785). 말하기 전에는 가린 그대로다.
  const revealed = myTurn && turnDone;
  const currentText = line ? shownText(line.text, hiddenOf(line) && !revealed, aid) : null;
  const labelOf = (role: string) => roleLabel(script.characters, role, t('reading.together'));
  const saidOf = (lineId: string) => (sttMode?.kind === 'stt' ? run.said[lineId] : undefined);
  const masking = maskMode !== 'none';

  const coachElement = coachMark ? (
    <ReadingCoachMark
      label={t('reading.coachLabel')}
      text={t(COACH_TEXT[coachMark])}
      onClose={() => finishCoachMark(coachMark)}
    />
  ) : null;

  const hint = paused ? t(interrupted ? 'reading.interruptedBody' : handsFree || listenAll ? 'reading.pausedBodyListen' : 'reading.pausedBody') : myTurn && turnNote === 'silence' ? t('reading.silenceHint') : myTurn && turnNote === 'limit' ? t('reading.limitHint') : null;


  // 지나간 줄은 같은 배역 묶음(SOMA-806)마다 하나로 쌓는다. 독백은 문장 목록이 지금 카드 안에 다 있어 위로 쌓지 않는다(pen c1MiZ).
  const past: { key: string; index: number; lines: { id: string; line: ScriptLine }[] }[] = [];
  if (!monologue) {
    for (const g of lineGroups(run.lines, { monologue, maxLines: run.chunkLines })) {
      const start = Math.max(g.start, run.startIndex);
      const end = Math.min(g.end, (beatOn ? beatLines[0] : inlineDirections.length > 0 ? inlineDirections[0] : run.index) - 1, run.endIndex);
      if (start > end) continue;
      const lines = run.lines.slice(start, end + 1).map((l, k) => ({ id: run.lineIds[start + k], line: l }));
      past.push({ key: run.lineIds[start], index: start, lines });
    }
  }
  // 첫 대사 앞 지문(구간 밖, 무대·인물 소개) — 시작 멈춤 동안은 카드에 있고, 그 밖에는 기록 맨 위에 둔다(SOMA-937).
  const leadLines = monologue ? [] : directionsBefore(run.lines, run.startIndex).filter((i) => !beatLines.includes(i));
  // 지금 차례의 나머지 줄 — 묶인 대사는 한 카드에 줄마다 이어 보인다. 「첫 단어」는 첫 줄에만, 「원문 보기」는 묶음 전체에 적용된다.
  const span = turnSpan(run);
  const restLines = isDialogue && !monologue ? run.lines.slice(span.start + 1, span.end + 1) : [];
  // 긴 대사(SOMA-1298, pen soma-121/1045 B안) — 대사를 통째로 펼친 카드가 대사 영역의 60%를 넘으면 카드 높이를 묶고 지금 읽는
  // 문장만 크게 보인다. 묶인 줄들의 문장을 이어 한 창에 두고, 「첫 단어」는 첫 문장에만, 「원문 보기」는 전부에 적용된다.
  const turnKey = isDialogue ? run.lineIds[span.start] : '';
  const lineLong = isDialogue && !monologue && !beatOn && isLongLine(lineBodyH + headH + (inlineDirections.length > 0 ? inlineDirH : 0) + CARD_CHROME, areaH);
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
  const longNow = longAt.key === turnKey ? Math.min(longAt.at, Math.max(0, longItems.length - 1)) : 0;
  const nextLongSentence = () => setLongAt({ key: turnKey, at: nextSentence(longNow, longItems.length) });
  const onHeadLayout = (e: LayoutChangeEvent) => setHeadH(Math.round(e.nativeEvent.layout.height));
  // 지금 차례 대사를 통째로 — 짧은 대사는 이것을 그대로 보이고, 긴 대사 판정은 이것의 높이로 한다.
  const lineBody = !line ? null : (
    <>
      {currentText === null ? (
        <HiddenBars text={line.text} tone="current" />
      ) : aid === 'first_word' && hiddenOf(line) && !revealed ? (
        <View style={styles.firstWordRow}>
          <Text style={styles.lineText}>{currentText}</Text>
          <View style={styles.firstWordRest}>
            <HiddenBars text={line.text.trim().slice(currentText.length)} tone="current" />
          </View>
        </View>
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
  const monoNow = monoChunks.findIndex((c) => Math.max(run.index, run.startIndex) <= c.end);
  const monoNext = monoNow >= 0 ? (monoChunks[monoNow + 1] ?? null) : null;
  // 긴 독백 말풍선(SOMA-1298)의 창 — 읽는 문장은 run.index 다(받아쓴 말로 followMonologue 가 옮긴다). 시작 전이면 첫 대사.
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
    if (run.status !== 'mine') return;
    let i = run.index + 1;
    while (i <= end && run.lines[i]?.type !== 'dialogue') i += 1;
    if (i <= end) nextMonoChunk(i);
  };
  const monoCounter = monologue
    ? t('reading.monologueProgress', { n: Math.max(0, monoIndexes.indexOf(run.index)) + 1, total: monoIndexes.length, time: mmss(run.elapsedMs) })
    : null;

  return (
    <View style={[styles.root, { paddingTop: insets.top }]}>
      <View style={styles.topBar}>
        <Pressable style={styles.exitBtn} onPress={onExit} hitSlop={8}>
          <Feather name="x" size={20} color={palette.textSub} />
          <Text style={styles.exitText}>{t('reading.exitLeave')}</Text>
        </Pressable>
        {notice?.kind === 'dropped' ? <Text style={styles.droppedText}>{t('reading.recordingDropped', { count: notice.count })}</Text> : <View />}
        <View style={styles.topRight}>
          <Text style={styles.counter}>{monoCounter ?? formatProgress(run)}</Text>
          {firstReading && phase.kind === 'running' && hold !== 'tip' && run.status !== 'done' && (
            // 첫 리딩은 대본 전체를 읽는다 — 긴 대본도 언제든 여기서 끝내고 첫 리딩 끝 화면으로 간다(10/29).
            <Pressable onPress={firstStop} hitSlop={8} accessibilityRole="button" ph-label="reading_first_stop">
              <Text style={styles.firstStopText}>{t('reading.firstStop')}</Text>
            </Pressable>
          )}
        </View>
      </View>
      <View style={styles.progressTrack}>
        <View style={[styles.progressFill, { width: `${Math.round((progressOf(run).done / Math.max(1, progressOf(run).total)) * 100)}%` }]} />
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
        {/* 지나간 대사를 누르면 그 줄부터 다시 한다(SOMA-785). 탭 기록에 대본 글이 실리지 않게 ph-label 을 붙인다. */}
        {leadLines.map((i) => {
          const l = run.lines[i];
          return <Text key={run.lineIds[i]} style={styles.direction}>{l.type === 'direction' ? directionLabel(l.text) : l.text}</Text>;
        })}
        {past.map(({ key, index, lines }) => {
          const l = lines[0].line;
          if (l.type !== 'dialogue') return <Text key={key} style={styles.direction}>{l.type === 'direction' ? directionLabel(l.text) : l.text}</Text>;
          return (
            <Pressable
              key={key}
              style={({ pressed }) => [styles.pastRow, pressed && styles.pastRowPressed]}
              onPress={() => jumpBack(index)}
              accessibilityRole="button"
              ph-label="reading_play_jump">
              <Text style={styles.pastRole}>{labelOf(l.role)}</Text>
              {/* 지금 줄보다 앞의 대사는 가리지 않는다(SOMA-802, 10/22 결정). 가린 내 대사는 말한 것과 함께 펼친다. */}
              {lines.map(({ id, line: g }) =>
                mineOf(g) && masking ? (
                  <SpokenText key={id} text={g.text} said={saidOf(id)} />
                ) : (
                  <Text key={id} style={styles.pastText}>{g.text}</Text>
                ),
              )}
            </Pressable>
          );
        })}

        {coachMark !== 'next' && coachElement}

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
                  <Text style={[styles.cardRole, styles.cardRoleMine]}>{t('reading.monologueRole', { role: config.myNames.join(', ') })}</Text>
                  <View style={styles.cardHeadRight}>
                    <View style={styles.chip}>
                      {hold === 'tip' || paused || !listening ? (
                        <Feather name={paused ? 'pause' : 'mic'} size={14} color={palette.blueDeep} />
                      ) : (
                        <ListeningBars />
                      )}
                      <Text style={[styles.chipText, styles.chipTextMine]}>
                        {hold === 'tip' ? t('reading.chipBeforeStart') : paused ? t('reading.pause') : listening ? t('reading.monologueRecording') : t('reading.chipMicOpening')}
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
                    follows={sttMode?.kind === 'stt'}
                    fade={palette.blueSoft}
                    onNext={() => nextMonoSentence(c.end)}
                  />
                ) : (
                  run.lines.slice(c.start, c.end + 1).map((l, k) => {
                    const i = c.start + k;
                    if (l.type !== 'dialogue') return <Text key={run.lineIds[i]} style={styles.direction}>{l.type === 'direction' ? directionLabel(l.text) : l.text}</Text>;
                    const now = i === run.index;
                    return (
                      <View
                        key={run.lineIds[i]}
                        onLayout={(e) => {
                          monoItemY.current[i] = e.nativeEvent.layout.y;
                          if (current && i === runRef.current?.index) followMonoLine();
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
                    <Pressable style={styles.aidPill} onPress={() => setAid('original')}>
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
                      if (l.type !== 'dialogue') return <Text key={run.lineIds[i]} style={styles.direction}>{l.type === 'direction' ? directionLabel(l.text) : l.text}</Text>;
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
            {inlineDirections.length > 0 && (
              // 내 대사 바로 앞 지문(SOMA-1421) — 멈추지 않고 내 카드 머리 아래에 같이 보인다.
              <View testID="reading-inline-direction" onLayout={(e) => setInlineDirH(Math.round(e.nativeEvent.layout.height))}>
                {inlineDirections.map((i) => {
                  const l = run.lines[i];
                  return (
                    <Text key={run.lineIds[i]} style={l.type === 'scene' ? styles.beatScene : styles.inlineDirection}>
                      {l.text}
                    </Text>
                  );
                })}
              </View>
            )}
            {lineLong ? (
              <SentenceWindow
                scrollRef={longScrollRef}
                items={longItems}
                current={longNow}
                follows={myTurn && sttMode?.kind === 'stt'}
                fade={myTurn ? palette.blueSoft : palette.bgSoft}
                onNext={nextLongSentence}
              />
            ) : (
              lineBody
            )}
            {myTurn && hiddenOf(line) && !revealed && aid !== 'original' && (
              <View style={styles.aidRow}>
                {aid === 'none' && (
                  <Pressable style={styles.aidPill} onPress={() => setAid('first_word')}>
                    <Feather name="type" size={14} color={palette.blueDeep} />
                    <Text style={styles.aidText}>{t('reading.firstWord')}</Text>
                  </Pressable>
                )}
                <Pressable style={styles.aidPill} onPress={() => setAid('original')}>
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

        {!monologue && isDialogue && myTurn && !beatOn && !handsFree && sttMode?.kind === 'stt' && (
          <View style={styles.saidBox}>
            <Text style={styles.saidLabel}>{t('reading.saidLabel')}</Text>
            <Text style={styles.saidText}>{said || t('reading.noSpeechYet')}</Text>
          </View>
        )}
      </ScrollView>

      {/* 독백은 받아쓴 글이 끝까지 쌓여 스크롤 끝에 두면 길어지다 버튼 줄에 잘렸다 — 버튼 줄 바로 위에 고정하고 최근 두 줄만 보인다(SOMA-934). */}
      {monologue && isDialogue && myTurn && sttMode?.kind === 'stt' && (
        <View style={[styles.saidBox, styles.monoSaidBar]}>
          <Text style={styles.saidLabel}>{t('reading.saidLabel')}</Text>
          <Text style={styles.saidText} numberOfLines={2} ellipsizeMode="head">
            {said || t('reading.noSpeechYet')}
          </Text>
        </View>
      )}

      {!!hint && <Text style={styles.hint}>{hint}</Text>}
      {coachMark === 'next' && <View style={styles.coachAboveControls}>{coachElement}</View>}

      {/* 시작 전에는 아래 버튼 줄을 숨기되 자리는 남긴다 — 빼 버리면 대사 카드가 폰 아래 버튼 줄 밑으로 내려가 잘렸다(10/26). */}
      <>
      {aiMineAvailable && hold !== 'tip' && (
        <View style={styles.aiMineRow}>
          <Chip
            size="sm"
            role="checkbox"
            label={t('reading.aiMine')}
            selected={!!run.aiMine}
            onPress={toggleAiMine}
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
        <Pressable style={[styles.eyeBtn, masking && styles.eyeBtnOn]} onPress={openMaskSheet} hitSlop={4} accessibilityRole="button" accessibilityLabel={t('reading.maskSheetTitle')} ph-label="reading_play_mask">
          <Feather name={masking ? 'eye-off' : 'eye'} size={20} color={masking ? palette.blueDeep : palette.textSub} />
          {masking && <View style={styles.eyeDot} />}
        </Pressable>
        {paused ? (
          <>
            {/* 일시정지를 누른 자리에는 「이어서」가 온다 — 「그만하기」가 그 자리에 오면 잘못 눌러 끝내기 쉬웠다(SOMA-1119). */}
            <Button key="resume" style={styles.ctrl} onPress={doResume} label={t('reading.resume')} icon={<Feather name="play" size={16} color={palette.onAccent} />} />
            <Button
              key="stop"
              variant="secondary"
              style={styles.ctrl}
              onPress={stopHere}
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
                onPress={goBack}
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
              loading={!monologue && myTurn && closingTurn}
              loadingLabel={t('reading.nextClosing')}
              onPress={() => {
                if (tooSoonAfterLineChange(lineShownAt.current)) return;
                if (monoNext) nextMonoChunk(monoNext.start);
                else if (monologue) void finishMonologue();
                else if (beatOn) setBeatDoneAt(run.index);
                else if (myTurn) void endMyTurn(run.index);
                else goNext(run.index);
              }}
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
          <PrimaryButton label={t('reading.start')} onPress={() => void closeTip()} style={styles.startButton} />
        </View>
      )}

      {/* 토스트는 화면 아래 한 곳 — 아래 버튼 줄(위 12 · 높이 48 · 아래 안전영역+12) 위 12. */}
      {notice?.kind === 'cloud_fallback' && <Toast icon="info" message={t('reading.cloudFallbackToast')} bottom={insets.bottom + 84} />}
      {notice?.kind === 'jump' && <Toast icon="info" message={t('reading.jumpToast', { text: notice.text })} bottom={insets.bottom + 84} />}

      {script && (
        <>
        <LineEditSheet
          scriptId={script.id}
          lineId={editing?.lineId ?? null}
          original={editing?.draft ?? null}
          characters={script.characters}
          choices={editing?.choices}
          loadLine={(id) => editing?.drafts?.[id] ?? null}
          onClose={closeLineEdit}
        />
        </>
      )}
      {dialog}
    </View>
  );
}

/** 긴 대사 창의 한 칸 — 문장(가렸으면 shown 이 null) 또는 독백 말풍선 안의 지문. partial 은 「첫 단어」만 드러낸 문장. */
type WindowItem = { key: string; kind: 'line' | 'direction'; text: string; shown: string | null; partial?: boolean };

/** 아래로 흐려지는 띠 — 그라데이션 라이브러리 없이 카드 바탕색을 진하기만 달리해 겹친다. */
const FADE_STEPS = [0.2, 0.45, 0.7, 0.92];
const FADE_STEP_H = 8;
const FADE_H = FADE_STEPS.length * FADE_STEP_H;

/**
 * 긴 대사 창에서 이만큼 넘게 움직인 손짓은 어디서 떼든 누르기로 치지 않는다(SOMA-1414). 미는 손짓은 보통 스크롤이 가져가며 누르기를 취소하는데,
 * Android 는 창도 바깥 목록도 밀 것이 없으면(첫 카드) 아무도 가져가지 않아 카드 안에서 손을 떼기만 해도 누르기가 된다.
 */
const TAP_SLOP = 10;

/**
 * 긴 대사 창(SOMA-1298, pen soma-121/1045 B안). 지금 문장 바로 앞 한 문장부터 그리고, 지금 문장만 title2(20/28 굵게), 나머지는
 * body2(14) text-meta. 카드 높이가 묶여 있어 뒤 문장은 아래에서 잘리고 흐려진다. 누르면 다음 문장으로 간다 — 받아쓰기가 없거나
 * (상대 줄·인식 못 하는 기기) 말과 어긋날 때 손으로 옮기는 길이다. 탭 기록에 대본 글이 실리지 않게 ph-label 을 붙인다.
 *
 * 지금 문장이 창보다 길면 그때만 창 안을 밀 수 있다(SOMA-1411). 다 보일 때 창 스크롤을 켜 두면 카드 위에서 바깥 대사 목록을 못 민다.
 */
function SentenceWindow({ scrollRef, items, current, follows, fade, onNext }: { scrollRef: RefObject<ScrollViewInstance | null>; items: WindowItem[]; current: number; follows: boolean; fade: string; onNext: () => void }) {
  const from = windowStart(current);
  const currentKey = items[current]?.key;
  const [windowH, setWindowH] = useState(0);
  // 지금 문장의 끝. 문장이 바뀌면 새로 잴 때까지 앞 값을 둔다 — 비우면 안내가 잠깐 다른 말로 바뀌었다 돌아온다.
  const [nowBottom, setNowBottom] = useState<number | null>(null);
  const overflows = nowBottom !== null && sentenceOverflows(nowBottom, windowH, FADE_H);
  const hasNext = items.slice(current + 1).some((it) => it.kind === 'line');
  const touch = useRef({ x: 0, y: 0, moved: false });
  const onTouchMove = ({ nativeEvent: { pageX, pageY } }: GestureResponderEvent) => {
    if (Math.hypot(pageX - touch.current.x, pageY - touch.current.y) > TAP_SLOP) touch.current.moved = true;
  };
  const onPress = (e?: GestureResponderEvent) => {
    // 화면 읽기 기능(TalkBack·VoiceOver)의 누르기에는 좌표가 없다 — 그 전에 민 적이 있어도 다음 문장으로 간다.
    if (touch.current.moved && e?.nativeEvent?.pageX !== undefined) return;
    onNext();
  };
  // 문장이 바뀔 때와, 민 채로 그 문장이 짧아져(가리기·고치기) 스크롤이 꺼질 때 처음으로 되돌린다. 안 그러면 밀린 채 잠긴다.
  useLayoutEffect(() => {
    scrollRef.current?.scrollTo({ y: 0, animated: false });
  }, [scrollRef, currentKey, overflows]);

  const itemBody = (it: WindowItem, i: number) => {
    if (it.kind === 'direction') return <Text style={styles.direction}>{it.text}</Text>;
    const now = i === current;
    if (it.shown === null) return <HiddenBars text={it.text} tone={now ? 'current' : 'past'} />;
    if (it.partial) {
      return (
        <View style={styles.firstWordRow}>
          <Text style={now ? styles.longNow : styles.longOther}>{it.shown}</Text>
          <View style={styles.firstWordRest}>
            <HiddenBars text={it.text.trim().slice(it.shown.length)} tone="current" />
          </View>
        </View>
      );
    }
    return (
      <Text style={now ? styles.longNow : styles.longOther} numberOfLines={i < current ? 2 : undefined} ellipsizeMode="head">
        {it.shown}
      </Text>
    );
  };

  return (
    <>
      <View testID="reading-long-frame" style={styles.longFrame}>
        <ScrollView
          ref={scrollRef}
          testID="reading-long-scroll"
          style={styles.longScroll}
          contentContainerStyle={styles.longScrollContent}
          scrollEnabled={overflows}
          // Android 는 이 값이 없으면 바깥 대사 목록이 손짓을 가져가 창 안이 밀리지 않는다.
          nestedScrollEnabled
          // iOS 는 이 값이 켜진 스크롤이 둘이면 상태 표시줄을 눌러 맨 위로 가기가 둘 다 꺼진다.
          scrollsToTop={false}
          onLayout={(e) => setWindowH(e.nativeEvent.layout.height)}>
          <Pressable
            testID="reading-long-window"
            style={styles.longWindow}
            onTouchStart={(e) => (touch.current = { x: e.nativeEvent.pageX, y: e.nativeEvent.pageY, moved: false })}
            onTouchMove={onTouchMove}
            onPress={onPress}
            accessibilityRole="button"
            accessibilityHint={hasNext ? t('reading.longLineTap') : overflows ? t('reading.longLineScroll') : undefined}
            ph-label="reading_play_long_next">
            {items.slice(from).map((it, k) => {
              const i = from + k;
              // 지금 문장이 되면 칸을 새로 만든다 — 자리와 크기가 그대로면(가림 막대) onLayout 이 다시 오지 않는다.
              if (i !== current) return <View key={it.key}>{itemBody(it, i)}</View>;
              return (
                <View key={`${it.key}-now`} testID="reading-long-now" onLayout={(e) => setNowBottom(e.nativeEvent.layout.y + e.nativeEvent.layout.height)}>
                  {itemBody(it, i)}
                </View>
              );
            })}
          </Pressable>
        </ScrollView>
        <View pointerEvents="none" style={styles.longFade}>
          {FADE_STEPS.map((o) => (
            <View key={o} style={[styles.longFadeStep, { backgroundColor: fade, opacity: o }]} />
          ))}
        </View>
      </View>
      <View style={[styles.longHint, nowBottom === null && styles.longHintUnmeasured]}>
        <Feather name={follows && !overflows ? 'chevrons-down' : 'chevron-down'} size={12} color={palette.textMeta} />
        <Text style={styles.longHintText} numberOfLines={1}>
          {t(overflows ? 'reading.longLineScroll' : follows ? 'reading.longLineFollow' : 'reading.longLineTap')}
        </Text>
      </View>
    </>
  );
}

/** 보이지 않게 펼쳐 높이만 재는 칸 — 카드 글 폭과 같고, 화면 읽기·누름에서 빠진다. */
function MeasureBox({ testID, onHeight, children }: { testID: string; onHeight: (h: number) => void; children: ReactNode }) {
  return (
    <View
      testID={testID}
      style={styles.measure}
      pointerEvents="none"
      aria-hidden
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      onLayout={(e) => onHeight(Math.round(e.nativeEvent.layout.height))}>
      {children}
    </View>
  );
}

/**
 * 가린 대사 자리의 줄(SOMA-1047). 대사 길이만큼 1~3줄을 그어 「여기 대사가 있는데 가려져 있다」로 읽히게 한다.
 * 지금 줄은 blue-soft 카드 위 연한 파랑(blueMask), 독백의 다음 줄은 bg-soft. 높이 10 · 모서리 5 · 줄 사이 10, 마지막 줄은 60%.
 */
function HiddenBars({ text, tone }: { text: string; tone: 'past' | 'current' }) {
  const lines = hiddenLineCount(text);
  return (
    <View style={styles.bars}>
      {Array.from({ length: lines }, (_, i) => (
        <View key={i} style={[styles.bar, tone === 'current' && styles.barCurrent, { width: i === lines - 1 ? '60%' : '100%' }]} />
      ))}
    </View>
  );
}

/**
 * 가렸던 내 지나간 대사(SOMA-785) — 원문을 펼치고, 받아쓴 글이 있으면 다르게 말한 어절에 주황 밑줄을 긋고 아래에
 * 「말한 것  …」을 작게 둔다. 받아쓴 글이 없으면(말없이 넘김·음성 인식 없음) 원문만.
 */
function SpokenText({ text, said }: { text: string; said?: string }) {
  const heard = said?.trim();
  const words = heard ? diffWords(text, heard) : null;
  return (
    <View style={styles.spoken}>
      <Text style={styles.pastText}>
        {words
          ? words.map((w, i) => (
              <Fragment key={i}>
                {i > 0 ? ' ' : ''}
                <Text style={w.differs ? styles.differs : undefined}>{w.text}</Text>
              </Fragment>
            ))
          : text}
      </Text>
      {!!heard && (
        <Text style={styles.spokenSaid}>
          <Text style={styles.spokenLabel}>{t('reading.spokenLabel')}</Text>
          {`  ${heard}`}
        </Text>
      )}
    </View>
  );
}

/** 「듣는 중」 소리 막대. */
function ListeningBars() {
  return (
    <View style={styles.listenBars}>
      {[6, 12, 16, 10, 6].map((h, i) => (
        <View key={i} style={[styles.listenBar, { height: h }]} />
      ))}
    </View>
  );
}

const styles = StyleSheet.create({
  doneBody: { gap: space[4] },
  doneHead: { gap: space[2], marginTop: -space[1] },
  doneDesc: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  doneMeta: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
  doneSummary: { backgroundColor: palette.bgSubtle, borderRadius: radius.lg, padding: space[4], gap: space[1], alignItems: 'center' },
  doneSummaryText: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  doneCoach: { alignSelf: 'center' },
  resultCard: { borderColor: palette.border, borderWidth: 1, borderRadius: radius.lg, paddingHorizontal: space[4], paddingVertical: space[2], gap: space[2] },
  diffHead: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', borderBottomColor: palette.border, borderBottomWidth: 1, paddingVertical: space[2] },
  diffTitle: { ...type.body2Bold, color: palette.text },
  diffCount: { ...type.micro, color: palette.amber, backgroundColor: palette.amberSoft, borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: 2, overflow: 'hidden' },
  diffRow: { gap: space[1], alignItems: 'flex-start' },
  monoRow: { gap: space[1], paddingVertical: space[3] },
  monoDivider: { borderBottomColor: palette.border, borderBottomWidth: 1 },
  monoRowText: { ...type.body2Bold, color: palette.text },
  monoTag: { ...type.caption, color: palette.textMeta },
  monoTagMissed: { ...type.captionBold, color: palette.amber },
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
  // 지나간 지문은 대사보다 한 단계 진하게 — 같은 연회색이라 지문인지 알아보기 어려웠다(SOMA-937).
  direction: { ...type.caption, color: palette.textMeta },
  beatText: { ...type.headline, color: palette.textSub },
  inlineDirection: { ...type.body2, color: palette.textSub },
  beatScene: { ...type.body2Bold, color: palette.textSub },
  pastRow: { gap: 3, paddingHorizontal: 4 },
  pastRole: { ...type.micro, color: palette.textMeta },
  pastText: { ...type.body2, color: palette.textMeta },
  pastRowPressed: { backgroundColor: palette.blueSoft, borderRadius: 12 },
  spoken: { gap: 2 },
  differs: { textDecorationLine: 'underline', textDecorationColor: palette.flame, color: palette.textMeta },
  spokenSaid: { ...type.caption, color: palette.textMeta },
  spokenLabel: { fontWeight: '600' },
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
  longFrame: { flex: 1, minHeight: 0, overflow: 'hidden' },
  longScroll: { flex: 1 },
  longScrollContent: { flexGrow: 1 },
  // 아래 여백은 흐림 높이만큼 — 끝까지 밀었을 때 마지막 줄이 흐림 위로 올라온다(SOMA-1411).
  longWindow: { flexGrow: 1, gap: 8, paddingBottom: FADE_H },
  longNow: { ...type.title2, color: palette.text },
  longOther: { ...type.body2, color: palette.textMeta },
  longFade: { position: 'absolute', left: 0, right: 0, bottom: 0 },
  longFadeStep: { height: FADE_STEP_H },
  longHint: { flexDirection: 'row', alignItems: 'center', gap: 4 },
  longHintUnmeasured: { opacity: 0 },
  longHintText: { ...type.micro, color: palette.textMeta, flexShrink: 1 },
  measure: { position: 'absolute', top: 0, left: 18, right: 18, opacity: 0, gap: 10 },
  coachAboveControls: { paddingHorizontal: space[4], paddingBottom: space[2] },
  monoSaidBar: { marginHorizontal: space[4], marginBottom: space[2] },
  firstWordRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  firstWordRest: { flex: 1 },
  aidRow: { flexDirection: 'row', gap: 8, flexWrap: 'wrap' },
  aidPill: { flexDirection: 'row', alignItems: 'center', gap: 5, backgroundColor: palette.bg, borderRadius: radius.full, paddingHorizontal: 12, paddingVertical: 7 },
  aidText: { ...type.captionBold, color: palette.blueDeep },
  bars: { gap: 10, justifyContent: 'center' },
  bar: { height: 10, borderRadius: 5, backgroundColor: palette.bgSoft },
  barCurrent: { backgroundColor: palette.blueMask },
  listenBars: { flexDirection: 'row', alignItems: 'center', gap: 2, height: 16 },
  listenBar: { width: 3, borderRadius: 2, backgroundColor: palette.blue },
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
