"use client";

import Image from "next/image";
import Link from "next/link";
import { useState } from "react";

import wordmark from "@/assets/acttub-wordmark.png";
import { AccountLink } from "@/features/auth/account-link";
import { AppLink } from "@/features/app-download/app-download-button";
import { StoreBadges } from "@/features/app-download/store-badges";
import { BusinessInfo } from "@/features/business-info/business-info";

import { FOCUS, HomeLogo } from "./ui";

/**
 * 공개 페이지(홈·고객센터·요금)가 함께 쓰는 머리와 바닥(SOMA-834 웹 개편).
 * 웹은 앱 탭을 옮기지 않는다 — 가입 없이 해 보는 체험(리딩·코칭), 챌린지 소개, 요금, 고객센터, 계정, 앱 받기만 둔다.
 */
export const SITE_NAV = [
  { href: "/pricing", label: "요금" },
  { href: "/blog", label: "블로그" },
] as const;

type NavKey = "home" | "help" | "pricing" | "blog";

export function SiteHeader({ current = "home" }: { current?: NavKey }) {
  const [open, setOpen] = useState(false);

  // 흐림(backdrop-blur)은 스크롤할 때마다 뒤를 다시 그려 버벅임의 원인이 돼서 쓰지 않는다.
  return (
    <header className="sticky top-0 z-30 border-b border-[#edf0f3] bg-white">
      <div className="mx-auto flex h-16 max-w-[1200px] items-center gap-10 px-5 sm:h-[72px] sm:px-8">
        <HomeLogo className={`shrink-0 rounded ${FOCUS}`} />
        <nav aria-label="주요 메뉴" className="hidden items-center gap-7 text-[15px] font-semibold text-[#4e5968] lg:flex">
          {SITE_NAV.map((item) => (
            <Link
              key={item.href}
              href={item.href}
              aria-current={item.href === `/${current}` ? "page" : undefined}
              className={`rounded transition hover:text-[#191f28] aria-[current=page]:text-[#191f28] ${FOCUS}`}
            >
              {item.label}
            </Link>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-2 sm:gap-5">
          <Link
            href="/help"
            aria-current={current === "help" ? "page" : undefined}
            className={`hidden rounded text-[15px] font-semibold text-[#4e5968] transition hover:text-[#191f28] aria-[current=page]:text-[#191f28] lg:inline ${FOCUS}`}
          >
            고객센터
          </Link>
          <AccountLink
            className={`shrink-0 rounded text-sm font-semibold text-[#4e5968] transition hover:text-[#191f28] lg:text-[15px] ${FOCUS}`}
            memberClassName={`hidden shrink-0 rounded text-[15px] font-bold text-[#191f28] lg:inline ${FOCUS}`}
          />
          <AppLink
            surface="landing_header"
            className={`hidden h-11 items-center rounded-[14px] bg-[#e8f3ff] px-[18px] text-[15px] font-bold text-[#1b64da] transition hover:bg-[#d9eaff] lg:inline-flex ${FOCUS}`}
          >
            앱 받기
          </AppLink>
          <button
            type="button"
            aria-expanded={open}
            aria-controls="site-menu"
            aria-label={open ? "메뉴 닫기" : "메뉴 열기"}
            onClick={() => setOpen((v) => !v)}
            className={`flex h-10 w-10 flex-col items-center justify-center gap-[5px] rounded-lg lg:hidden ${FOCUS}`}
          >
            <span className="h-0.5 w-5 rounded bg-[#333d4b]" />
            <span className="h-0.5 w-5 rounded bg-[#333d4b]" />
            <span className="h-0.5 w-5 rounded bg-[#333d4b]" />
          </button>
        </div>
      </div>
      {open ? (
        <nav id="site-menu" aria-label="전체 메뉴" className="border-t border-[#edf0f3] bg-white px-5 pb-5 pt-2 lg:hidden">
          <ul className="divide-y divide-[#f2f4f6] text-base font-semibold text-[#333d4b]">
            {[...SITE_NAV, { href: "/help", label: "고객센터" }, { href: "/account", label: "내 계정" }].map((item) => (
              <li key={item.href}>
                <Link href={item.href} onClick={() => setOpen(false)} className={`block py-3.5 ${FOCUS}`}>
                  {item.label}
                </Link>
              </li>
            ))}
          </ul>
          <AppLink
            surface="landing_header"
            className={`mt-3 flex h-12 items-center justify-center rounded-[14px] bg-[#e8f3ff] text-base font-bold text-[#1b64da] ${FOCUS}`}
          >
            앱 받기
          </AppLink>
        </nav>
      ) : null}
    </header>
  );
}

/** 묶음 이름 → 링크 글 → 주소 */
const FOOTER_GROUPS = {
  서비스: {
    "대본 리딩": "/#reading",
    "연기 코칭": "/#coaching",
    챌린지: "/#challenge",
    "입시·오디션 정보": "/admissions",
  },
  "이용·결제": {
    요금: "/pricing",
    "해지·환불 정책": "/refund",
    "내 계정": "/account",
    회원가입: "/signup",
  },
  고객지원: {
    공지: "/help#notice",
    패치노트: "/patch-notes",
    "자주 묻는 질문": "/help#faq",
    문의하기: "/help/contact",
    "계정 삭제": "/account#delete",
  },
  정책: {
    이용약관: "/terms",
    "개인정보 처리방침": "/privacy",
    블로그: "/blog",
  },
};

export function SiteFooter({ showBadges = true }: { showBadges?: boolean }) {
  return (
    <footer className="border-t border-[#edf0f3] bg-[#f9fafb]">
      <div className="mx-auto max-w-[1200px] px-5 pb-10 pt-12 sm:px-8">
        <div className="flex flex-col gap-10 lg:flex-row lg:gap-20">
          <div className="lg:w-[300px]">
            <Image src={wordmark} alt="Acttub" className="h-6 w-auto" />
            <p className="mt-3 text-sm leading-6 text-[#6b7684]">혼자 연습하는 배우를 위한 AI 연기 코치</p>
            {showBadges ? <StoreBadges surface="landing_cta" className="mt-4" /> : null}
          </div>
          <div className="grid flex-1 grid-cols-2 gap-8 sm:grid-cols-4">
            {Object.entries(FOOTER_GROUPS).map(([title, links]) => (
              <div key={title}>
                <h2 className="text-sm font-extrabold text-[#333d4b]">{title}</h2>
                <ul className="mt-3 space-y-2.5">
                  {Object.entries(links).map(([label, href]) => (
                    <li key={href}>
                      {/* 소개·블로그에서 계정과 약관 화면의 조회 코드까지 미리 받지 않는다. */}
                      <Link
                        href={href}
                        prefetch={["/account", "/signup", "/terms", "/privacy"].includes(href.split("#")[0]) ? false : null}
                        className={`rounded text-sm text-[#6b7684] transition hover:text-[#191f28] ${FOCUS}`}
                      >
                        {label}
                      </Link>
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          </div>
        </div>
        <div className="mt-10 border-t border-[#e5e8eb] pt-6">
          <BusinessInfo />
        </div>
      </div>
    </footer>
  );
}

/** 상단 메뉴 + 본문 + 바닥을 세로로 쌓는 껍데기. 입시·오디션처럼 앱 탭 없이 공개 사이트 메뉴를 쓰는 화면이 쓴다. */
export function SiteLayout({
  children,
  stickyBottomSpace = false,
}: {
  children: React.ReactNode;
  /** 모바일에서 화면 아래 고정 버튼(높이 72px + 안전 영역)이 푸터를 가리지 않게 맨 아래 여백을 둔다. */
  stickyBottomSpace?: boolean;
}) {
  return (
    <div
      className={`flex min-h-dvh flex-col bg-[#f8fbff] ${stickyBottomSpace ? "pb-[calc(72px+env(safe-area-inset-bottom))] sm:pb-0" : ""}`}
    >
      <SiteHeader current="home" />
      <div className="min-w-0 flex-1">{children}</div>
      <SiteFooter showBadges={false} />
    </div>
  );
}
