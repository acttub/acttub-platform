import { notFound } from "next/navigation";

import {
  isStoreLinkSurface,
  STORE_LINK_SOURCES,
  type AppStore,
} from "@/lib/app-download/store-links";
import { buildNoindexMetadata } from "@/lib/seo/site-metadata";
import StoreRedirect from "./store-redirect";

const STORE_BY_OS = new Map<string, AppStore>([
  ["ios", "app_store"],
  ["android", "google_play"],
]);

export const metadata = buildNoindexMetadata("스토어로 이동 중");

/** 기기 × 자리 × 출처를 다 합치면 수백 장이라 미리 만들지 않고, 처음 열릴 때 만들어 다시 쓴다. */
export function generateStaticParams() {
  return [];
}

/**
 * `/go/<os>/<surface>[/<source>]`. 마지막 출처 칸은 Cloudflare가 경로로 출처별 클릭을 세게 하려는
 * 것뿐이고 화면과 이동은 같다. 목록에 없는 값은 404다.
 */
export default async function GoToStorePage({
  params,
}: {
  params: Promise<{ os: string; surface: string; source?: string[] }>;
}) {
  const { os, surface, source = [] } = await params;
  const store = STORE_BY_OS.get(os);
  const knownSource =
    source.length === 0 || (source.length === 1 && STORE_LINK_SOURCES.includes(source[0]));
  if (!store || !isStoreLinkSurface(surface) || !knownSource) notFound();

  return <StoreRedirect store={store} surface={surface} />;
}
