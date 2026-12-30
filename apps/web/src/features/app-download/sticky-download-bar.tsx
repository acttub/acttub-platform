"use client";

import { useEffect, useState } from "react";

import { AppLink } from "./app-download-button";

export function StickyDownloadBar({ heroId }: { heroId: string }) {
  const [visible, setVisible] = useState(false);

  useEffect(() => {
    if (typeof IntersectionObserver === "undefined") return;

    const hero = document.getElementById(heroId);
    if (!hero) return;

    // 히어로가 고정 헤더 밑에 가려져도 IntersectionObserver 는 "닿아 있다 = 보인다" 로 친다.
    // 관찰 영역 위쪽을 헤더 높이만큼 줄여서, 히어로가 헤더 밑으로 들어간 순간부터 "안 보인다" 로 본다.
    const observer = new IntersectionObserver(([entry]) => setVisible(!entry.isIntersecting), {
      rootMargin: "-80px 0px 0px 0px",
    });
    observer.observe(hero);
    return () => observer.disconnect();
  }, [heroId]);

  return (
    <div
      aria-hidden={!visible}
      className={`fixed inset-x-0 bottom-0 z-30 border-t border-[#edf0f3] bg-white/95 px-5 pt-3 pb-[calc(12px+env(safe-area-inset-bottom))] shadow-[0_-12px_32px_rgba(25,31,40,0.1)] backdrop-blur-xl transition-transform duration-300 sm:hidden ${visible ? "translate-y-0" : "pointer-events-none translate-y-full"}`}
    >
      <div className="mx-auto flex max-w-md items-center justify-between gap-4">
        <div className="min-w-0">
          <p className="text-[15px] font-black text-[#191f28]">Acttub 앱</p>
          <p className="mt-0.5 text-xs font-medium text-[#8b95a1]">iOS · Android 무료</p>
        </div>
        <AppLink
          surface="landing_sticky"
          className="inline-flex h-12 shrink-0 items-center justify-center rounded-[14px] bg-[#3182f6] px-5 text-[15px] font-black text-white shadow-[0_18px_40px_rgba(49,130,246,0.28)] transition hover:-translate-y-0.5 hover:bg-[#1b64da]"
        >
          앱 다운받기
        </AppLink>
      </div>
    </div>
  );
}
