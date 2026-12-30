import type { Metadata } from "next";

import type { PublicEntryLookup } from "@/lib/api/v2/public-entry";
import { buildRootMetadata, resolveSiteUrl } from "@/lib/seo/site-metadata";

// 참여작 공유 링크(challenge.share). 앱이 공유하는 주소는 <사이트>/e/<참여작 id> 이고
// (apps/mobile/lib/challenge/deeplink.ts). 이 파일은 서버(메타데이터)용이고, 앱으로 여는 길은
// 클라이언트 번들에 들어가는 open-in-app.ts 에 따로 둔다 — 여기는 site-metadata 를 끌고 온다.

/** 설명에 싣는 대사의 최대 글자 수. 메신저 미리보기는 두세 줄에서 자른다. */
const LINE_PREVIEW_MAX = 80;

/** 참여작을 보여 줄 수 없을 때의 말. */
export const ENTRY_COPY = {
  not_found: {
    title: "영상을 찾을 수 없어요",
    body: "비공개로 바뀌었거나 지워진 영상일 수 있어요.",
  },
  failed: {
    title: "잠시 뒤 다시 열어 주세요",
    body: "지금은 불러오지 못했어요. 앱에서는 볼 수 있을 수도 있어요.",
  },
};

/** 대사는 코드 포인트로 세어 자른다 — 한글·이모지를 반쪽으로 끊지 않는다. */
function linePreview(line: string): string {
  const chars = Array.from(line.trim());
  if (chars.length <= LINE_PREVIEW_MAX) return chars.join("");
  return `${chars.slice(0, LINE_PREVIEW_MAX).join("").trimEnd()}…`;
}

/**
 * 공유 페이지의 메타데이터. 검색 엔진에는 싣지 않는다(noindex) — 링크를 받은 사람의 메신저 미리보기용이다.
 * 장면 이미지가 없으면 사이트 공통 OG 이미지(src/app/opengraph-image.tsx·twitter-image.tsx)로 대신한다.
 * 페이지가 openGraph 를 직접 정하면 상위의 파일 이미지가 따라오지 않으므로 주소를 명시한다.
 */
export function entryShareMetadata(id: string, lookup: PublicEntryLookup): Metadata {
  const siteUrl = resolveSiteUrl();
  const root = buildRootMetadata(siteUrl);
  let title: string;
  let description = "액터브 챌린지에 올라온 연기 영상이에요. 앱에서 볼 수 있어요.";
  let poster: string | null = null;
  if (lookup.kind === "found") {
    // 작성자는 싣지 않는다.
    const { work, character, line, poster_url } = lookup.entry;
    title = character ? `${work} · ${character} 역` : work;
    description = `“${linePreview(line)}” — ${description}`;
    poster = poster_url;
  } else {
    title = ENTRY_COPY[lookup.kind].title;
  }
  const card = { title: `${title} | Acttub`, description };

  return {
    metadataBase: root.metadataBase,
    title,
    description,
    robots: { index: false, follow: false },
    openGraph: {
      ...root.openGraph,
      type: "website",
      url: `${siteUrl}/e/${encodeURIComponent(id)}`,
      ...card,
      images: [poster ?? "/opengraph-image"],
    },
    twitter: { card: "summary_large_image", ...card, images: [poster ?? "/twitter-image"] },
  };
}
