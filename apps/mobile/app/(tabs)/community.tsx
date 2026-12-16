import { useRouter } from 'expo-router';
import { StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { CommunityBoard } from '@/components/community/community-board';
import { DeadlinePreview } from '@/components/deadline-preview';
import { MessageInboxButton } from '@/components/message-inbox-button';
import { NotificationBell } from '@/components/notification-bell';
import { NavHeader } from '@/components/ui/nav-header';
import { useTabBarSpace } from '@/components/ui/tab-bar';
import { palette } from '@/constants/palette';
import { markBoardSeen } from '@/lib/community-seen';
import { translate as t } from '@/lib/i18n';

/**
 * 목록을 받으면 가장 최근 글 시각을 본 것으로 적는다(SOMA-873 — 다른 화면이 새 글 점을 켤 때 쓴다).
 */
export default function CommunityScreen() {
  const router = useRouter();
  const tabBarSpace = useTabBarSpace();
  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <NavHeader large title={t('tabs.community')} right={
          <View style={styles.headerRight}>
            <MessageInboxButton phLabel="community_inbox" />
            <NotificationBell phLabel="community_bell" />
          </View>
        } />
      <View style={styles.flex}>
        <CommunityBoard
          top={<DeadlinePreview />}
          bottomSpace={tabBarSpace}
          onWrite={() => router.push('/community-new')}
          onSeen={(latest) => {
            if (latest) void markBoardSeen(latest);
          }}
        />
      </View>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1 },
  headerRight: { flexDirection: 'row', alignItems: 'center' },
});
