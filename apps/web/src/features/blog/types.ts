// 블로그 글 모델. API(/v2/blog/posts)의 응답과 내장 글(기존 가이드)이 같은 모양으로 합쳐진다.

export const BLOG_CATEGORIES = ["practice", "admissions", "audition", "news"] as const;
export type BlogCategory = (typeof BLOG_CATEGORIES)[number];

export const BLOG_CATEGORY_LABEL: Record<BlogCategory, string> = {
  practice: "연습법",
  admissions: "입시",
  audition: "오디션",
  news: "액터브 소식",
};

export const BLOG_APP_CTAS = ["coaching", "reading", "challenge", "none"] as const;
export type BlogAppCta = (typeof BLOG_APP_CTAS)[number];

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

export type BlogPostBody =
  | { kind: "markdown"; markdown: string }
  | { kind: "guide"; slug: string };

export type BlogPost = BlogPostSummary & {
  authorName: string;
  appCta: BlogAppCta;
  body: BlogPostBody;
};

export function isBlogCategory(value: unknown): value is BlogCategory {
  return typeof value === "string" && (BLOG_CATEGORIES as readonly string[]).includes(value);
}

export function filterByCategory<T extends { category: BlogCategory }>(
  posts: readonly T[],
  category: BlogCategory | null,
): T[] {
  return category ? posts.filter((post) => post.category === category) : [...posts];
}

/** "연습법 · 2026.10.31 · 4분" 에서 쓰는 날짜. 한국 날짜로 맞춘다. */
export function formatPostDate(iso: string): string {
  if (/^\d{4}-\d{2}-\d{2}$/.test(iso)) return iso.replaceAll("-", ".");
  const kst = new Date(Date.parse(iso) + 9 * 3600_000);
  const y = kst.getUTCFullYear();
  const m = String(kst.getUTCMonth() + 1).padStart(2, "0");
  const d = String(kst.getUTCDate()).padStart(2, "0");
  return `${y}.${m}.${d}`;
}
