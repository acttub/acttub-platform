import Image from "next/image";
import Link from "next/link";

import wordmark from "@/assets/acttub-wordmark.png";

/** 참여작과 회원 전용 게시글의 앱 열기 안내. */
export function ShareCard({ children }: { children: React.ReactNode }) {
  return (
    <ShareShell width="max-w-md">
      <main className="mx-auto w-full max-w-md px-5 py-10">
        <section className="rounded-[28px] bg-white p-7">{children}</section>
      </main>
    </ShareShell>
  );
}

type Props = { width: string } & React.ComponentProps<"div">;

/** 공유 링크로 들어온 사람이 보는 화면의 틀. 사이트 메뉴 없이 로고만 둔다. */
export function ShareShell({ width, children, ...rest }: Props) {
  return (
    <div className="min-h-dvh bg-[#f2f4f6] text-[#191f28]" {...rest}>
      <header className="border-b border-[#edf0f3] bg-white px-5">
        <nav className={`mx-auto flex h-14 ${width} items-center`}>
          <Link href="/" aria-label="Acttub 홈" className="shrink-0">
            <Image src={wordmark} alt="Acttub" className="h-5 w-auto" />
          </Link>
        </nav>
      </header>
      {children}
    </div>
  );
}
