import { Tabs } from 'expo-router';
import React from 'react';

import { tabButton, tabIcon, useTabBarStyle } from '@/components/ui/tab-bar';
import { useHideTabBarForFirstUser } from '@/hooks/use-first-time-user';
import { useSpotlightTarget } from '@/hooks/use-spotlight-target';
import { useUnreadNotifications } from '@/hooks/use-unread-notifications';
import { useWarmTabs } from '@/hooks/use-warm-tabs';
import { logEvent } from '@/lib/analytics';
import { translate as t } from '@/lib/i18n';
import { TARGET } from '@/lib/spotlight-targets';
import { WARM_ORDER } from '@/lib/tab-warmup';

const VISIBLE = ['index', ...WARM_ORDER] as const;
const ICONS = {
  // pen의 집과 슬레이트는 그림으로 두고 선택 색은 다른 아이콘처럼 입힌다(SOMA-942, SOMA-1188).
  index: require('@/assets/images/tab-home.png'),
  practice: require('@/assets/images/tab-practice.png'),
  challenges: 'trophy-outline',
  community: { feather: 'users' },
  profile: 'person-outline',
} as const;

/**
 * 하단 탭 — 홈 / 연습 / 챌린지 / 커뮤니티 / 프로필. 모양은 공통 부품 components/ui/tab-bar.
 *
 * 앱을 열면 홈('/')이 열린다. 연습 탭은 맨 위 「리딩 | 코칭」으로 예전 리딩·코칭 탭을 고른다(app/(tabs)/practice).
 * 게시판은 커뮤니티(community), 챌린지는 예전 라우트(challenges)다 — 챌린지 탭으로 오는 딥링크·푸시가 그대로 열린다(SOMA-1121).
 *
 * iOS 는 글자 없는 아이콘 탭, 안드로이드는 아이콘 아래 탭 이름(디자인 시스템 「의도된 차이」). 탭마다 화면 읽기 이름(tabBarAccessibilityLabel)과
 * 누름 기록 이름(ph-label)을 단다(SOMA-770 피드백 9). 탭을 누르면 tab_select { tab } 을 남긴다.
 *
 * 이 폴더에는 탭바에 보이는 화면만 둔다. expo-router 58 부터 숨긴 탭(`href: null`)을 열면 첫 탭인 홈으로 되돌린다.
 */
export default function TabLayout() {
  const tabBarStyle = useTabBarStyle();
  // 읽지 않은 알림 묶음 수 — 커뮤니티 탭 배지(challenge.notification).
  const unread = useUnreadNotifications();
  // 홈 「첫 연습 끝」 안내가 연습 탭 한 곳만 비춘다 — 탭바는 홈 화면 밖이라 자리를 재서 남겨 둔다(SOMA-748, SOMA-1292).
  const practiceTarget = useSpotlightTarget(TARGET.tabReading);
  // 첫 홈·첫 연습 중(첫 사용자)에는 하단바를 숨긴다. 첫 연습을 마치거나 「먼저 둘러볼게요」를 고르면 다시 보인다(SOMA-1292).
  // 아직 모를 때(unknown)는 숨기지 않는다 — 기존 사용자의 하단바가 깜빡이지 않게.
  // 진행 중인 연습(나누는 중·나눈 대본, 노트 전 코칭)이 있는 첫 사용자도 숨기지 않는다 — 첫 홈엔 연습 탭으로 돌아갈 길이 없다.
  const hideTabBar = useHideTabBarForFirstUser();
  // 홈이 뜬 뒤 나머지 탭을 하나씩 뒤에서 미리 만든다 — 처음 눌러도 바로 뜨게(lib/tab-warmup).
  const warm = useWarmTabs();

  return (
    // 뒤로가기는 들어온 순서대로 돌아간다. 기본값(firstRoute)은 어느 탭에서든 홈으로 보낸다.
    <Tabs
      backBehavior="history"
      screenOptions={{
        tabBarStyle: hideTabBar ? { ...tabBarStyle, display: 'none' } : tabBarStyle,
        tabBarShowLabel: false,
        headerShown: false,
      }}
      screenListeners={({ route }) => ({
        tabPress: () => {
          // 측정 이벤트에서는 홈만 라우트와 이름이 다르다.
          const name = route.name;
          if (Object.hasOwn(ICONS, name)) logEvent('tab_select', { tab: name === 'index' ? 'home' : name });
        },
      })}>
      {VISIBLE.map((name) => {
        // 챌린지 누름 기록은 예전 이름(tab_challenge)을 유지한다.
        const key = name === 'index' ? 'home' : name === 'challenges' ? 'challenge' : name;
        const title = t(`tabs.${key}`);
        const options = {
          title,
          tabBarAccessibilityLabel: title,
          tabBarButton: tabButton(`tab_${key}`),
          tabBarIcon: tabIcon(ICONS[name], title, {
            target: name === 'practice' ? practiceTarget : undefined,
            badge: name === 'community' ? unread.badge : undefined,
          }),
          ...(name !== 'index' && { lazy: !warm.has(name) }),
        };
        return <Tabs.Screen key={name} name={name} options={options} />;
      })}
      {/* 기록·예전 촬영 자리는 탭바에서 빠졌지만 라우트는 남겨 다른 화면에서 접근 가능하게 둔다. */}
      <Tabs.Screen name="history" options={{ href: null }} />
      {/* 예전 리딩·코칭 탭 주소 — 연습 탭의 그쪽으로 넘긴다(서버 공지 버튼·옛 딥링크). */}
      <Tabs.Screen name="reading" options={{ href: null }} />
      <Tabs.Screen name="coaching" options={{ href: null }} />
      <Tabs.Screen name="record" options={{ href: null }} />
    </Tabs>
  );
}
