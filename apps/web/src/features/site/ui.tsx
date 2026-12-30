import Image from "next/image";
import Link from "next/link";

import wordmark from "@/assets/acttub-wordmark.png";

// 공개 화면이 함께 쓰는 작은 부품. 설치 링크(AppLink)와 스토어 배지·QR(StoreBadges·AppQr)은 features/app-download/ 에 있다.

export const FOCUS =
  "focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#4880ee]";

/** 홈으로 가는 로고. 첫 화면 위쪽에만 두므로 그림을 먼저 받는다. */
export function HomeLogo({ size = "h-6 w-auto sm:h-7", className }: { size?: string; className?: string }) {
  return (
    <Link href="/" aria-label="ACTTUB 홈" className={className}>
      <Image src={wordmark} alt="Acttub" priority className={size} />
    </Link>
  );
}
