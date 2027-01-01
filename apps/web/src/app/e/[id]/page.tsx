import Link from "next/link";
import { headers } from "next/headers";
import { cache } from "react";

import { ENTRY_COPY, entryShareMetadata } from "@/features/entry-share/entry-share";
import { OpenInAppButton } from "@/features/site/open-in-app-button";
import { ShareCard } from "@/features/site/share-shell";
import { getPublicEntry } from "@/lib/api/v2/public-entry";

// 참여작 공유 링크(challenge.share). 앱이 공유하는 주소 <사이트>/e/<참여작 id> 를 메신저(카카오톡·iMessage)가
// 미리보기로 펼친다. 수집기는 JS 를 돌리지 않으므로 이 페이지만은 **요청마다 서버에서 렌더**한다 — 다른
// 화면처럼 프리렌더한 껍데기를 두면 og 태그에 참여작 정보가 실리지 않는다. 서버 로직은 없고 API 를 부를 뿐이다.
export const dynamic = "force-dynamic";

const API_TIMEOUT_MS = 3000;

// generateMetadata 와 page 가 같은 요청에서 한 번만 부르게 묶는다.
const lookupEntry = cache(async (id: string) => {
  const forwardedFor = (await headers()).get("x-forwarded-for");
  return getPublicEntry(id, {
    forwardedFor,
    // 수집기는 오래 기다리지 않는다. API 가 늦으면 공통 미리보기로 낸다.
    signal: AbortSignal.timeout(API_TIMEOUT_MS),
  });
});

type Params = { params: Promise<{ id: string }> };

export async function generateMetadata({ params }: Params) {
  const { id } = await params;
  return entryShareMetadata(id, await lookupEntry(id));
}

/** 영상은 여기서 틀지 않는다 — 작품·대사만 보여 주고 앱으로 보낸다. 작성자의 이름·사진은 서버 응답에도 없다. */
export default async function EntrySharePage({ params }: Params) {
  const { id } = await params;
  const lookup = await lookupEntry(id);
  return (
    <ShareCard>
      {lookup.kind === "found" ? (
        <>
          <p className="text-sm font-bold text-[#3182f6]">액터브 챌린지</p>
          <h1 className="mt-2 break-words text-[26px] font-black tracking-[-0.04em]">
            {lookup.entry.work}
            {lookup.entry.character && (
              <span className="ml-2 text-lg font-bold text-[#6b7684]">
                {lookup.entry.character} 역
              </span>
            )}
          </h1>
          <blockquote className="mt-5 whitespace-pre-wrap break-words rounded-2xl bg-[#f9fafb] px-5 py-4 text-lg font-semibold leading-8 text-[#333d4b]">
            “{lookup.entry.line}”
          </blockquote>
        </>
      ) : (
        <>
          <h1 className="text-2xl font-black tracking-[-0.04em]">
            {ENTRY_COPY[lookup.kind].title}
          </h1>
          <p className="mt-3 text-base font-semibold leading-7 text-[#4e5968]">
            {ENTRY_COPY[lookup.kind].body}
          </p>
        </>
      )}
      {lookup.kind === "not_found" ? (
        <Link
          href="/app"
          className="mt-8 flex h-14 w-full items-center justify-center rounded-2xl bg-[#f2f4f6] text-base font-bold text-[#333d4b]"
        >
          액터브 앱 받기
        </Link>
      ) : (
        <div className="mt-8">
          <OpenInAppButton id={id} surface="entry_share" />
        </div>
      )}
      {lookup.kind === "found" && (
        <p className="mt-3 text-center text-sm font-semibold text-[#8b95a1]">
          앱이 없으면 스토어로 이동해요
        </p>
      )}
    </ShareCard>
  );
}
