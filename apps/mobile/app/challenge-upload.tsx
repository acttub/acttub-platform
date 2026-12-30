import Feather from '@expo/vector-icons/Feather';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { VideoView } from 'expo-video';
import { useCallback, useEffect, useRef, useState } from 'react';
import { BackHandler, Pressable, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { runTask } from '@/lib/run-task';
import { useAppDialog } from '@/components/app-dialog';
import { useCommunityPrompt } from '@/hooks/use-community-prompt';
import { readLibraryVideo, useLibraryVideo } from '@/hooks/use-library-video';
import { usePreviewPlayer } from '@/hooks/use-preview-player';
import { useEntryShare } from '@/components/entry-share-sheet';
import { KeyboardAwareScroll } from '@/components/keyboard-aware-scroll';
import { setPickedVideo } from '@/lib/practice/picked-video';
import { ChallengeDone } from '@/components/challenge-done';
import { PrimaryButton, SecondaryButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { BlueSwitch } from '@/components/ui/list-rows';
import { SelectCard } from '@/components/ui/select-card';
import { TextField } from '@/components/ui/text-field';
import { KeyboardLift } from '@/components/keyboard-lift';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { browseFailure, browseFailureMessage, canRetryBrowse, dDayLabel, isEnded, type BrowseFailure } from '@/lib/challenge/browse';
import {
  buildEntryBody,
  canSubmitEntry,
  captionTooLong,
  entryFailure,
  entryFailureMessage,
  entryFingerprint,
  videoTooLong,
  videoTooShort,
} from '@/lib/challenge/entry';
import {
  CHALLENGE_FUNNEL_EVENTS,
  submitFailedParams,
  uploadExitParams,
  uploadFailedParams,
  uploadParams,
  visibilityParams,
} from '@/lib/challenge/funnel';
import { hasFinishedFirstChallenge, markFirstChallengeFinished } from '@/lib/challenge/intro-state';
import { CAPTION_MAX, type ChallengeDetail, type EntryVisibility } from '@/lib/challenge/types';
import { useAuth } from '@/lib/auth';
import { resultDay } from '@/lib/challenge/week-result';
import { translate as t, translateList } from '@/lib/i18n';
import { flushLibraryUploads, localCopyFor, saveRecordingToLibrary } from '@/lib/library/library-runner';
import { canRetryUpload } from '@/lib/library/upload-queue';
import { videoErrorMessage, videoRejectDialog } from '@/lib/library/video-checks';
import { takeRecordedVideo } from '@/lib/recorded-video';
import { attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';

/**
 * A18.1·A18.2 올리기 → A18.3 완료(challenge.entry).
 *
 * 영상은 보관함의 확정된 영상(video_id)이거나 방금 찍은 것이다 — 찍은 것은 보관함 큐가 확정한
 * 뒤에 올린다(영상은 연습과 같은 videos 를 쓴다). 공개 범위는 여기서 **명시적으로** 고른다.
 * 같은 시도의 재전송은 같은 요청 id 라 참여작은 하나다. 완료 문구는 공개와 비공개가 다르다.
 *
 * SOMA-748(h9wxCz·bu9BAX·oiXiqF): 큰 썸네일 줄, 「나만 보기」·「공개」 선택지(체크 동그라미), 완료는 pen 10-11 「비공개로 저장했어요」 모양(가운데 액티+체크, 안내 알약).
 * 디자인은 「나만 보기」를 기본으로 골라 두지만 정본(challenge/entry)이 "미리 선택 없음"이라 고르기 전까지 비워 둔다.
 */
export default function ChallengeUploadScreen() {
  const router = useRouter();
  const { user } = useAuth();
  const params = useLocalSearchParams<{ challengeId?: string; videoId?: string; line?: string; work?: string }>();
  const challengeId = params.challengeId ?? null;

  const [challenge, setChallenge] = useState<ChallengeDetail | null>(null);
  const scrollRef = useRef<ScrollViewInstance>(null);
  const [challengeFailure, setChallengeFailure] = useState<BrowseFailure | null>(null);
  // 방금 찍은 영상은 보관함 큐가 확정해 줄 때까지 기다린다. 실패하면 까닭이 온다.
  const [pendingId, setPendingId] = useState<string | null>(null);
  const library = useLibraryVideo(pendingId, user?.id);
  const videoId = params.videoId ?? library.videoId;
  const canUpload = canRetryUpload(library.error);
  const [localUri, setLocalUri] = useState<string | null>(null);
  // 방금 카메라로 찍어 온 영상이면 「다시 찍기」를 보인다(11/2 QA — 찍은 뒤 다시 찍을 길이 없었다).
  const [fromCamera, setFromCamera] = useState(false);
  const [caption, setCaption] = useState('');
  // pen C9.16·C9.17 — 「공개」가 위에 있고 먼저 골라져 있다.
  const [visibility, setVisibility] = useState<EntryVisibility | null>('public');
  /** 얼굴 모자이크(SOMA-809) — 공개를 고르면 보이는 켜기 버튼. 기본 꺼짐이고 공개일 때만 요청에 실린다. */
  const [faceMosaic, setFaceMosaic] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** 방금 만든 참여작 — 있으면 완료 화면이다. */
  const [created, setCreated] = useState<{ id: string; visibility: EntryVisibility; faceMosaic: boolean; first: boolean } | null>(null);
  const { alert, dialog } = useAppDialog();
  const entryShare = useEntryShare(params.line ?? '', () => void alert({ title: t('entryShare.title'), message: t('entryShare.none') }));
  // 완료 화면에서 게시판으로 이어 주기(SOMA-1054) — 작품 대신 그 주 대사 한 줄을 넣는다. 회원이 아니면 줄이 없다.
  const communityPrompt = useCommunityPrompt('challenge_done', !!created, { line: challenge?.line ?? params.line ?? '' });
  const attemptRef = useRef<RequestAttempt | null>(null);
  const lockRef = useRef(false);
  /**
   * 올리는 중에 [올리기]를 눌러 두면 영상이 확정되는 대로 그대로 올린다(11/27 — 올리는 중에 떠난 사람이 많았다).
   * ref 는 다시 누름을 바로 막고, 화면이 정리되면 내려 떠난 뒤에는 올리지 않는다.
   */
  const [queued, setQueued] = useState(false);
  const queuedRef = useRef(false);
  const releaseQueue = () => {
    queuedRef.current = false;
    setQueued(false);
  };

  // 제출 없이 떠나면 어디까지 왔는지 남긴다(SOMA-698). 마지막 상태를 ref 에 두고 화면이 정리될 때 보낸다.
  const exitRef = useRef({
    openedAt: Date.now(),
    hasVideo: false,
    uploading: false,
    visibility: null as EntryVisibility | null,
    created: false,
    queued: false,
  });
  useEffect(() => {
    exitRef.current = {
      ...exitRef.current,
      hasVideo: Boolean(videoId || pendingId),
      uploading: Boolean(pendingId && !videoId),
      visibility,
      created: Boolean(created),
      queued,
    };
  });
  useEffect(
    () => () => {
      queuedRef.current = false;
      const last = exitRef.current;
      if (last.created) return;
      logEvent(CHALLENGE_FUNNEL_EVENTS.uploadExit, uploadExitParams({ ...last, now: Date.now() }));
    },
    [],
  );

  const player = usePreviewPlayer(localUri);

  // 방금 찍은 영상은 보관함에 저장해 확정되기를 기다린다(영상은 보관함에 남는다).
  useEffect(() => {
    const recorded = takeRecordedVideo();
    if (!recorded || !user?.id || params.videoId) return;
    setFromCamera(true);
    const fail = (message: string) => {
      setLocalUri(recorded.uri);
      setError(message);
    };
    if (videoTooLong(recorded.durationMs)) {
      logEvent(CHALLENGE_FUNNEL_EVENTS.uploadFailed, uploadFailedParams('video_too_long'));
      fail(t('challengeUpload.errTooLong'));
      return;
    }
    if (videoTooShort(recorded.durationMs)) {
      fail(t('challengeUpload.errTooShort'));
      return;
    }
    logEvent(CHALLENGE_FUNNEL_EVENTS.uploadStarted, uploadParams('new'));
    void saveRecordingToLibrary({ uri: recorded.uri, durationMs: recorded.durationMs, owner: user.id }).then((outcome) => {
      if (outcome.kind === 'queued') {
        // 보관함으로 옮겼으니 미리보기도 옮긴 파일로 튼다.
        setLocalUri(outcome.entry.uri);
        setPendingId(outcome.entry.id);
        return;
      }
      logEvent(CHALLENGE_FUNNEL_EVENTS.uploadFailed, uploadFailedParams(outcome.code));
      fail(videoRejectDialog(outcome.code).title);
    });
  }, [params.videoId, user?.id]);

  useEffect(() => {
    if (library.videoId) logEvent(CHALLENGE_FUNNEL_EVENTS.uploadSucceeded, uploadParams('new'));
  }, [library.videoId]);

  // 보관함에서 고른 영상은 이미 올라가 있다 — 업로드 단계를 통과한 것으로 센다(SOMA-616).
  useEffect(() => {
    if (params.videoId) logEvent(CHALLENGE_FUNNEL_EVENTS.uploadSucceeded, uploadParams('library'));
  }, [params.videoId]);

  // 보관함에서 고른 영상은 기기 복사본이 있으면 미리보기로 쓴다.
  useEffect(() => {
    if (!params.videoId) return;
    void localCopyFor(params.videoId).then((uri) => uri && setLocalUri(uri));
  }, [params.videoId]);

  const loadChallenge = useCallback(() => {
    if (!challengeId) return;
    setChallengeFailure(null);
    api.getChallenge(challengeId).then(setChallenge, (e) => setChallengeFailure(browseFailure(e)));
  }, [challengeId]);
  useEffect(loadChallenge, [loadChallenge]);

  const chooseVisibility = (next: EntryVisibility) => {
    if (next !== visibility) logEvent(CHALLENGE_FUNNEL_EVENTS.visibilitySelected, visibilityParams(next));
    setVisibility(next);
  };

  // 나만 보기를 고르면 얼굴을 가리고 공개하는 길을 바로 아래에 보여 준다(SOMA-1136).
  // 비공개 참여작이 절반이고 모자이크는 공개를 고른 뒤에만 보여 거의 쓰이지 않았다.
  const suggestShown = useRef(false);
  useEffect(() => {
    if (visibility !== 'private' || suggestShown.current) return;
    suggestShown.current = true;
    logEvent(CHALLENGE_FUNNEL_EVENTS.mosaicSuggestShown, {});
  }, [visibility]);
  const acceptMosaicSuggest = () => {
    logEvent(CHALLENGE_FUNNEL_EVENTS.mosaicSuggestAccepted, {});
    chooseVisibility('public');
    setFaceMosaic(true);
  };

  // 찍은 영상은 보관함에 남는다 — 카메라를 다시 열어 새로 찍으면 그 영상으로 올린다.
  const retake = () => {
    if (!challengeId) return;
    router.replace({
      pathname: '/record-video',
      params: { mode: 'challenge', challengeId, line: challenge?.line ?? params.line ?? '', work: params.work ?? '' },
    });
  };

  const userId = user?.id;
  const submit = useCallback(async () => {
    if (!challengeId || lockRef.current || submitting) return;
    if (!visibility) return;
    if (!videoId) {
      // 아직 올리는 중이면 기다림으로 바꾸고 한 번 밀어 본다. 확정되면 아래 효과가 이 경로를 다시 부른다.
      // 밀기가 끝났는데도 확정이 없으면 이번 업로드는 실패한 것이라 안내하고 기다림을 푼다.
      if (queuedRef.current) return;
      queuedRef.current = true;
      setQueued(true);
      setError(null);
      if (!pendingId || !userId) return releaseQueue();
      await flushLibraryUploads(userId);
      const video = await readLibraryVideo(userId, pendingId).catch(() => null);
      if (!queuedRef.current || video?.state === 'ready') return; // 떠났거나 확정돼 올리기로 넘어간다
      releaseQueue();
      logEvent(CHALLENGE_FUNNEL_EVENTS.uploadFailed, uploadFailedParams('still_uploading'));
      // 실패한 까닭은 화면이 따로 보인다(library.error).
      if (video?.state !== 'failed') setError(t('challengeUpload.waitingVideo'));
      return;
    }
    lockRef.current = true;
    setSubmitting(true);
    setError(null);
    await runTask(
      async () => {
        const body = buildEntryBody({ requestId: 'pending', videoId, caption, visibility, faceMosaic });
        const attempt = attemptFor(attemptRef.current, entryFingerprint(body), newRequestId);
        attemptRef.current = attempt;
        const entry = await api.createEntry(challengeId, { ...body, request_id: attempt.requestId });
        logEvent('challenge_entry_created', { visibility });
        const first = !(await hasFinishedFirstChallenge());
        void markFirstChallengeFinished();
        setCreated({ id: entry.id, visibility, faceMosaic: body.face_mosaic === true, first });
      },
      (e) => {
        const failure = entryFailure(e);
        logEvent(CHALLENGE_FUNNEL_EVENTS.submitFailed, submitFailedParams(failure));
        if (failure.kind === 'fingerprint_mismatch') attemptRef.current = null;
        setError(entryFailureMessage(failure));
      },
      () => {
        lockRef.current = false;
        setSubmitting(false);
      },
    );
  }, [caption, challengeId, faceMosaic, pendingId, submitting, userId, videoId, visibility]);

  // 기다리던 영상이 확정되면 곧바로 같은 올리기 경로로 한 번 보낸다. 그사이 캡션이 길어졌거나 챌린지가 끝났으면 올리지 않고 푼다.
  const ended = useRenderSnapshot(() => !!challenge && isEnded(challenge));
  const deadline = useRenderSnapshot(() => challenge && dDayLabel(challenge));
  useEffect(() => {
    if (!queued || !videoId || !queuedRef.current) return;
    releaseQueue();
    if (!challenge || ended || !canSubmitEntry({ videoId, visibility, caption })) return;
    void submit();
  }, [queued, videoId, submit, challenge, ended, visibility, caption]);

  // 올리기를 마친 뒤 뒤로 가면 촬영 화면으로 돌아갔다(10/28 폰 확인). 완료 화면에서 뒤로는 챌린지(없으면 홈)로 간다.
  useEffect(() => {
    if (!created) return;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      if (challengeId) router.dismissTo({ pathname: '/challenge-detail', params: { id: challengeId } });
      else router.dismissTo('/');
      return true;
    });
    return () => sub.remove();
  }, [created, challengeId, router]);

  if (created) {
    const day = challenge ? resultDay(challenge.ends_at) : null;
    const date = day
      ? t('challengeDone.date', { month: day.month, day: day.day, weekday: translateList('challengeDone.weekdays')[day.weekday] ?? '' })
      : null;
    const isPublic = created.visibility === 'public';
    const line = challenge?.line ?? params.line ?? '';
    const parts = [
      line ? `“${line}”` : '',
      created.first ? t(isPublic ? 'challengeDone.visPublic' : 'challengeUpload.optPrivate') : '',
      isPublic ? (date ? t('challengeDone.resultAt', { date }) : '') : created.first ? '' : t('challengeDone.onlyMe'),
      created.faceMosaic ? t('challengeUpload.doneSubMosaic') : '',
    ].filter(Boolean);
    const share = () => {
      logEvent('challenge_upload_share', { visibility: created.visibility });
      void entryShare.openById(created.id);
    };
    // 코칭은 기존 올리기(/upload) 흐름으로 이어진다 — 방금 올린 챌린지 영상을 새 연습의 영상으로 미리 골라 둔다.
    const coachWithThis = () => {
      if (videoId) setPickedVideo({ videoId, pendingId: null, uri: localUri, playbackUrl: null, durationMs: null });
      router.push('/upload');
    };
    return (
      <>
        {/* iOS 밀어서 뒤로도 촬영 화면으로 가지 않게 막는다 — 완료 화면의 버튼으로 나간다. */}
        <Stack.Screen options={{ gestureEnabled: false }} />
        <ChallengeDone
          title={created.first ? t('challengeDone.titleFirst') : t(isPublic ? 'challengeDone.titlePublic' : 'challengeDone.titlePrivate')}
          sub={parts.join(' · ')}
          rows={[
            ...(isPublic ? [{ key: 'share', icon: 'share-2' as const, title: t('challengeDone.share'), sub: t('challengeDone.shareSub'), onPress: share }] : []),
            { key: 'coach', icon: 'video' as const, title: t('challengeDone.coach'), sub: t('challengeDone.coachSub'), onPress: coachWithThis },
            ...(challengeId
              ? [
                  {
                    key: 'others',
                    icon: 'play' as const,
                    title: t('challengeDone.others'),
                    sub: t('challengeDone.othersSub'),
                    onPress: () => router.replace({ pathname: '/challenge-play', params: { id: challengeId } }),
                  },
                ]
              : []),
            ...(communityPrompt.visible
              ? [
                  // 챌린지가 있으면 물어보기는 「이 대사 이야기」에서 한다(SOMA-1308) — 둘 다 두면 여섯 줄이 돼 마지막 줄이 아래 버튼에 가린다.
                  ...(challengeId
                    ? [
                        {
                          key: 'line',
                          icon: 'message-circle' as const,
                          title: t('communityLine.entry'),
                          sub: t('communityLine.entrySub'),
                          onPress: () => router.replace({ pathname: '/community-line', params: { id: challengeId } }),
                        },
                      ]
                    : []),
                  {
                    key: 'partner',
                    icon: 'users' as const,
                    title: t('communityPrompt.partner'),
                    sub: t('communityPrompt.partnerSub'),
                    onPress: () => communityPrompt.open('partner'),
                  },
                  ...(challengeId
                    ? []
                    : [
                        {
                          key: 'question',
                          icon: 'help-circle' as const,
                          title: t('communityPrompt.question'),
                          sub: t('communityPrompt.questionSub'),
                          onPress: () => communityPrompt.open('question'),
                        },
                      ]),
                ]
              : []),
          ]}
          onHome={() => router.dismissTo('/')}
        />
        {entryShare.sheet}
        {dialog}
      </>
    );
  }

  const uploading = Boolean(pendingId && !videoId && !library.error);
  // 올리는 중이어도 공개 범위가 골라져 있으면 누를 수 있다 — 눌러 두면 확정되는 대로 올린다.
  const ready = canSubmitEntry({ videoId: videoId ?? (canUpload ? pendingId : null), visibility, caption });

  return (
    <SafeAreaView style={styles.safe} edges={['bottom']}>
      <Stack.Screen options={{ headerShown: true, title: t('challengeUpload.title') }} />
      {/* 키보드가 뜨면 키보드 높이만큼 아래를 비워 캡션 칸과 「올리기」가 키보드 위에 남게 한다(iOS·안드로이드 같은 방식).
          예전엔 iOS를 스크롤 자동 인셋에 맡겨 「올리기」가 키보드 뒤에 숨었다. 캡션을 누르면 맨 아래까지 내려 칸이 보이게 한다. */}
      <KeyboardLift style={styles.body} aboveSafeBottom>
      <KeyboardAwareScroll ref={scrollRef} contentContainerStyle={styles.content}>
        <View style={styles.videoRow}>
          <View style={styles.thumbWrap}>
            {localUri ? (
              <VideoView style={styles.thumb} player={player} contentFit="cover" nativeControls={false} />
            ) : (
              <View style={[styles.thumb, styles.thumbEmpty]}>
                <Feather name="video" size={20} color={palette.iconFaint} />
              </View>
            )}
          </View>
          <View style={styles.videoText}>
            {!!challenge?.line && (
              <Text style={styles.videoLine} numberOfLines={4}>
                “{challenge.line}”
              </Text>
            )}
            {!!challenge && <Text style={[styles.videoSub, ended && styles.videoSubEnded]}>{deadline}</Text>}
            {fromCamera && !!challengeId && !submitting && (
              <Pressable
                onPress={retake}
                hitSlop={8}
                accessibilityRole="button"
                accessibilityLabel={t('challengeUpload.retake')}
                ph-label="challenge_upload_retake"
                style={styles.retake}>
                <Feather name="rotate-ccw" size={14} color={palette.blueDeep} />
                <Text style={styles.retakeText}>{t('challengeUpload.retake')}</Text>
              </Pressable>
            )}
          </View>
        </View>
        <Text style={styles.rangeLabel}>{t('challengeUpload.pickVisibility')}</Text>

        <SelectCard
          title={t('challengeUpload.optPublic')}
          sub={t('challengeUpload.optPublicSub')}
          selected={visibility === 'public'}
          onPress={() => chooseVisibility('public')}
        />
        <SelectCard
          title={t('challengeUpload.optPrivate')}
          sub={t('challengeUpload.optPrivateSub')}
          selected={visibility === 'private'}
          onPress={() => chooseVisibility('private')}
        />

        {visibility === 'private' && (
          <View style={styles.suggest}>
            <Text style={styles.mosaicTitle}>{t('challengeUpload.mosaicSuggestTitle')}</Text>
            <Text style={styles.optionSub}>{t('challengeUpload.mosaicSuggestSub')}</Text>
            <SecondaryButton label={t('challengeUpload.mosaicSuggestCta')} onPress={acceptMosaicSuggest} />
          </View>
        )}

        {/* 공개를 고르면 얼굴 모자이크를 켤 수 있다(SOMA-809). 켜면 다른 사람에게는 얼굴을 가린 사본만 간다. */}
        {visibility === 'public' && (
          <View style={styles.mosaicRow}>
            <View style={styles.flex}>
              <Text style={styles.mosaicTitle}>{t('challengeUpload.mosaicTitle')}</Text>
              <Text style={styles.optionSub}>{t('challengeUpload.mosaicSub')}</Text>
            </View>
            <BlueSwitch value={faceMosaic} onValueChange={setFaceMosaic} accessibilityLabel={t('challengeUpload.mosaicTitle')} />
          </View>
        )}

        <TextField
          style={styles.caption}
          placeholder={t('challengeUpload.captionPh')}
          accessibilityLabel={t('challengeUpload.captionPh')}
          value={caption}
          onChangeText={setCaption}
          onFocus={() => setTimeout(() => scrollRef.current?.scrollToEnd({ animated: true }), 250)}
          maxLength={CAPTION_MAX}
          multiline
        />
        <Text style={styles.counter}>{t('challengeUpload.captionCounter', { count: [...caption].length, max: CAPTION_MAX })}</Text>

        {uploading && <Text style={styles.hint}>{t(queued ? 'challengeUpload.queuedHint' : 'challengeUpload.uploadingHint')}</Text>}
        {!!library.error && !queued && (
          <InlineError
            message={videoErrorMessage(library.error)}
            onRetry={canUpload && user?.id ? () => void flushLibraryUploads(user.id) : undefined}
          />
        )}
        {!!challengeFailure && (
          <InlineError message={browseFailureMessage(challengeFailure)} onRetry={canRetryBrowse(challengeFailure) ? loadChallenge : undefined} />
        )}
        {captionTooLong(caption) && <InlineErrorLine message={t('challengeUpload.errInvalid')} />}
        {ended && <InlineErrorLine message={t('challengeUpload.errClosed')} />}
        {!!error && <InlineErrorLine message={error} />}
      </KeyboardAwareScroll>

      <CtaBar safeBottom={false}>
        {/* 챌린지를 못 찾았거나 끝났으면 올릴 곳이 없어 꺼 둔다. */}
        <PrimaryButton
          label={t('challengeUpload.submit')}
          onPress={() => void submit()}
          disabled={!ready || ended || !challenge}
          loading={submitting || queued}
          loadingLabel={t(queued ? 'challengeUpload.queued' : 'challengeUpload.submitting')}
        />
      </CtaBar>
      </KeyboardLift>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  body: { flex: 1 },
  flex: { flex: 1, gap: space[1] },
  content: { paddingHorizontal: space.gutter, paddingTop: space[2], gap: space[3], paddingBottom: space[4] },
  videoRow: { flexDirection: 'row', alignItems: 'flex-start', gap: space[3] },
  videoText: { flex: 1, minWidth: 0, gap: space[1.5] },
  videoLine: { ...type.body1Bold, color: palette.text },
  videoSub: { ...type.caption, color: palette.textMeta },
  videoSubEnded: { color: palette.danger },
  retake: { flexDirection: 'row', alignItems: 'center', gap: space[1], marginTop: space[2], alignSelf: 'flex-start' },
  retakeText: { ...type.captionBold, color: palette.blueDeep },
  rangeLabel: { ...type.body2Bold, color: palette.textSub, marginTop: space[2] },
  thumbWrap: { width: 72, height: 100, borderRadius: radius.md, overflow: 'hidden', backgroundColor: palette.textSub },
  thumb: { width: '100%', height: '100%' },
  thumbEmpty: { backgroundColor: palette.bgSoft, alignItems: 'center', justifyContent: 'center' },
  caption: { minHeight: 96, paddingTop: space[3], textAlignVertical: 'top', marginTop: space[1] },
  counter: { ...type.caption, color: palette.textMeta, textAlign: 'right', marginTop: -space[1] },
  hint: { ...type.caption, color: palette.textMeta },
  optionSub: { ...type.caption, color: palette.textMeta },
  mosaicRow: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[1] },
  mosaicTitle: { ...type.body1Bold, color: palette.text },
  // 바로 위 선택된 카드(파란 바탕)와 섞이지 않게 흰 바탕 테두리 칸으로 둔다.
  suggest: { gap: space[2], padding: space[4], borderRadius: radius.lg, borderWidth: 1, borderColor: palette.border, backgroundColor: palette.bg },
});
