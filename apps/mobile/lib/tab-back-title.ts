import { translate as t } from './i18n.ts';

/** 탭 라우트 → 탭바에 적힌 이름. 탭바에서 뺀 라우트는 홈이다. */
const TAB_NAME: Record<string, string> = {
  index: 'tabs.home',
  practice: 'tabs.practice',
  challenges: 'tabs.challenge',
  community: 'tabs.community',
  profile: 'tabs.profile',
};

/**
 * 탭 묶음 화면의 제목 = 지금 보고 있는 탭 이름. iOS 는 다음 화면의 뒤로 버튼에 앞 화면 제목을 쓰는데, 제목이 없으면
 * 라우트 이름 "(tabs)"가 그대로 보였다.
 */
export function tabBackTitle(focusedTab: string | undefined): string {
  return t(TAB_NAME[focusedTab ?? 'index'] ?? 'tabs.home');
}
