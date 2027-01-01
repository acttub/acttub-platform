import {
  APP_DOWNLOAD_ATTR,
  APP_DOWNLOAD_FINAL_STORE_ATTR,
  APP_DOWNLOAD_STORE_ATTR,
  detectMobileOs,
  downloadHrefFor,
  goHref,
  storeHref,
  type AppStore,
  type StoreLinkSurface,
} from "./store-links";

// 하이드레이션을 기다리지 않고 앱 다운로드 링크를 올바른 주소로 보낸다. 이것이 없으면 React 가 붙기 전에 누른
// 사람이 스토어 대신 /app 으로 샌다.
//
// 앱이 import 하는 파일이 아니다. scripts/bundle-app-download.mjs 가 store-links 와 함께 한 줄로 묶어
// bootstrap.generated.ts 에 두고, 루트 레이아웃이 <head> 에 넣는다. 현재 URL 의 UTM 은 링크에만 싣고 저장소와
// 쿠키에는 쓰지 않는다.
const SELECTOR = `a[${APP_DOWNLOAD_ATTR}]`;

function hrefOf(link: Element): string {
  const surface = link.getAttribute(APP_DOWNLOAD_ATTR) as StoreLinkSurface;
  const search = location.search;
  const finalStore = link.getAttribute(APP_DOWNLOAD_FINAL_STORE_ATTR) as AppStore | null;
  if (finalStore) return storeHref(finalStore, surface, search);
  const store = link.getAttribute(APP_DOWNLOAD_STORE_ATTR) as AppStore | null;
  if (store) return goHref(store, surface, search);
  return downloadHrefFor(detectMobileOs(navigator.userAgent, navigator.maxTouchPoints), surface, search);
}

document.addEventListener(
  "click",
  (event) => {
    const link = (event.target as Element).closest(SELECTOR);
    if (!link) return;
    const href = hrefOf(link);
    link.setAttribute("href", href);
    // 새 탭·내려받기처럼 브라우저가 할 일이 따로 있으면 주소만 맞춰 두고 맡긴다.
    if (event.defaultPrevented || event.button) return;
    if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    if (link.getAttribute("target") === "_blank" || link.hasAttribute("download")) return;
    event.preventDefault();
    location.href = href;
  },
  true,
);

// <head> 에서 돌아 아직 링크가 없다. 다 그려지면 눌러 보기 전의 주소(길게 누르기·새 탭)도 맞춘다.
document.addEventListener("DOMContentLoaded", () => {
  for (const link of Array.from(document.querySelectorAll(SELECTOR))) link.setAttribute("href", hrefOf(link));
});
