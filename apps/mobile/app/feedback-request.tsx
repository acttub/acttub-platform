import Feather from '@expo/vector-icons/Feather';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { KeyboardLift } from '@/components/keyboard-lift';
import { PracticeVideoModal } from '@/components/practice-video-modal';
import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { Checkbox } from '@/components/ui/checkbox';
import { CtaBar } from '@/components/ui/cta-bar';
import { InfoBanner } from '@/components/ui/info-banner';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { SkeletonBlock } from '@/components/ui/skeleton';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useDiscardGuard } from '@/hooks/use-discard-guard';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import {
  QUESTION_MAX,
  canSubmitFeedbackRequest,
  feedbackDurationLabel,
  feedbackRequestFailure,
  type FeedbackRequestFailure,
} from '@/lib/feedback-request';
import { translate as t } from '@/lib/i18n';
import { attemptAfterFailure, attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { errorStatus } from '@/lib/api-request';

type VideoState = { kind: 'loading' } | { kind: 'ready'; durationMs: number | null; playable: boolean } | { kind: 'gone' } | { kind: 'error' };

/**
 * 연습 영상 피드백 요청(SOMA-1307) — 연습 기록 상세의 「피드백 요청」에서 영상 하나를 들고 온다.
 * 영상·궁금한 점·올라갈 모양(미리보기)과 얼굴·목소리 공개 안내를 한 화면에 보여 주고, 안내를 확인한 뒤에만 올릴 수 있다.
 * 올리기 버튼을 누르기 전에는 서버에 아무것도 남지 않는다. 취소하거나 뒤로 가면 그대로 버려진다.
 */
export default function FeedbackRequestScreen() {
  const router = useRouter();
  const { confirm, dialog } = useAppDialog();
  const { videoId } = useLocalSearchParams<{ videoId?: string }>();
  const [video, setVideo] = useState<VideoState>({ kind: 'loading' });
  const [question, setQuestion] = useState('');
  const [acknowledged, setAcknowledged] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<FeedbackRequestFailure | null>(null);
  const [opening, setOpening] = useState(false);
  const [playing, setPlaying] = useState<string | null>(null);

  /** 영상 상태를 새로 읽고 재생 주소를 돌려준다. 주소는 10분만 유효해 들고 있지 않고 누를 때마다 다시 받는다. */
  const fetchVideo = useCallback(async (): Promise<string | null> => {
    if (!videoId) {
      setVideo({ kind: 'gone' });
      return null;
    }
    const v = await api.getVideo(videoId).catch(() => null);
    if (!v) {
      setVideo({ kind: 'error' });
      return null;
    }
    const url = v.purged_at ? null : (v.playback_url ?? null);
    setVideo(v.purged_at ? { kind: 'gone' } : { kind: 'ready', durationMs: v.duration_ms ?? null, playable: url !== null });
    return url;
  }, [videoId]);

  const loadVideo = useCallback(async () => {
    setVideo({ kind: 'loading' });
    await fetchVideo();
  }, [fetchVideo]);

  const preview = async () => {
    setOpening(true);
    const url = await fetchVideo();
    setOpening(false);
    setPlaying(url);
  };

  useEffect(() => {
    void loadVideo();
  }, [loadVideo]);

  const ready = video.kind === 'ready' && canSubmitFeedbackRequest({ question, acknowledged });

  const release = useDiscardGuard(question.trim().length > 0, () =>
    confirm({ title: t('feedbackRequest.discardTitle'), confirmLabel: t('feedbackRequest.discardConfirm'), destructive: true }),
  );

  /** 답을 못 받은 올리기. 같은 질문을 다시 올리면 같은 요청 id 로 보낸다. */
  const attempt = useRef<RequestAttempt | null>(null);

  const submit = async () => {
    if (!ready || submitting || !videoId) return;
    setSubmitting(true);
    setFailure(null);
    try {
      const body = { video_id: videoId, question: question.trim() };
      attempt.current = attemptFor(attempt.current, JSON.stringify(body), newRequestId);
      const created = await api.createFeedbackRequest({ ...body, request_id: attempt.current.requestId });
      logEvent('feedback_request_post', {});
      release();
      router.replace({ pathname: '/community-post', params: { id: created.post_id } });
    } catch (e) {
      attempt.current = attemptAfterFailure(attempt.current, errorStatus(e));
      const reason = feedbackRequestFailure(e);
      if (reason === 'video_gone') setVideo({ kind: 'gone' });
      setFailure(reason);
    }
    setSubmitting(false);
  };

  const duration = video.kind === 'ready' ? feedbackDurationLabel(video.durationMs) : null;

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <NavHeader title={t('feedbackRequest.title')} left={<NavBackButton onPress={() => router.back()} />} />
      <KeyboardLift aboveSafeBottom>
        <ScrollView style={styles.scroll} contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
          <Text style={styles.label}>{t('feedbackRequest.videoSection')}</Text>
          {video.kind === 'loading' ? (
            <SkeletonBlock width="100%" height={64} radius={radius.lg} />
          ) : video.kind === 'error' ? (
            <InlineError message={t('feedbackRequest.videoLoadFail')} onRetry={() => void loadVideo()} />
          ) : video.kind === 'gone' ? (
            <InlineError message={t('feedbackRequest.videoGone')} />
          ) : (
            <View style={styles.videoCard}>
              <Feather name="video" size={22} color={palette.blueDeep} />
              <View style={styles.videoText}>
                <Text style={styles.videoTitle}>{t('feedbackRequest.videoLine')}</Text>
                {duration ? <Text style={styles.meta}>{duration}</Text> : null}
              </View>
              {video.playable ? (
                <TextButton
                  label={t('feedbackRequest.videoPlay')}
                  accessibilityLabel={t('feedbackRequest.videoPlayA11y')}
                  tone="accent"
                  phLabel="feedback_request_preview_video"
                  loading={opening}
                  onPress={() => void preview()}
                />
              ) : null}
            </View>
          )}

          <Text style={[styles.label, styles.gapTop]}>{t('feedbackRequest.questionLabel')}</Text>
          <TextField
            value={question}
            onChangeText={(v) => {
              setQuestion(v);
              if (failure === 'contact') setFailure(null);
            }}
            placeholder={t('feedbackRequest.questionPh')}
            accessibilityLabel={t('feedbackRequest.questionLabel')}
            multiline
            textAlignVertical="top"
            maxLength={QUESTION_MAX}
            error={failure === 'contact' ? t('feedbackRequest.contactError') : null}
            style={styles.questionInput}
          />
          <Text style={styles.counter}>{`${question.length} / ${QUESTION_MAX.toLocaleString('en-US')}`}</Text>

          <Text style={[styles.label, styles.gapTop]}>{t('feedbackRequest.previewLabel')}</Text>
          <View style={styles.preview} accessibilityLabel={t('feedbackRequest.previewLabel')}>
            <Text style={styles.previewTitle}>{t('feedbackRequest.previewTitle')}</Text>
            <Text style={styles.previewVideo}>{t('feedbackRequest.previewVideo')}</Text>
            <Text style={question.trim() ? styles.previewBody : styles.previewEmpty}>
              {question.trim() || t('feedbackRequest.previewEmpty')}
            </Text>
          </View>

          <InfoBanner
            style={styles.gapTop}
            icon="info"
            title={t('feedbackRequest.noticeTitle')}
            body={[t('feedbackRequest.noticeWho'), t('feedbackRequest.noticeOnly'), t('feedbackRequest.noticeWithdraw')].join('\n')}
          />
          <Pressable
            style={styles.ack}
            onPress={() => setAcknowledged((v) => !v)}
            accessibilityRole="checkbox"
            accessibilityState={{ checked: acknowledged }}
            accessibilityLabel={t('feedbackRequest.acknowledge')}
          >
            <Checkbox checked={acknowledged} />
            <Text style={styles.ackText}>{t('feedbackRequest.acknowledge')}</Text>
          </Pressable>
        </ScrollView>
        <CtaBar safeBottom={false}>
          {failure === 'other' || failure === 'member_only' ? (
            <InlineErrorLine message={failure === 'member_only' ? t('community.memberOnly') : t('feedbackRequest.submitFail')} />
          ) : null}
          <PrimaryButton
            label={t('feedbackRequest.submit')}
            loading={submitting}
            loadingLabel={t('loadingText.uploading')}
            disabled={!ready}
            phLabel="feedback_request_submit"
            onPress={() => void submit()}
          />
          <TextButton label={t('feedbackRequest.cancel')} phLabel="feedback_request_cancel" onPress={() => router.back()} />
        </CtaBar>
      </KeyboardLift>
      <PracticeVideoModal uri={playing} onClose={() => setPlaying(null)} />
      {dialog}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  scroll: { flex: 1 },
  body: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[6], gap: space[2] },
  label: { ...type.body2Bold, color: palette.text },
  gapTop: { marginTop: space[2] },
  videoCard: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    padding: space[3],
    borderRadius: radius.lg,
    backgroundColor: palette.bgSoft,
  },
  videoText: { flex: 1, gap: 2 },
  videoTitle: { ...type.body2Bold, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  questionInput: { height: 120, paddingTop: space[3], paddingBottom: space[3] },
  counter: { ...type.caption, color: palette.textMeta, textAlign: 'right' },
  preview: {
    gap: space[1],
    padding: space[3],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
  },
  previewTitle: { ...type.body2Bold, color: palette.text },
  previewVideo: { ...type.caption, color: palette.blueDeep },
  previewBody: { ...type.body2, color: palette.text },
  previewEmpty: { ...type.body2, color: palette.textMeta },
  ack: { flexDirection: 'row', alignItems: 'center', gap: space[2], paddingVertical: space[2] },
  ackText: { ...type.body2, color: palette.text, flex: 1 },
});
