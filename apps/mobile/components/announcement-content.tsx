import { Platform, StyleSheet, Text, View } from 'react-native';

import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { currentLanguage, dateLocale, translate as t } from '@/lib/i18n';
import { formatNoticeDate, rememberNotices, type Notice } from '@/lib/notices';
import { imageAssetOf, type PosterImageAsset } from '@/lib/poster';
import { screenApi } from '@/lib/screen-api';

const IMAGES: Record<PosterImageAsset, number> = {
  'mascot-reading': require('@/assets/images/mascot-reading.png'),
};

/** 포스터와 공지 상세 모두 서버 사진을 먼저 쓰고, 앱에 없는 그림 이름이면 칸을 숨긴다. */
export function announcementImage(item: Pick<Notice, 'image_url' | 'image_asset'>) {
  if (item.image_url) return { uri: item.image_url };
  const asset = imageAssetOf(item);
  return asset ? IMAGES[asset] : null;
}

export async function loadNotices() {
  const { notices } = await screenApi.getNotices({
    platform: Platform.OS === 'ios' ? 'ios' : 'android',
    locale: currentLanguage(),
  });
  rememberNotices(notices);
  return notices;
}

export function NoticeLoadError({ retry }: { retry: () => void }) {
  return (
    <StatusScreen
      title={t('notices.loadFail')}
      body={t('common.checkConnection')}
      primary={{ label: t('common.retry'), onPress: retry }}
    />
  );
}

export function NoticeMeta({ notice }: { notice: Notice }) {
  return (
    <View style={styles.row}>
      <Text style={[styles.status, notice.live && styles.live]}>{t(notice.live ? 'notices.live' : 'notices.ended')}</Text>
      <Text style={styles.date}>{formatNoticeDate(notice.published_at, dateLocale())}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  status: { ...type.captionBold, color: palette.textMeta },
  live: { color: palette.blueDeep },
  date: { ...type.caption, color: palette.textMeta },
});
