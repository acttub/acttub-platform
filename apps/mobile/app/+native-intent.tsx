import { markEntryPath } from '@/lib/crashlytics';
import { isNaverReturnUrl } from '@/lib/naver-login';
import { pushId } from '@/lib/push-open';

/**
 * 앱으로 들어온 주소를 라우터가 열기 전에 거른다(expo-router).
 *
 * 화면 파일은 모두 주소가 있어서, 거르지 않으면 바깥 링크 하나로 아무 화면이나 열고 그 화면의 인자까지 정할 수 있다.
 * 그래서 바깥에 알려 준 주소(OUTSIDE_LINKS)만 열고 나머지는 홈으로 보낸다. 새 링크를 만들면 여기에 더한다.
 * 푸시를 눌러 여는 화면과 앱 안의 이동은 이 함수를 지나지 않는다(app/_layout 의 openPush).
 *
 * 네이버 로그인 결과(`actingapp://auth/naver?...`)는 화면이 아니라 열려 있는 브라우저 인증 세션의 답이다. 안드로이드에서는
 * 앱 링크로도 들어오므로 버린다(인증 세션은 같은 주소를 따로 받는다). 카카오·구글처럼 우리 스킴이 아닌 주소도 각 SDK 의 것이라 버린다.
 * 앱이 꺼져 있다가 그런 주소로 켜졌으면 홈이다.
 *
 * 들어온 주소는 크래시 기록에 먼저 남긴다 — 없는 주소로 켜진 크래시가 아무 기록 없이 왔다(SOMA-1091).
 */
export function redirectSystemPath({ path, initial }: { path: string; initial: boolean }) {
  markEntryPath(path, initial);
  const route = /^(?:actingapp:\/\/)?\/*([^?#]*)(?:\?([^#]*))?/.exec(path);
  const ours = path.startsWith('actingapp://') || path.startsWith('/');
  if (!route || !ours || isNaverReturnUrl(path)) return initial ? '/' : null;
  const [, screen, query = ''] = route;
  for (const link of OUTSIDE_LINKS) {
    const opened = link(screen.replace(/\/+$/, ''), query);
    if (opened) return opened;
  }
  return '/';
}

const ID = '[\\w-]+';

/** 바깥에서 열 수 있는 주소. 맞으면 앱 안 주소를 새로 만들어 준다 — 모르는 인자는 화면에 넘기지 않는다. */
const OUTSIDE_LINKS: ((screen: string, query: string) => string | null)[] = [
  // 참여작 공유. 웹 `/e/<id>` 의 「앱에서 보기」가 연다(apps/web features/entry-share).
  (screen) => (new RegExp(`^entry/${ID}$`).test(screen) ? `/${screen}` : null),
  // 게시글 공유. 웹 `/post/<id>` 의 「앱에서 보기」가 연다(apps/web features/site/open-in-app). 푸시와 같은 글 번호만 받는다.
  (screen, query) => {
    const id = screen === 'community-post' && pushId(param(query, 'id'));
    return id ? `/community-post?id=${id}` : null;
  },
  // 초대 코드(account.invite).
  (screen, query) => (screen === 'invite' ? withParam('/invite', query, 'code') : null),
  // 옛 분석 화면. 지금은 코치 화면으로 넘어간다(app/analyzing).
  (screen, query) => (screen === 'analyzing' ? withParam('/analyzing', query, 'practiceId') : null),
  // 개발 빌드의 화면 미리보기(docs/PRACTICE-FLOW).
  (screen, query) => (__DEV__ && screen === 'ui-preview' ? withParam('/ui-preview', query, 'go') : null),
];

function param(query: string, name: string): string | undefined {
  return new RegExp(`(?:^|&)${name}=(${ID})(?:&|$)`).exec(query)?.[1];
}

function withParam(screen: string, query: string, name: string): string {
  const value = param(query, name);
  return value ? `${screen}?${name}=${value}` : screen;
}
