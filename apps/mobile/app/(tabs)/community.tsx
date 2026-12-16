import { useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { Keyboard, StyleSheet, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { AdmissionsBoard } from '@/components/admissions-board';
import { AuditionBoard } from '@/components/audition-board';
import { CommunityBoard } from '@/components/community/community-board';
import { CommunitySectionTabs, isCommunitySection, type CommunitySection } from '@/components/community/community-sections';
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
 * `/community?section=<분류>` 로 오면 그 분류를 연다(홈 「게시판 더 보기」는 board). 연 뒤 주소에서 지워 같은 주소로 또 와도 다시 연다.
 * 게시판 목록을 받으면 가장 최근 글 시각을 본 것으로 적는다(SOMA-873 — 다른 화면이 새 글 점을 켤 때 쓴다).
 */
export default function CommunityScreen() {
  const router = useRouter();
  const tabBarSpace = useTabBarSpace();
  const [section, setSection] = useState<CommunitySection>('board');
  const [opened, setOpened] = useState<ReadonlySet<CommunitySection>>(() => new Set(['board']));

  const open = (next: CommunitySection) => {
    setSection(next);
    setOpened((was) => (was.has(next) ? was : new Set([...was, next])));
  };
  // 분류를 바꿀 때마다 키보드를 닫는다 — 숨긴 분류의 검색칸에 글자가 들어가지 않게(안드로이드는 숨긴 칸도 포커스를 쥔다).
  const pick = (next: CommunitySection) => {
    if (next === section) return;
    logEvent('community_section_select', { section: next });
    Keyboard.dismiss();
    open(next);
  };

  // 주소로 고른 분류는 그리는 중에 맞추고(주소 값이 바뀔 때 한 번), 다 그린 뒤 주소에서 지운다.
  const { section: asked } = useLocalSearchParams<{ section?: string }>();
  const [lastAsked, setLastAsked] = useState<string | undefined>();
  if (asked !== lastAsked) {
    setLastAsked(asked);
    if (isCommunitySection(asked)) open(asked);
  }
  useEffect(() => {
    if (!isCommunitySection(asked)) return;
    Keyboard.dismiss();
    router.setParams({ section: undefined });
  }, [asked, router]);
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
