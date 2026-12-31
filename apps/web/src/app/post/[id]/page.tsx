import { redirect } from "next/navigation";

import { OpenInAppButton } from "@/features/site/open-in-app-button";
import { ShareCard } from "@/features/site/share-shell";
import { buildNoindexMetadata } from "@/lib/seo/site-metadata";

const TITLE = "액터브 게시판 글이에요";
const DESCRIPTION = "글은 앱에서 볼 수 있어요";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const metadata = buildNoindexMetadata(TITLE, DESCRIPTION);

// 글의 존재 여부와 내용은 앱에서 회원 권한을 확인한 뒤에만 읽는다.
export default async function PostSharePage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  if (!UUID.test(id)) redirect("/app");
  return (
    <ShareCard>
      <h1 className="text-2xl font-black tracking-[-0.04em]">{TITLE}</h1>
      <p className="mt-3 text-base font-semibold leading-7 text-[#4e5968]">{DESCRIPTION}</p>
      <div className="mt-8">
        <OpenInAppButton id={id} surface="post_share" />
      </div>
      <p className="mt-3 text-center text-sm font-semibold text-[#8b95a1]">
        앱이 없으면 스토어로 이동해요
      </p>
    </ShareCard>
  );
}
