import { useRouter } from 'expo-router';
import { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { AdmissionsBoard } from '@/components/admissions-board';
import { AuditionBoard } from '@/components/audition-board';
import { CommunityBoard } from '@/components/community/community-board';
import { CommunitySectionTabs, type CommunitySection } from '@/components/community/community-sections';
import { MessageInboxButton } from '@/components/message-inbox-button';
import { NotificationBell } from '@/components/notification-bell';
import { NavHeader } from '@/components/ui/nav-header';
import { useTabBarSpace } from '@/components/ui/tab-bar';
import { palette } from '@/constants/palette';
import { logEvent } from '@/lib/analytics';
import { markBoardSeen } from '@/lib/community-seen';
import { translate as t } from '@/lib/i18n';

/**
 * 커뮤니티 탭(SOMA-1268) — 머리 아래 큰 분류 게시판·오디션·입시. 처음은 게시판이고, 세 분류는 나이·경력·언어와 상관없이 모두에게 보인다.
 * 오디션·입시는 처음 고를 때 받고, 한 번 연 분류는 감춰 두기만 해서 돌아오면 고른 칩·검색·스크롤이 그대로다.
 * 게시판 목록을 받으면 가장 최근 글 시각을 본 것으로 적는다(SOMA-873 — 다른 화면이 새 글 점을 켤 때 쓴다).
 */
export default function CommunityScreen() {
  const router = useRouter();
  const tabBarSpace = useTabBarSpace();
  const [section, setSection] = useState<CommunitySection>('board');
  const [opened, setOpened] = useState<ReadonlySet<CommunitySection>>(() => new Set(['board']));

  const pick = (next: CommunitySection) => {
    if (next === section) return;
    logEvent('community_section_select', { section: next });
    setSection(next);
    setOpened((was) => (was.has(next) ? was : new Set([...was, next])));
  };
  const pane = (key: CommunitySection) => [styles.flex, section !== key && styles.hidden];

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <NavHeader large title={t('tabs.community')} right={
          <View style={styles.headerRight}>
            <MessageInboxButton phLabel="community_inbox" />
            <NotificationBell phLabel="community_bell" />
          </View>
        } />
      <CommunitySectionTabs value={section} onChange={pick} />
      <View style={pane('board')}>
        <CommunityBoard
          bottomSpace={tabBarSpace}
          onWrite={() => router.push('/community-new')}
          onSeen={(latest) => {
            if (latest) void markBoardSeen(latest);
          }}
        />
      </View>
      {opened.has('auditions') && (
        <View style={pane('auditions')}>
          <AuditionBoard bottomSpace={tabBarSpace} />
        </View>
      )}
      {opened.has('admissions') && (
        <View style={pane('admissions')}>
          <AdmissionsBoard bottomSpace={tabBarSpace} />
        </View>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  flex: { flex: 1 },
  hidden: { display: 'none' },
  headerRight: { flexDirection: 'row', alignItems: 'center' },
});
