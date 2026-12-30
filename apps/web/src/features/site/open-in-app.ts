import { downloadHrefFor, goHref, type MobileOs } from "@/lib/app-download/store-links";

// 공유 종류에 맞는 앱 경로와 스토어 유입 자리를 함께 정한다. 앱의 글 상세는 번호를 ?id= 로 받는다(apps/mobile/app/community-post.tsx).
const ROUTES = { entry_share: "entry/", post_share: "community-post?id=" } as const;
export type ShareSurface = keyof typeof ROUTES;

const APP_SCHEME = "actingapp";
/** apps/mobile/app.json 의 android.package 와 같아야 한다. */
const ANDROID_PACKAGE = "com.acttub.app";

export function appShareUrl(id: string, surface: ShareSurface, scheme = APP_SCHEME): string {
  return `${scheme}://${ROUTES[surface]}${encodeURIComponent(id)}`;
}

/**
 * "앱에서 보기"가 갈 곳. 스토어로 가는 길은 배지와 같은 `/go/<os>/<surface>` 를 거친다(스토어 주소의 정본과
 * Cloudflare 집계를 같이 쓴다).
 *
 * - iOS: 앱 주소를 열고, 앱이 없어 페이지가 그대로 보이면 `fallback` 으로 간다(호출하는 쪽이 시간을 잰다).
 * - 안드로이드: intent 주소 하나로 끝난다. 앱이 없으면 크롬이 `browser_fallback_url` 로 보낸다.
 * - 못 가리면(데스크톱): 두 스토어를 다 보여 주는 `/app`.
 */
export function openInAppTarget(os: MobileOs | null, id: string, origin: string, search = "", surface: ShareSurface = "entry_share") {
  switch (os) {
    case "ios":
      return { href: appShareUrl(id, surface), fallback: goHref("app_store", surface, search) };
    case "android": {
      const store = encodeURIComponent(origin + goHref("google_play", surface, search));
      const intent = `scheme=${APP_SCHEME};package=${ANDROID_PACKAGE};S.browser_fallback_url=${store}`;
      const href = `${appShareUrl(id, surface, "intent")}#Intent;${intent};end`;
      return { href, fallback: null };
    }
    case null:
      return { href: downloadHrefFor(null, surface, search), fallback: null };
  }
}
