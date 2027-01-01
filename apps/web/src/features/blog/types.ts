// 블로그 글 모델. API(/v2/blog/posts)의 응답과 내장 글(기존 가이드)이 같은 모양으로 합쳐진다.
import { kstDayKey } from "@acttub/shared/kst";

export const BLOG_CATEGORY_LABEL = {
  practice: "연습법",
  admissions: "입시",
  audition: "오디션",
  news: "액터브 소식",
};
export type BlogCategory = keyof typeof BLOG_CATEGORY_LABEL;
export const BLOG_CATEGORIES = Object.keys(BLOG_CATEGORY_LABEL) as BlogCategory[];

export const BLOG_APP_CTAS = ["coaching", "reading", "challenge", "none"] as const;

export type BlogPostSummary = {
  slug: string;
  title: string;
  summary: string;
  category: BlogCategory;
  coverImageUrl: string | null;
  /** ISO 8601 또는 YYYY-MM-DD */
  publishedAt: string;
  readingMinutes: number;
};

export type BlogPost = BlogPostSummary & {
  authorName: string;
  appCta: (typeof BLOG_APP_CTAS)[number];
  body: { kind: "markdown"; markdown: string } | { kind: "guide"; slug: string };
};

export function filterByCategory(posts: readonly BlogPostSummary[], category: BlogCategory | null) {
  return posts.filter((post) => !category || post.category === category);
}

/** "2026.10.31 · 4분". 한국 날짜로 맞춘다. */
export function postMeta(post: BlogPostSummary): string {
  return `${kstDayKey(post.publishedAt).replaceAll("-", ".")} · ${post.readingMinutes}분`;
}
