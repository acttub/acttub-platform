import Link from "next/link";

import { RELEASES, type Release } from "./releases";

const GROUPS = [
  { key: "added", label: "새 기능" },
  { key: "improved", label: "개선" },
  { key: "fixed", label: "수정" },
] as const;

function koreanDate(date: string) {
  const [year, month, day] = date.split("-").map(Number);
  return `${year}년 ${month}월 ${day}일`;
}

function ReleaseArticle({ release, latest }: { release: Release; latest: boolean }) {
  const id = `v${release.version}`;
  return (
    <article
      id={id}
      aria-labelledby={`${id}-title`}
      className="scroll-mt-20 border-t border-[#e5e8eb] py-10 sm:grid sm:grid-cols-[180px_1fr] sm:gap-8 sm:py-14"
    >
      <div className="flex items-baseline gap-3 sm:sticky sm:top-28 sm:block sm:self-start">
        <p className="text-lg font-black tabular-nums tracking-[-0.02em]">
          <a href={`#${id}`} className="hover:underline">{release.version}</a>
          {latest && <span className="ml-2 text-sm font-bold text-[#1b64da]">최신</span>}
        </p>
        <time dateTime={release.date} className="text-sm font-semibold text-[#6b7684] sm:mt-1 sm:block">
          {koreanDate(release.date)}
        </time>
      </div>
      <div className="mt-3 sm:mt-0">
        <h2 id={`${id}-title`} className="break-keep text-2xl font-black leading-snug tracking-[-0.03em] sm:text-[28px]">
          {release.title}
        </h2>
        {GROUPS.map(({ key, label }) => {
          const items = release[key];
          return items ? (
            <section key={key} className="mt-7">
              <h3 className="text-sm font-bold text-[#6b7684]">{label}</h3>
              <ul className="mt-2 list-disc space-y-2 pl-5 marker:text-[#b0b8c1]">
                {items.map((item) => (
                  <li key={item} className="break-keep text-base leading-7 text-[#333d4b]">{item}</li>
                ))}
              </ul>
            </section>
          ) : null;
        })}
        {latest && (
          <Link href="/app" className="mt-8 inline-block font-bold text-[#1b64da] hover:underline">
            최신 버전 받기
          </Link>
        )}
      </div>
    </article>
  );
}

export function PatchNotes() {
  return (
    <div className="mx-auto max-w-[900px] px-5 pb-16 pt-14 sm:px-8 sm:pt-20">
      <h1 className="text-4xl font-black tracking-[-0.05em] sm:text-5xl">패치노트</h1>
      <p className="mb-12 mt-4 break-keep text-base font-semibold leading-7 text-[#4e5968] sm:mb-16 sm:text-lg">
        액터브 앱에서 새로 생기고 달라진 점이에요.
      </p>
      {RELEASES.map((release, index) => (
        <ReleaseArticle key={release.version} release={release} latest={index === 0} />
      ))}
      <p className="border-t border-[#e5e8eb] pt-6 text-sm leading-6 text-[#6b7684]">
        날짜는 App Store 출시일이에요. Google Play는 조금 다를 수 있어요.
      </p>
    </div>
  );
}
