"use client";

import {
  APP_DOWNLOAD_ATTR,
  detectMobileOs,
  downloadHrefFor,
  type StoreLinkSurface,
} from "@/lib/app-download/store-links";
import { useBrowserValue } from "@/lib/react/use-browser-value";

import { useCampaignSearch } from "./use-campaign-search";

/**
 * 기기에 맞는 스토어 주소.
 *
 * 페이지가 빌드 시점에 굳는 정적 프리렌더라 기기는 하이드레이션 뒤에야 알 수 있다. 그래서 서버 스냅샷은 두
 * 스토어를 다 보여주는 `/app` 이고, 하이드레이션이 끝나면 아이폰은 App Store, 안드로이드는 Google Play 로 주소만
 * 갈아 끼운다. 버튼은 처음부터 같은 자리에 같은 글자로 있어 흔들리지 않고, 판별 전에 눌러도 `/app` 에서 두 배지를
 * 만나니 막다른 길이 아니다.
 */
export function useAppDownloadHref(surface: StoreLinkSurface): string {
  const search = useCampaignSearch();
  const os = useBrowserValue(() => detectMobileOs(navigator.userAgent, navigator.maxTouchPoints));
  return downloadHrefFor(os, surface, search);
}

/** 기기에 맞는 스토어로 바로 보내는 링크. next/link 를 쓰지 않는 이유는 주소가 외부 스토어로 바뀌기 때문이다. */
export function AppLink({ surface, ...props }: { surface: StoreLinkSurface } & React.ComponentProps<"a">) {
  // 하이드레이션 전에 인라인 스크립트가 이 표식을 보고 주소를 먼저 고친다.
  return <a href={useAppDownloadHref(surface)} {...{ [APP_DOWNLOAD_ATTR]: surface }} {...props} />;
}
