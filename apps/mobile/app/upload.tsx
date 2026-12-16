import Feather from '@expo/vector-icons/Feather';
import * as ImagePicker from 'expo-image-picker';
import { Stack, useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useIsFocused, usePreventRemove } from 'expo-router/react-navigation';
import { useVideoPlayer, VideoView } from 'expo-video';
import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { CoachingLimitSheet } from '@/components/pro-ui';
import { pt, type MenuAnchor } from '@/components/ui/anchored-menu';
import { Checkbox } from '@/components/ui/checkbox';
import { StepHeader } from '@/components/ui/step-header';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { VideoSourceSheet } from '@/components/video-source-sheet';
import { UploadReasonSheet } from '@/components/upload-reason-sheet';
import { UploadOptionsPage, type UploadOptions } from '@/components/upload-options-page';
import { PrivateVideoNote } from '@/components/private-video-note';
import { UploadPrepareFailed } from '@/components/upload-prepare-failed';
import { scheduleUploadLaterReminder } from '@/lib/notifications';
import { hasAgreedRights, rememberAgreedRights } from '@/lib/practice/rights-memory';
import { setFaceMosaicForUploads, rememberPurgeAfterAnalysis } from '@/lib/practice/upload-options';
import { UploadWaitPanel } from '@/components/upload-wait-panel';
import { useFirstTimeUser } from '@/hooks/use-first-time-user';
import { forgetWaitingUpload, rememberWaitingUpload } from '@/hooks/use-waiting-upload';
import { RenameDialog } from '@/components/ui/coach-rename-dialog';
import { CoachBubble } from '@/components/ui/mascot-bubble';
import { NavIconButton } from '@/components/ui/nav-header';
import { ChoiceCard, type ChoiceTint } from '@/components/choice-card';
import { PrimaryButton } from '@/components/ui/buttons';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useVideoPreviewEvents } from '@/hooks/use-video-preview-events';
import { logEvent } from '@/lib/analytics';
import { saveVideoToLibrary } from '@/lib/challenge/share-native';
import { api } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { translate as t } from '@/lib/i18n';
import {
  confirmedVideoFor,
  flushLibraryUploads,
  onLibraryChange,
  pendingLibraryUploads,
  removePendingUpload,
  saveRecordingToLibrary,
} from '@/lib/library/library-runner';
import { videoErrorMessage, videoRejectDialog } from '@/lib/library/video-checks';
import { initialPickedVideo, takePickedVideo, type PickedVideo } from '@/lib/practice/picked-video';
import { canStart, planFor, type StartPlan } from '@/lib/practice/resume';
import {
  blockageNoteOverflow,
  buildContinueBody,
  buildStartBody,
  emptyBlockageDraft,
  fingerprintOf,
  inProgressPracticeId,
  PRACTICE_TITLE_MAX,
  sceneOverflow,
  startFailure,
  type BlockageDraft,
} from '@/lib/practice/start';
import { startPractice, takeContinueOrigin } from '@/lib/practice/session-state';
import {
  blockageCategoryFor,
  DEFAULT_PURPOSE,
  firstUploadStep,
  previousUploadStep,
  SESSION_PURPOSES,
  stepperIndex,
  talkPurposeFor,
  type SessionPurpose,
  type UploadStep,
} from '@/lib/practice/session-purpose';
import {
  PRACTICE_UPLOAD_EVENTS,
  rightsToggleParams,
  startBlockReason,
  startBlockedParams,
  uploadExitParams,
  videoPickedParams,
  videoReadyParams,
  type PickSource,
} from '@/lib/practice/upload-events';
import { attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { normalizeVideoDurationMs } from '@/lib/upload-input';
import { limitVideoBuffer, sourceWhileFocused } from '@/lib/video-memory';
import { VIDEO_PICKER_OPTIONS } from '@/lib/video-picker-options';

/**
 * A8·A8.1·A9.x 새 연습 준비(practice.start · practice.resume).
 *
 * 두 단계다(pen 「새 · 오늘 세션 목적」→「새 · 영상 고르기」). 장면 정보(상황·인물·원하는 것) 단계는 SOMA-778에서 없앴다 —
 * 장면 없이 시작하고 서버는 빈 값으로 둔다(practice.start). 목적은 누르면 바로 영상 단계로 넘어간다(「다음」 버튼 없음).
 * 세션 목적 세 갈래는 기존 막힘 큰 갈래로 보낸다(lib/practice/session-purpose). 「지금 찍기」는 바로
 * 카메라로 간다. 영상 단계 맨 아래에 권리 체크와 시작 버튼이 있고, 체크해야 시작한다.
 * 시작하면 코치 화면으로 가고, 분석 대기도 거기서 한다.
 *
 * 영상은 새로 찍거나 갤러리에서 고른다 — 여기서 올리지 않는다(올리기는 업로드 큐가 한다).
 * 도움 갈래와 상세 설명은 선택이고, 시작을 누르면 회차 하나와 분석 작업 하나가 생긴다. 상황·인물·목표 칸과
 * 「이전 연습 이어서 하기」, 세부 칩은 SOMA-656 에서 뺐다 — 다음 테이크(이어하기)로 들어오면 지난 장면은 화면 없이
 * 그대로 보내고, 세부는 비워 보내 서버 기본값(그 외)이 된다.
 * 다음 테이크도 영상은 늘 새로 고르거나 찍는다 — 빈 영상 상자에서 시작하고 본문에 고른 video_id 를 싣는다(SOMA-672).
 * 같은 시도의 재전송은 같은 요청 id 라 회차는 하나다. 묶음에 진행 중 회차가 있으면(409) 그
 * 회차로 돌려보낸다. 이론 선택은 0.1.0에서 뺐다.
 */
// 목적 카드의 아이콘 칸 — 평가(파랑)·막힌 곳(주황)·인물(초록).
const PURPOSE_ICON: Record<SessionPurpose, { icon: 'star' | 'unlock' | 'users'; tint: ChoiceTint }> = {
  review: { icon: 'star', tint: 'blue' },
  unblock: { icon: 'unlock', tint: 'amber' },
  character: { icon: 'users', tint: 'green' },
};
export default function UploadScreen() {
  const router = useRouter();
  const { user } = useAuth();
  const { alert, dialog } = useAppDialog();

  const params = useLocalSearchParams<{ first?: string }>();
  const firstTimeUser = useFirstTimeUser();
  const [plan] = useState<StartPlan>(() => planFor(takeContinueOrigin()));
  const [picked, setPicked] = useState<PickedVideo | null>(() => initialPickedVideo(Boolean(plan.continueFrom)));
  // 장면 칸은 없다(SOMA-778). 노트·리딩에서 넘겨받은 장면만 화면 없이 그대로 보낸다.
  const scene = plan.scene;
  // 첫 코칭(코칭 탭 「처음」에서 옴, SOMA-984)은 목적을 묻지 않고 기본 목적(평가 받기)으로 영상 고르기부터 한다. 연습 제목도 묻지 않는다.
  const quickStart = params.first === '1' && !plan.continueFrom;
  const [step, setStep] = useState<UploadStep>(() => firstUploadStep({ quickStart }));
  // 선택 목록은 첫 항목을 미리 골라 둔다(UX 가이드 5절, 10/23 결정 — 10/22 「칠하지 않기」를 바꿨다). 「다음」이 처음부터 켜져 있다.
  const [purpose, setPurpose] = useState<SessionPurpose>(SESSION_PURPOSES[0] ?? DEFAULT_PURPOSE);
  const [purposePicked, setPurposePicked] = useState(true);
  const [blockage, setBlockage] = useState<BlockageDraft>(() => ({
    ...emptyBlockageDraft,
    category: blockageCategoryFor(SESSION_PURPOSES[0] ?? DEFAULT_PURPOSE),
  }));
  const choosePurpose = (next: SessionPurpose) => {
    setPurpose(next);
    setPurposePicked(true);
    setBlockage((was) => ({ ...was, category: blockageCategoryFor(next), detail: null }));
  };
  // 뒤로 가기(헤더·안드로이드)는 앞 단계로 돌아간다. 다음 화면(코치)으로 넘어갈 때는 풀어 둔다 —
  // usePreventRemove 는 렌더된 값을 보므로 풀린 값이 반영된 다음 틱에 이동한다.
  const [leaving, setLeaving] = useState(false);
  // 영상 단계의 고른 길(기본 없음) — 권리 체크 뒤 「질문 받기」를 누르면 그 길로 간다.
  const [sourceChoice, setSourceChoice] = useState<'record' | 'gallery' | 'talk' | null>(null);
  // 영상 없이 말로(SOMA-1237) — 연습 탭 「다른 방법으로 코칭 받기」를 뺀(12/9) 뒤로 말로 코칭(/talk)은 여기서만 연다.
  // 다음 테이크(이어하기)는 영상으로 잇는 일이라 두지 않는다.
  const talkChoice = !plan.continueFrom;
  const [reasonSheet, setReasonSheet] = useState(false);
  const [waitPanel, setWaitPanel] = useState(false);
  // P3.26 올리기 옵션 — 고르면 시작 요청에 싣는다. 고르지 않으면 null(옵션 없이 올린다).
  const [optionsOpen, setOptionsOpen] = useState(false);
  const [uploadOptions, setUploadOptions] = useState<UploadOptions | null>(null);
  // 연습 제목(10/29) — 화면에 입력칸을 두지 않고, 새 연습에 영상을 처음 고른 직후 가운데 팝업으로 한 번 묻는다.
  // 건너뛰거나 비우면 싣지 않아 지금처럼 노트 첫 줄이 제목이 된다. 다음 테이크는 묶음에 이미 제목이 있어 묻지 않는다.
  const [title, setTitle] = useState('');
  const [titleOpen, setTitleOpen] = useState(false);
  const titleAskedRef = useRef(false);
  const askTitleOnce = useCallback(() => {
    if (quickStart || plan.continueFrom || titleAskedRef.current) return;
    titleAskedRef.current = true;
    // iOS 는 닫히는 화면(촬영·사진 선택) 위에 새 모달을 띄우지 못한다 — 닫힌 뒤에 연다.
    setTimeout(() => setTitleOpen(true), Platform.OS === 'ios' ? 450 : 0);
  }, [quickStart, plan.continueFrom]);
  // 망설임 페이지를 닫으면 연 곳으로 돌아간다 — 뒤로 가기로 열었으면 목적 단계, 영상 단계 링크로 열었으면 영상 단계.
  const reasonBackRef = useRef<UploadStep>('purpose');
  const backStep = previousUploadStep(step, { quickStart });
  // 나가려는 사람에게 「영상 올리기가 망설여지나요?」를 묻지 않는다(11/2 폰 QA) — 망설임 페이지는 영상 단계의 링크로만 연다.
  const showReasonFromLink = () => { reasonBackRef.current = 'source'; setReasonSheet(true); };
  const closeReason = () => { setReasonSheet(false); setStep(reasonBackRef.current); };
  const reasonRoute = (go: () => void) => {
    setReasonSheet(false);
    setTimeout(() => leaveThen(go), Platform.OS === 'ios' ? 450 : 0);
  };
  // 「지금은 못 찍어요」 — 내일 저녁 알림을 하나 예약하고 홈으로 간다.
  const remindLater = async () => {
    const result = await scheduleUploadLaterReminder(t('uploadFlow.laterTitle'), t('uploadFlow.laterBody'));
    if (result === 'denied') void alert({ title: t('uploadFlow.hLater'), message: t('uploadFlow.laterDenied') });
    reasonRoute(() => router.dismissTo('/(tabs)'));
  };
  const backBlocked = !leaving && (waitPanel || optionsOpen || reasonSheet || backStep !== null);
  usePreventRemove(backBlocked, () => {
    if (waitPanel) {
      leaveWaiting();
      return;
    }
    if (optionsOpen) {
      setOptionsOpen(false);
      setReasonSheet(true);
      return;
    }
    if (reasonSheet) {
      closeReason();
      return;
    }
    if (backStep) setStep(backStep);
  });
  const leaveThen = (go: () => void) => {
    setLeaving(true);
    setTimeout(go, 0);
  };
  // 묶음 제목(SOMA-671). 이어하기는 원래 묶음 제목을 그대로 쓰므로 새 연습에서만 받는다.
  const [agreedRights, setAgreedRights] = useState(false);
  // 한 번 동의하고 시작했으면 다음부터 체크된 채로 연다(SOMA-984). 그 전에 배우가 직접 눌렀으면 덮어쓰지 않는다.
  const rightsTouchedRef = useRef(false);
  useEffect(() => {
    let cancelled = false;
    void hasAgreedRights(user?.id).then((agreed) => {
      if (agreed && !cancelled && !rightsTouchedRef.current) setAgreedRights(true);
    });
    return () => {
      cancelled = true;
    };
  }, [user?.id]);
  const [starting, setStarting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // 무료 코칭 하루 3회를 다 썼다(SOMA-818) — pen a5y1Qr 시트.
  const [freeLimit, setFreeLimit] = useState(false);
  const attemptRef = useRef<RequestAttempt | null>(null);
  const startLockRef = useRef(false);

  // 어디서 멈추는지 세는 계측(SOMA-698, lib/practice/upload-events).
  const sourceRef = useRef<PickSource | null>(null);
  const pendingSinceRef = useRef<number | null>(null);
  const blockedTapsRef = useRef(0);
  const startedRef = useRef(false);
  const exitRef = useRef({ openedAt: Date.now(), hasVideo: false, uploading: false, rights: false });
  const notePicked = useCallback(
    (source: PickSource, video: PickedVideo) => {
      const needsUpload = Boolean(video.pendingId && !video.videoId);
      sourceRef.current = source;
      pendingSinceRef.current = needsUpload ? Date.now() : null;
      logEvent(PRACTICE_UPLOAD_EVENTS.videoPicked, videoPickedParams(source, needsUpload, video.durationMs));
    },
    [],
  );
  const noteReady = useCallback(() => {
    if (pendingSinceRef.current === null) return;
    logEvent(
      PRACTICE_UPLOAD_EVENTS.videoReady,
      videoReadyParams(sourceRef.current ?? 'library', Date.now() - pendingSinceRef.current),
    );
    pendingSinceRef.current = null;
  }, []);

  const previewUri = picked?.uri ?? picked?.playbackUrl ?? null;
  const focused = useIsFocused();
  const player = useVideoPlayer(sourceWhileFocused(previewUri, focused), (p) => {
    p.loop = false;
    limitVideoBuffer(p);
  });
  // 올린 영상을 사용자가 미리보기에서 실제로 틀어 보는지 센다.
  useVideoPreviewEvents(player, 'upload', previewUri, { sample: false, continued: Boolean(plan.continueFrom) });

  // 보관함·촬영·갤러리에서 돌아오면 고른 영상을 받는다.
  useFocusEffect(
    useCallback(() => {
      const next = takePickedVideo();
      if (next) {
        setPicked(next);
        setError(null);
        setStep('source');
        notePicked(next.source ?? 'library', next);
        askTitleOnce();
      }
    }, [notePicked, askTitleOnce]),
  );

  // 보관함 목록은 재생 주소를 주지 않는다(상세에서만 준다) — 목록에서 고른 영상은 상세로 받아 미리보기를 채운다.
  useEffect(() => {
    if (!picked?.videoId || picked.uri || picked.playbackUrl) return;
    let cancelled = false;
    api
      .getVideo(picked.videoId)
      .then((video) => {
        if (cancelled || !video.playback_url) return;
        setPicked((was) => (was && was.videoId === video.id ? { ...was, playbackUrl: video.playback_url ?? null } : was));
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [picked?.videoId, picked?.uri, picked?.playbackUrl]);

  // 올리는 중이던 영상이 확정되면 그 id로 바꾼다 — 그래야 시작할 수 있다.
  useEffect(() => {
    if (!picked?.pendingId || picked.videoId) return;
    const check = () => {
      const videoId = confirmedVideoFor(picked.pendingId as string);
      if (!videoId) return;
      noteReady();
      setPicked((was) => (was ? { ...was, videoId } : was));
    };
    check();
    return onLibraryChange(check);
  }, [picked?.pendingId, picked?.videoId, noteReady]);

  const videoId = picked?.videoId ?? null;
  const uploading = Boolean(picked?.pendingId && !picked.videoId);

  // 올리는 중에는 미리보기를 멈춘다 — 같은 파일을 재생하면 압축이 쓰는 하드웨어 코덱과 겹쳐 압축이 멎을 수 있다(SOMA-737, 추정).
  useEffect(() => {
    if (!uploading) return;
    try {
      player.pause();
    } catch {}
  }, [uploading, player]);

  // 압축·올리기가 실패로 남았는지. 실패해도 「올리는 중」으로만 보이면 끝나지 않는 것처럼 보인다(SOMA-737).
  const [uploadFailed, setUploadFailed] = useState(false);
  const [compressFailed, setCompressFailed] = useState(false);
  useEffect(() => {
    const pendingId = picked?.pendingId;
    if (!pendingId || picked?.videoId || !user?.id) {
      setUploadFailed(false);
      setCompressFailed(false);
      return;
    }
    let alive = true;
    const owner = user.id;
    const check = () => {
      void pendingLibraryUploads(owner)
        .then((list) => {
          const entry = list.find((e) => e.id === pendingId);
          if (!alive) return;
          setUploadFailed(entry?.status === 'failed');
          setCompressFailed(entry?.status === 'failed' && entry.lastError === 'compress_failed');
        })
        .catch(() => undefined);
    };
    check();
    const off = onLibraryChange(check);
    return () => {
      alive = false;
      off();
    };
  }, [picked?.pendingId, picked?.videoId, user?.id]);

  // 「영상 올리는 중」 한 장(SOMA-817) — 올리는 중에 질문 받기를 누르면 다 올라갈 때까지 기다린다. 뒤로 가면(실패면 「나중에 할게요」도)
  // 기다리는 업로드로 남기고 홈으로 간다. 나가도 계속 올라가고, 홈 맨 위 카드가 이어서 코칭을 시작하게 한다.
  // 올리던 영상을 버리는 길은 두지 않는다.
  const leaveWaiting = () => {
    if (leaving) return;
    // 기록이 끝나기 전에 다시 누르거나 업로드가 끝나 코칭이 먼저 시작되지 않게 바로 막는다.
    setLeaving(true);
    const pendingId = picked?.pendingId;
    const remembered = user?.id && pendingId
      ? rememberWaitingUpload({
          owner: user.id,
          pendingId,
          videoId: null,
          requestId: newRequestId(),
          continueFrom: plan.continueFrom,
          scene,
          blockage,
          title: title.trim() || undefined,
          savedAt: Date.now(),
        })
      : Promise.resolve();
    void remembered.catch(() => undefined).then(() => leaveThen(() => router.dismissTo('/(tabs)')));
  };
  // 압축 실패(P3.27) — 영상을 버리고 고르기로 돌아간다. 앱에서 찍은 영상은 기기 복사본뿐이라 지우기 전에 사진첩에 남긴다
  // (11/4 S23 리뷰 「영상 몇 개 날리고」). 갤러리에서 고른 영상은 사진첩에 이미 있다.
  const pickOther = () => {
    const pendingId = picked?.pendingId;
    const recorded = picked?.source === 'record' ? picked.uri : null;
    setPicked(null);
    setSourceChoice(null);
    setUploadFailed(false);
    if (user?.id) void forgetWaitingUpload(user.id);
    const kept = recorded ? saveVideoToLibrary(recorded).then(() => true, () => false) : Promise.resolve(false);
    void kept.then((saved) => {
      if (pendingId) void removePendingUpload(pendingId).catch(() => undefined);
      if (saved) void alert({ title: t('uploadFlow.savedTitle'), message: t('uploadFlow.savedBody') });
    });
  };
  const waitRetry = () => {
    if (user?.id) void flushLibraryUploads(user.id).catch(() => undefined);
  };
  // 영상 상자를 누르면 뜨는 시트(SOMA-656). 시트가 닫힌 뒤에 다음 화면·사진 선택 창을 연다 — iOS 는 닫히는 모달 위에
  // 새 창을 띄우지 못한다.
  const [sourceSheet, setSourceSheet] = useState(false);
  const [sourceAnchor, setSourceAnchor] = useState<MenuAnchor | undefined>();
  const fromSheet = (action: () => void) => () => {
    setSourceSheet(false);
    setTimeout(action, Platform.OS === 'ios' ? 450 : 0);
  };
  const record = () => router.push({ pathname: '/record-video', params: { mode: 'ai' } });
  // 「길게 찍기 부담돼요」 — 한 줄만 10초.
  const recordShort = () => router.push({ pathname: '/record-video', params: { mode: 'ai', maxSec: '10' } });

  const pickFromGallery = async () => {
    if (!user?.id) return;
    const result = await ImagePicker.launchImageLibraryAsync(VIDEO_PICKER_OPTIONS);
    if (result.canceled || !result.assets[0]) return;
    const asset = result.assets[0];
    const durationMs = normalizeVideoDurationMs(asset.duration ?? null);
    const outcome = await saveRecordingToLibrary({ uri: asset.uri, durationMs, owner: user.id });
    if (outcome.kind === 'rejected') {
      void alert(videoRejectDialog(outcome.code));
      return;
    }
    const next = { videoId: null, pendingId: outcome.entry.id, uri: outcome.entry.uri, playbackUrl: null, durationMs };
    setPicked(next);
    setStep('source');
    notePicked('gallery', next);
    askTitleOnce();
  };

  const start = async () => {
    if (startLockRef.current || starting) return;
    if (!agreedRights || !canStart(videoId)) return;
    const overflow = sceneOverflow(scene);
    if (overflow) {
      setError(t('start.sceneTooLong'));
      return;
    }
    if (blockageNoteOverflow(blockage)) {
      setError(t('start.noteTooLong'));
      return;
    }
    startLockRef.current = true;
    setStarting(true);
    setError(null);
    try {
      if (uploading && picked?.pendingId) {
        // 아직 올리는 중이면 확정될 때까지 한 번 밀어 준다(422 video_not_ready 를 미리 피한다).
        await flushLibraryUploads(user?.id ?? '');
        const confirmed = confirmedVideoFor(picked.pendingId);
        if (!confirmed) {
          setError(t('start.stillUploading'));
          return;
        }
        noteReady();
        setPicked({ ...picked, videoId: confirmed });
      }
      const resolvedVideoId = picked?.videoId ?? confirmedVideoFor(picked?.pendingId ?? '') ?? null;
      if (!resolvedVideoId) {
        setError(t('start.stillUploading'));
        return;
      }
      const continueFrom = plan.continueFrom;
      const baseBody = continueFrom
        ? buildContinueBody({ requestId: 'pending', videoId: resolvedVideoId, scene, blockage })
        : buildStartBody({ requestId: 'pending', videoId: resolvedVideoId, scene, blockage, title });
      // 얼굴 가리기는 켠 때만 싣는다 — 서버가 아직 모르면 무시하는 선택 필드다.
      const body = uploadOptions?.faceMosaic ? { ...baseBody, face_mosaic: true } : baseBody;
      const attempt = attemptFor(attemptRef.current, fingerprintOf(body), newRequestId);
      attemptRef.current = attempt;
      const practice = continueFrom
        ? await api.continuePractice(continueFrom.practiceId, { ...body, request_id: attempt.requestId })
        : await api.createPractice({ ...body, request_id: attempt.requestId } as Parameters<typeof api.createPractice>[0]);
      startedRef.current = true;
      void rememberAgreedRights(user?.id);
      if (uploadOptions?.purgeAfterAnalysis) await rememberPurgeAfterAnalysis(practice.id, resolvedVideoId);
      setFaceMosaicForUploads(false);
      logEvent('practice_start', { ordinal: practice.ordinal, continued: Boolean(continueFrom) });
      leaveThen(() => router.replace({ pathname: '/coach', params: { practiceId: practice.id } }));
    } catch (e) {
      const failure = startFailure(e);
      if (failure.kind === 'in_progress') {
        const open = await api
          .listPracticeGroups('all')
          .then(({ groups }) => inProgressPracticeId(groups, plan.continueFrom?.rootId ?? null))
          .catch(() => null);
        if (open) {
          startedRef.current = true;
          void alert({ title: t('start.inProgressTitle'), message: t('start.inProgressBody') });
          leaveThen(() => router.replace({ pathname: '/coach', params: { practiceId: open } }));
          return;
        }
        setError(t('start.inProgressBody'));
        return;
      }
      if (failure.kind === 'free_limit') {
        setFreeLimit(true);
        return;
      }
      if (failure.kind === 'fingerprint_mismatch') attemptRef.current = null;
      setError(
        failure.kind === 'video_not_ready'
          ? t('start.stillUploading')
          : failure.kind === 'daily_limit'
            ? t('start.dailyLimit')
            : failure.kind === 'offline'
              ? t('start.offline')
              : videoErrorMessage(e),
      );
    } finally {
      startLockRef.current = false;
      setStarting(false);
    }
  };

  // 영상 없이 말로(SOMA-1237) — 앞에서 고른 목적을 말로 코칭 목적으로 옮겨 바로 시작한다. 말로 코칭 목적 화면(/talk)을 다시 거치지 않는다.
  // 시작 방식은 그 화면과 같다(영상 없는 회차를 만들고 회차 id 없이 코치 화면을 연다).
  const startTalk = async () => {
    if (startLockRef.current || starting) return;
    startLockRef.current = true;
    setStarting(true);
    setError(null);
    try {
      const sessionPurpose = talkPurposeFor(purpose);
      const attempt = attemptFor(attemptRef.current, `talk:${sessionPurpose}`, newRequestId);
      attemptRef.current = attempt;
      const practice = await api.createPractice({ request_id: attempt.requestId, session_purpose: sessionPurpose });
      startedRef.current = true;
      startPractice({
        practiceId: practice.id,
        rootId: practice.root_id,
        ordinal: practice.ordinal,
        conversationId: null,
        createdAt: practice.created_at,
        scene: { situation: '', character: '', goal: '' },
        videoUri: '',
        playbackUrl: null,
      });
      logEvent('practice_start', { ordinal: 1, continued: false, without_video: true });
      leaveThen(() => router.replace('/coach'));
    } catch (e) {
      const failure = startFailure(e);
      if (failure.kind === 'free_limit') {
        setFreeLimit(true);
        return;
      }
      if (failure.kind === 'in_progress') {
        const open = await api
          .listPracticeGroups('all')
          .then(({ groups }) => inProgressPracticeId(groups))
          .catch(() => null);
        if (open) {
          startedRef.current = true;
          void alert({ title: t('start.inProgressTitle'), message: t('start.inProgressBody') });
          leaveThen(() => router.replace({ pathname: '/coach', params: { practiceId: open } }));
          return;
        }
      }
      setError(failure.kind === 'offline' ? t('start.offline') : failure.kind === 'in_progress' ? t('talk.inProgressMissing') : t('talk.failed'));
    } finally {
      startLockRef.current = false;
      setStarting(false);
    }
  };

  useEffect(() => {
    if (waitPanel && !uploading && videoId && !starting && !leaving) {
      setWaitPanel(false);
      void start();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [waitPanel, uploading, videoId]);

  // 질문 받기를 누른 뒤에는 보낸 내용이 바뀌지 않게 영상·권리 체크를 잠근다(SOMA-671).
  const locked = starting;
  const ready = agreedRights && canStart(videoId) && !uploading;

  // 화면을 떠날 때 보낼 마지막 상태. 올리는 중인 영상도 '고른 영상'으로 친다.
  useEffect(() => {
    exitRef.current = {
      ...exitRef.current,
      hasVideo: canStart(videoId) || uploading,
      uploading,
      rights: agreedRights,
    };
  });
  useEffect(
    () => () => {
      if (startedRef.current) return;
      logEvent(
        PRACTICE_UPLOAD_EVENTS.screenExit,
        uploadExitParams({
          ...exitRef.current,
          source: sourceRef.current,
          blockedTaps: blockedTapsRef.current,
          now: Date.now(),
        }),
      );
    },
    [],
  );
  // 준비가 안 된(회색) 질문 받기를 누르면 무엇에 막혔는지 센다.
  const noteBlocked = () => {
    const reason = startBlockReason({ hasVideo: canStart(videoId) || uploading, uploading, rights: agreedRights });
    if (!reason) return;
    blockedTapsRef.current += 1;
    logEvent(PRACTICE_UPLOAD_EVENTS.startBlocked, startBlockedParams(reason));
  };
  // 준비 전에 누른 질문 받기. 올리는 중이면 업로드를 한 번 더 밀어 준다 — 「잠시 뒤에 다시 눌러 주세요」대로 누르면
  // 멈춘 업로드가 다시 돈다(SOMA-734).
  const pressBlocked = () => {
    if (uploading && user?.id) void flushLibraryUploads(user.id).catch(() => undefined);
    noteBlocked();
  };
  // 영상을 고르기 전에는 길(지금 찍기·갤러리)을 고르고 권리를 체크해야 「질문 받기」가 열리고, 누르면 그 길로 간다.
  // 영상 없이 말로는 올릴 영상이 없어 권리 체크 없이 열리고, 앞에서 고른 목적으로 바로 말로 코칭을 시작한다(SOMA-1237).
  const talkPicked = !picked && sourceChoice === 'talk';
  const canSubmit = picked ? ready : talkPicked || (Boolean(sourceChoice) && agreedRights);
  const submitPress = () => {
    if (picked) return ready ? void start() : uploading && agreedRights ? setWaitPanel(true) : pressBlocked();
    if (!canSubmit) return pressBlocked();
    if (talkPicked) return void startTalk();
    if (sourceChoice === 'record') record();
    else void pickFromGallery();
  };
  const toggleRights = () => {
    const next = !agreedRights;
    rightsTouchedRef.current = true;
    setAgreedRights(next);
    logEvent(PRACTICE_UPLOAD_EVENTS.rightsToggle, rightsToggleParams(next));
  };
  // 준비가 끝났으면 버튼만 둔다 — 무엇이 모자란지만 알린다.
  // 올리는 중이면 영상은 이미 고른 것이다 — 「영상을 채워주세요」가 아니라 올리는 중이라고 말한다(SOMA-671).
  const hint = ready
    ? null
    : uploading
      ? uploadFailed
        ? t('start.uploadFailed')
        : t('start.stillUploading')
      : !canStart(videoId)
        ? t('upload.missingVideo')
        : t('upload.missingRights');

  const submitLabel = starting
    ? t('loadingText.sending')
    : uploading
      ? t('upload.submitUploading')
      : t('upload.submitNew');

  const sourceOptions = [
    { key: 'record', icon: 'video' as const, title: t('upload.recordCta'), sub: t('upload.recordSub'), onPress: fromSheet(record) },
    { key: 'gallery', icon: 'image' as const, title: t('upload.pickGallery'), sub: t('upload.gallerySub'), onPress: fromSheet(() => void pickFromGallery()) },
  ];

  // pen 03 「새 연습」 머리 오른쪽 설정 아이콘(24). 탭바를 숨긴 첫 사용자에게만 둔다 — 그 밖에는 프로필 탭에 설정이 있다(SOMA-781·849).
  const settingsButton = firstTimeUser ? (
    <NavIconButton icon="settings" size={24} label={t('settings.title')} phLabel="upload_settings" onPress={() => router.push('/settings')} />
  ) : undefined;

  return (
    <SafeAreaView style={styles.safe} edges={quickStart ? ['bottom'] : ['top', 'bottom']}>
      <Stack.Screen
        options={{
          // 목적·영상 두 단계면 다른 단계 화면처럼 StepHeader(뒤로 · 「1 / 2」 · 진행 막대) 한 줄을 쓴다(SOMA-1065).
          // 목적 단계가 없으면 단계가 하나뿐이라 단계 표시 없이 기본 머리를 둔다(SOMA-984).
          headerShown: quickStart,
          // 뒤로 가기를 JS 가 받아 앞 단계·닫기로 처리하는 동안 iOS 밀어서 나가기는 꺼 둔다 — 아래 화면이 잠깐 보이다 되돌아온다(SOMA-966).
          gestureEnabled: !backBlocked,
          title: plan.continueFrom ? t('start.titleContinue') : t('upload.titleNew'),
          headerShadowVisible: false,
          headerRight: quickStart && settingsButton ? () => settingsButton : undefined,
        }}
      />
      {!quickStart && (
        // 뒤로는 화면 나가기로 보낸다 — 영상 단계면 usePreventRemove 가 받아 목적 단계로 돌린다.
        <StepHeader
          step={stepperIndex(step)}
          total={2}
          onBack={() => router.back()}
          right={settingsButton}
        />
      )}
      {/* pen P3.1 — 영상을 고르기 전 영상 단계에는 머리 아래에 「영상 올리기가 망설여지나요?」 링크(망설임 페이지). */}
      {step === 'source' && !picked && !waitPanel && (
        <Pressable style={styles.hesitate} onPress={showReasonFromLink} accessibilityRole="link" ph-label="upload_hesitate_link">
          <Text style={styles.hesitateText}>{t('uploadReason.title')}</Text>
        </Pressable>
      )}

      {step === 'purpose' && (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.stepBody}>
            {/* 선택 규칙 — 기본 선택 없이 고르고 「다음」을 눌러야 영상 단계로 간다. */}
            <CoachBubble title={t('upload.purposeBubble')} guide={t('upload.chooseGuide')} />
            <View style={styles.choices}>
              {SESSION_PURPOSES.map((item) => (
                <ChoiceCard
                  key={item}
                  title={t(`upload.purpose.${item}`)}
                  sub={t(`upload.purposeSub.${item}`)}
                  icon={PURPOSE_ICON[item].icon}
                  tint={PURPOSE_ICON[item].tint}
                  selected={purposePicked && purpose === item}
                  phLabel={`upload_purpose_${item}`}
                  onPress={() => choosePurpose(item)}
                />
              ))}
            </View>
          </ScrollView>
          <View style={styles.bottom}>
            <PrimaryButton label={t('upload.next')} phLabel="upload_purpose_next" disabled={!purposePicked} onPress={() => setStep('source')} />
          </View>
        </View>
      )}

      {step === 'source' && waitPanel && (
        <UploadWaitPanel failed={uploadFailed} onLater={leaveWaiting} onRetry={waitRetry} />
      )}

      {step === 'source' && !waitPanel && compressFailed && (
        <UploadPrepareFailed onRetry={waitRetry} onOther={pickOther} />
      )}

      {step === 'source' && !waitPanel && !compressFailed && (
        <View style={styles.flex}>
          <ScrollView contentContainerStyle={styles.stepBody}>
            <CoachBubble
              title={picked ? t('upload.readyBubble') : t('upload.sourceBubble')}
              guide={picked ? null : t('upload.sourceChooseGuide')}
            />

            {picked ? (
              <View style={styles.pickedBlock}>
                {previewUri ? (
                  <VideoView style={styles.preview} player={player} nativeControls contentFit="contain" />
                ) : (
                  <View style={styles.preview} />
                )}
                <View style={styles.pickedRow}>
                  <Pressable style={styles.repick}
                    onPress={(e) => { setSourceAnchor(pt(e)); setSourceSheet(true); }}
                    disabled={locked}
                    accessibilityRole="button"
                    ph-label="upload_repick">
                    <Text style={styles.repickText}>{t('upload.repick')}</Text>
                  </Pressable>
                  <View style={styles.pickedStatus}>
                    {!uploading && <Feather name="check-circle" size={14} color={palette.green} />}
                    <Text style={[styles.pickedMeta, !uploading && styles.pickedSaved]} numberOfLines={1}>
                      {uploading ? t('archive.statusUploading') : t('archive.statusSaved')}
                    </Text>
                  </View>
                </View>
              </View>
            ) : (
              <View style={styles.choices}>
                <ChoiceCard
                  title={t('upload.sourceRecord')}
                  sub={t('upload.sourceRecordSub')}
                  icon="video"
                  tint="blue"
                  selected={sourceChoice === 'record'}
                  phLabel="upload_source_record"
                  onPress={() => setSourceChoice('record')}
                />
                <ChoiceCard
                  title={t('upload.pickGallery')}
                  sub={t('upload.sourceGallerySub')}
                  icon="image"
                  tint="green"
                  mark="chevron"
                  selected={sourceChoice === 'gallery'}
                  phLabel="upload_source_gallery"
                  onPress={() => setSourceChoice('gallery')}
                />
                {talkChoice && (
                  <ChoiceCard
                    title={t('upload.sourceTalk')}
                    sub={t('upload.sourceTalkSub')}
                    icon="message-circle"
                    tint="amber"
                    selected={sourceChoice === 'talk'}
                    phLabel="upload_source_talk"
                    onPress={() => setSourceChoice('talk')}
                  />
                )}
              </View>
            )}

            <PrivateVideoNote />

            {/* 질문 받기를 누른 뒤 — 보내는 중이라는 걸 바로 보인다(SOMA-671). */}
            {locked && (
              <View style={styles.sendingBar} accessibilityLiveRegion="polite">
                <Text style={styles.sendingText}>{t('upload.sending')}</Text>
              </View>
            )}
            {error && <InlineErrorLine message={error} />}
          </ScrollView>

          {/* 영상 단계 맨 아래 — 권리 체크(pen 옛 장면 단계의 체크 모양), 시작 버튼, 무엇이 모자란지(SOMA-778). */}
          <View style={styles.bottom}>
            {/* 영상 없이 말로를 고르면 올릴 영상이 없어 권리 체크를 숨긴다(SOMA-1237). */}
            {!talkPicked && <Pressable
              style={styles.rightsRow}
              onPress={toggleRights}
              disabled={locked}
              accessibilityRole="checkbox"
              accessibilityState={{ checked: agreedRights, disabled: locked }}>
              <Checkbox checked={agreedRights} />
              <Text style={styles.rightsText}>{t('upload.rights')}</Text>
            </Pressable>}
            <Pressable
              style={[styles.submit, uploading || starting ? styles.submitBusy : !canSubmit && styles.submitDisabled]}
              onPress={submitPress}
              disabled={starting}
              accessibilityRole="button"
              accessibilityLabel={submitLabel}
              accessibilityState={{ disabled: !canSubmit || starting }}>
              {/* 보내는 중·영상이 아직 올라가는 중이면 무엇을 기다리는지 버튼이 말한다(SOMA-671). */}
              <Text style={[styles.submitText, !canSubmit && !uploading && !starting && styles.submitTextDisabled]}>{submitLabel}</Text>
            </Pressable>
            {hint && picked && <Text style={styles.submitHint}>{hint}</Text>}
          </View>
        </View>
      )}
      {/* 고른 영상을 바꿀 때 쓰는 시트(SOMA-656). 처음 고르기는 위의 세 줄이 한다. */}
      <VideoSourceSheet
        visible={sourceSheet}
        anchor={sourceAnchor}
        title={t('start.pickTitle')}
        sub={t('upload.dropHint')}
        onClose={() => setSourceSheet(false)}
        options={sourceOptions}
      />
      {reasonSheet && (
        <UploadReasonSheet
          onFace={() => { setReasonSheet(false); setOptionsOpen(true); }}
          onShort={() => reasonRoute(recordShort)}
          onLater={() => void remindLater()}
        />
      )}
      {optionsOpen && (
        <UploadOptionsPage
          initial={uploadOptions}
          onDone={(options) => { setUploadOptions(options); setFaceMosaicForUploads(options.faceMosaic); setOptionsOpen(false); setStep('source'); }}
        />
      )}
      <RenameDialog
        visible={titleOpen}
        title={t('upload.titleLabel')}
        initial={title}
        placeholder={t('upload.titlePh')}
        hint={t('upload.titleHint')}
        failText={t('upload.titleTooLong')}
        cancelLabel={t('upload.titleSkip')}
        saveLabel={t('common.save')}
        maxLength={PRACTICE_TITLE_MAX}
        onSave={async (next) => setTitle(next)}
        onClose={() => setTitleOpen(false)}
      />
      {dialog}
      <CoachingLimitSheet
        visible={freeLimit}
        onClose={() => setFreeLimit(false)}
        from="upload"
        onRewarded={() => {
          // 광고를 보고 1회를 받았다(SOMA-1067) — 같은 요청으로 바로 다시 시작한다.
          setFreeLimit(false);
          void (talkPicked ? startTalk() : start());
        }}
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1 },
  hesitate: { alignSelf: 'center', paddingTop: space[3] },
  hesitateText: { ...type.captionBold, color: palette.blueDeep },
  stepBody: { paddingTop: space[4], paddingHorizontal: space.gutter, paddingBottom: space[6], gap: space[3] },
  choices: { gap: space[3], marginTop: space[1] },
  bottom: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[3], backgroundColor: palette.bg },

  pickedBlock: { gap: space[3] },
  preview: { width: '100%', height: 144, borderRadius: radius.lg, overflow: 'hidden', backgroundColor: palette.text },
  pickedRow: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  repick: { height: 28, borderRadius: radius.sm, paddingHorizontal: space[3], justifyContent: 'center', backgroundColor: palette.bgSoft },
  repickText: { ...type.captionBold, color: palette.textSub },
  pickedStatus: { flex: 1, flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  pickedMeta: { flexShrink: 1, ...type.caption, color: palette.textMeta },
  pickedSaved: { color: palette.green },

  sendingBar: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
    backgroundColor: palette.blueSoft,
    borderRadius: radius.md,
    paddingVertical: space[3],
    paddingHorizontal: space[4],
  },
  sendingText: { flex: 1, ...type.captionBold, color: palette.blueDeep },
  rightsRow: { flexDirection: 'row', alignItems: 'flex-start', gap: space[2] },
  rightsText: { flex: 1, ...type.caption, color: palette.textSub },

  // 버튼/Primary 모양. 준비 전에도 눌러서 무엇에 막혔는지 세야 해서(SOMA-698) 공통 Button(막히면 안 눌림) 대신 같은 모양을 직접 그린다.
  submit: {
    height: 48,
    borderRadius: radius.lg,
    backgroundColor: palette.blue,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: space[2],
    marginTop: space[3],
  },
  submitDisabled: { backgroundColor: palette.border },
  submitBusy: { opacity: 0.6 },
  submitText: { ...type.headline, color: palette.onAccent },
  submitTextDisabled: { color: palette.textDisabled },
  submitHint: { ...type.caption, color: palette.textMeta, textAlign: 'center', marginTop: space[2] },
});
