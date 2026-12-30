import type { ReactNode } from "react";

import { SiteFooter, SiteHeader } from "@/features/site/site-chrome";

type Props = { children: ReactNode; current: "home" | "blog" };

/** 흰 바탕의 공개 화면(블로그, 키워드 페이지, 설치 안내)이 함께 쓰는 머리·꼬리. */
export function PageShell({ children, current }: Props) {
  return (
    <div className="flex min-h-dvh flex-col bg-white text-[#191f28]">
      <SiteHeader current={current} />
      <main className="min-w-0 flex-1">{children}</main>
      <SiteFooter showBadges={false} />
    </div>
  );
}
