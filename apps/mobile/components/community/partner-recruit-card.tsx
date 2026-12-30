import { StyleSheet, Text, View } from 'react-native';

import { Button } from '@/components/ui/buttons';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { practiceModeLabel, type PartnerRecruitment } from '@/lib/community';
import { translate as t } from '@/lib/i18n';

/**
 * 글 상세의 연습 파트너 모집 정보(SOMA-1309) — 모집 상태 배지 + 필요한 역할·가능한 시간대·연습 방식 세 줄.
 * 남의 글이 모집 중이면 「메시지로 문의하기」(글쓴이와 1:1 메시지), 내 글이 모집 중이면 「모집 마감하기」를 둔다.
 * 마감한 글은 안내 한 줄만 남고 버튼이 없다.
 */
export function PartnerRecruitCard({
  recruitment,
  mine,
  closing,
  onInquire,
  onClose,
}: {
  recruitment: PartnerRecruitment;
  mine: boolean;
  closing?: boolean;
  onInquire?: () => void;
  onClose: () => void;
}) {
  const open = recruitment.status === 'open';
  return (
    <View style={styles.card}>
      <View style={styles.head}>
        <Text style={[styles.badge, open ? styles.badgeOpen : styles.badgeClosed]}>
          {open ? t('community.recruitOpen') : t('community.recruitClosed')}
        </Text>
        <Text style={styles.headTitle}>{t('communityPost.recruitTitle')}</Text>
      </View>
      <Row label={t('communityPost.recruitRoles')} value={recruitment.roles} />
      <Row label={t('communityPost.recruitTime')} value={recruitment.time_slots} />
      <Row label={t('communityPost.recruitMode')} value={practiceModeLabel(recruitment.practice_mode)} />
      {!open ? <Text style={styles.closedLine}>{t('communityPost.recruitClosedLine')}</Text> : null}
      {open && !mine && onInquire ? (
        <Button size="md" label={t('communityPost.recruitInquire')} phLabel="community_recruit_inquire" onPress={onInquire} />
      ) : null}
      {open && mine ? (
        <Button
          size="md"
          variant="secondary"
          label={t('communityPost.recruitClose')}
          loading={closing}
          loadingLabel={t('loadingText.saving')}
          phLabel="community_recruit_close"
          onPress={onClose}
        />
      ) : null}
    </View>
  );
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <View style={styles.row}>
      <Text style={styles.rowLabel}>{label}</Text>
      <Text style={styles.rowValue} selectable>
        {value}
      </Text>
    </View>
  );
}

/** 목록 행의 모집 상태 알약(모집 중·마감). */
export function RecruitBadge({ status }: { status: string }) {
  const open = status === 'open';
  return (
    <Text style={[styles.badge, open ? styles.badgeOpen : styles.badgeClosed]}>
      {open ? t('community.recruitOpen') : t('community.recruitClosed')}
    </Text>
  );
}

const styles = StyleSheet.create({
  card: { gap: space[2], padding: space[3], borderRadius: radius.md, backgroundColor: palette.bgSoft },
  head: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  headTitle: { ...type.body2Bold, color: palette.text },
  row: { flexDirection: 'row', gap: space[2] },
  rowLabel: { ...type.body2, color: palette.textSub, width: 84 },
  rowValue: { ...type.body2, color: palette.text, flex: 1 },
  closedLine: { ...type.body2, color: palette.textSub },
  badge: {
    ...type.micro,
    alignSelf: 'flex-start',
    borderRadius: radius.xs,
    overflow: 'hidden',
    paddingHorizontal: space[1.5],
    paddingVertical: 2,
  },
  badgeOpen: { color: palette.blueDeep, backgroundColor: palette.blueSoft },
  badgeClosed: { color: palette.textSub, backgroundColor: palette.border },
});
