import Feather from '@expo/vector-icons/Feather';
import { StyleSheet, Text, View } from 'react-native';

import { TextButton } from '@/components/ui/buttons';
import { SkeletonBlock } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useFreshVideo } from '@/hooks/use-fresh-video';
import { api } from '@/lib/api';
import { feedbackDurationLabel, feedbackVideoNotice } from '@/lib/feedback-request';
import { translate as t } from '@/lib/i18n';

/**
 * 피드백 요청 글의 영상 칸(SOMA-1307). 글을 열 때 서버에 재생 가능 여부를 묻는다(useFreshVideo). 철회·원본 삭제 뒤에는 이 칸이 안내
 * 문장으로 바뀌고 재생 길이 없다. 글쓴이에게만 「공개 철회」가 보인다.
 *
 * @param onWithdraw 확인 창과 철회 호출은 글 화면(대화 상자 소유자)이 한다. 성공하면 true.
 */
export function FeedbackVideoCard({
  postId,
  mine,
  onWithdraw,
}: {
  postId: string;
  mine: boolean;
  onWithdraw: () => Promise<boolean>;
}) {
  const { data: video, error, reload, opening, play, player } = useFreshVideo(postId, api.communityFeedbackVideo);
  const withdraw = async () => {
    if (await onWithdraw()) void reload();
  };

  const notice = video ? feedbackVideoNotice(video.status, mine) : null;
  const duration = video ? feedbackDurationLabel(video.duration_ms) : null;

  return (
    <View style={styles.card} accessibilityLabel={t('feedbackRequest.cardTitle')}>
      <View style={styles.head}>
        <Feather name="video" size={20} color={palette.blueDeep} />
        <Text style={styles.title}>{t('feedbackRequest.cardTitle')}</Text>
        {duration ? <Text style={styles.meta}>{duration}</Text> : null}
      </View>
      {error ? (
        <View style={styles.row}>
          <Text style={styles.notice}>{t('feedbackRequest.cardFail')}</Text>
          <TextButton label={t('feedbackRequest.cardRetry')} tone="accent" phLabel="feedback_video_retry" onPress={() => void reload()} />
        </View>
      ) : video === null ? (
        <SkeletonBlock width="100%" height={40} radius={radius.md} />
      ) : notice ? (
        <Text style={styles.notice}>{notice}</Text>
      ) : (
        <View style={styles.row}>
          <TextButton
            label={t('feedbackRequest.cardPlay')}
            accessibilityLabel={t('feedbackRequest.cardPlayA11y')}
            tone="accent"
            phLabel="feedback_video_play"
            loading={opening}
            onPress={() => void play()}
          />
        </View>
      )}
      {mine && video?.status === 'available' ? (
        <TextButton
          label={t('feedbackRequest.withdraw')}
          accessibilityLabel={t('feedbackRequest.withdrawA11y')}
          phLabel="feedback_video_withdraw"
          onPress={() => void withdraw()}
        />
      ) : null}
      {player}
    </View>
  );
}

const styles = StyleSheet.create({
  card: { gap: space[2], padding: space[3], borderRadius: radius.lg, backgroundColor: palette.bgSoft, marginTop: space[3] },
  head: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  title: { ...type.body2Bold, color: palette.text, flex: 1 },
  meta: { ...type.caption, color: palette.textMeta },
  row: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  notice: { ...type.body2, color: palette.textSub, flex: 1 },
});
