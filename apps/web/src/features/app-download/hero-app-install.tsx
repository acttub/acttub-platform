"use client";

import Link from "next/link";

import { FOCUS } from "@/features/site/ui";

import { AppLink } from "./app-download-button";
import { AppQr, StoreBadges } from "./store-badges";

/**
 * 랜딩 첫 화면의 앱 설치 묶음(SOMA-1087). 웹에서는 코칭·리딩을 하지 않으므로 모든 진입을 앱 설치로 보낸다.
 * 모바일은 설치 버튼, 데스크톱은 QR 과 스토어 배지, 그리고 로그인 링크. 귀속은 StoreBadges·/go/ios|android/landing_hero 를 그대로 쓴다.
 */
export function HeroAppInstall() {
  return (
    <>
      <AppLink
        surface="landing_hero"
        className={`mt-7 flex h-14 w-full items-center justify-center rounded-[14px] bg-[#4880ee] text-[17px] font-bold text-white lg:hidden ${FOCUS}`}
      >
        앱 열기 · 무료로 설치
      </AppLink>

      <div className="mt-9 hidden w-fit items-center gap-5 rounded-[22px] border border-[#edf0f3] bg-white p-[18px] pr-6 shadow-[0_6px_24px_rgba(72,128,238,0.08)] lg:flex">
        <AppQr size={112} />
        <div>
          <p className="text-[17px] font-extrabold">휴대폰 카메라로 찍으면 설치 화면으로 가요</p>
          <p className="mt-1 text-sm text-[#6b7684]">iPhone · Android 무료</p>
          <StoreBadges surface="landing_hero" className="mt-3" />
        </div>
      </div>

      <p className="mt-4 text-center text-[15px] font-semibold text-[#4e5968] lg:mt-5 lg:text-left lg:text-base">
        계정이 있나요?{" "}
        <Link href="/login" prefetch={false} className={`rounded font-bold text-[#3268d8] hover:underline ${FOCUS}`}>
          로그인
        </Link>
      </p>
    </>
  );
}
