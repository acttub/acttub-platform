import type { MetadataRoute } from "next";
import { ACTING_COACHING } from "../features/keyword-pages/content/acting-coaching";
import { AI_ACTING_COACHING } from "../features/keyword-pages/content/ai-acting-coaching";
import { SITE_URL } from "../lib/seo/site-metadata";
import { RELEASES } from "../features/patch-notes/releases";
import { loadBlogSummaries } from "../lib/api/v2/blog";
import { loadAdmissionsStatic } from "../features/admissions/admissions-static";

export const revalidate = 300;

// 색인되는 공개 페이지는 랜딩, 앱 다운로드, 고객센터, 개인정보 처리방침, 패치노트, 키워드 안내, 입시 정보, 가이드다. 나머지는 전부 noindex다
// (`tests/seo-noindex-guard.test.mjs`가 지킨다).
export default async function sitemap(): Promise<MetadataRoute.Sitemap> {
  // 최신순이고, 내장 글이 늘 들어 있어 비지 않는다.
  const blogPosts = await loadBlogSummaries();
  const { universities, updated_at } = loadAdmissionsStatic();
  const page = (path: string, lastModified?: string) => ({
    url: `${SITE_URL}${path}`,
    ...(lastModified && { lastModified }),
  });

  return [
    ...["/", "/app", "/help", "/privacy"].map((path) => page(path)),
    page("/patch-notes", RELEASES[0].date),
    ...[AI_ACTING_COACHING, ACTING_COACHING].map(({ path, updatedAt }) => page(path, updatedAt)),
    page("/admissions", updated_at),
    ...universities.map(({ id }) => page(`/admissions/${id}`, updated_at)),
    page("/blog", blogPosts[0].publishedAt),
    ...blogPosts.map(({ slug, publishedAt }) => page(`/blog/${slug}`, publishedAt)),
  ];
}
