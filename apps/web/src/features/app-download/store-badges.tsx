"use client";

import Image from "next/image";

import {
  APP_DOWNLOAD_ATTR,
  APP_DOWNLOAD_STORE_ATTR,
  goHref,
  STORE_ORDER,
  type AppStore,
  type StoreLinkSurface,
} from "@/lib/app-download/store-links";

import { useCampaignSearch } from "./use-campaign-search";

// 애플·구글이 배포하는 한국어 공식 배지를 그대로 쓴다(직접 그린 대체 배지는 두 회사의
// 브랜드 지침 위반). 너비는 원본 비율(App Store 129.7:40, Google Play 646:192)을 높이 44에 맞춘 값이다.
// Google 배지는 원본 PNG에 들어 있던 위아래 투명 여백을 잘라내 두 배지의 검은 상자
// 높이가 같아지게 맞췄다. 지침이 요구하는 여백은 CSS gap으로 확보한다.
const BADGE_ART: Record<AppStore, { src: string; alt: string; width: number }> = {
  app_store: { src: "/badges/app-store-ko.svg", alt: "App Store에서 다운로드", width: 143 },
  google_play: { src: "/badges/google-play-ko.png", alt: "Google Play에서 다운로드", width: 148 },
};

/**
 * 두 스토어 배지를 나란히 건다. 새 탭을 열지 않는다 — 유입의 대부분이 인스타그램 인앱
 * 브라우저이고 거기서는 새 탭 요청이 막히는 경우가 있다. 같은 탭 이동은 iOS·안드로이드
 * 모두 스토어 앱으로 넘어간다.
 */
export function StoreBadges({ surface, className = "" }: { surface: StoreLinkSurface; className?: string }) {
  const search = useCampaignSearch();

  return (
    <div className={`flex flex-wrap items-center gap-3 ${className}`}>
      {STORE_ORDER.map((store) => (
        <a
          key={store}
          href={goHref(store, surface, search)}
          {...{ [APP_DOWNLOAD_ATTR]: surface, [APP_DOWNLOAD_STORE_ATTR]: store }}
          className="inline-flex rounded-[10px] transition hover:-translate-y-0.5 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-[#3182f6]"
        >
          <Image {...BADGE_ART[store]} alt={BADGE_ART[store].alt} height={44} />
        </a>
      ))}
    </div>
  );
}

/** 설치 화면(/app)으로 가는 QR. 컴퓨터로 보는 사람에게 배지와 함께 보인다. */
export function AppQr({ size, className = "rounded-xl border border-[#e5e8eb] bg-white p-2" }: { size: number; className?: string }) {
  return <Image src="/site/app-qr.svg" alt="앱 설치 QR 코드" width={size} height={size} unoptimized className={className} />;
}
