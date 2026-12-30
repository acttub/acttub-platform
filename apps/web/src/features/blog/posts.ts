// 블로그 글 목록의 합본: API 글 + 내장 글(기존 연기 연습 가이드 8편).
// 같은 slug 면 API 글이 이긴다. API 가 실패하면 내장 글만 남는다(호출하는 쪽이 빈 배열을 넘긴다).

import { GUIDES, guideSlug } from "@/features/keyword-pages/content/guide/index";

import { BLOG_APP_CTAS, BLOG_CATEGORIES, type BlogPost, type BlogPostSummary } from "./types";

const TEAM = "Acttub 팀";

export const BUILTIN_POSTS: readonly BlogPost[] = GUIDES.map((guide) => {
  const slug = guideSlug(guide);
  const texts = guide.sections.flatMap(({ heading, blocks }) => [
    heading,
    ...blocks.flatMap((block) =>
      "text" in block ? block.text : "items" in block ? block.items : [block.label, ...block.lines],
    ),
  ]);
  return {
    slug,
    title: guide.h1,
    summary: guide.description,
    category: guide.eyebrow.includes("입시") ? "admissions" : "practice",
    coverImageUrl: null,
    // 가이드의 마지막 손본 날을 발행일로 쓴다.
    publishedAt: guide.updatedAt,
    readingMinutes: Math.max(1, Math.ceil([...guide.lead, ...texts].join(" ").length / 500)),
    authorName: TEAM,
    appCta: "coaching",
    body: { kind: "guide", slug },
  };
});

const text = (value: unknown) => (typeof value === "string" ? value : "");

/** API 목록 한 건 → 요약. 필수 값이 틀리면 그 글만 버린다. */
export function parseApiSummary(raw: unknown): BlogPostSummary | null {
  const r = (raw ?? {}) as Record<string, unknown>;
  const [slug, title, publishedAt] = [r.slug, r.title, r.published_at].map(text);
  const category = BLOG_CATEGORIES.find((known) => known === r.category);
  if (!slug || !title || !category || Number.isNaN(Date.parse(publishedAt))) return null;
  const minutes = r.reading_minutes;
  return {
    slug,
    title,
    summary: text(r.summary),
    category,
    coverImageUrl: text(r.cover_image_url) || null,
    publishedAt,
    readingMinutes: typeof minutes === "number" && minutes > 0 ? Math.round(minutes) : 1,
  };
}

/** API 상세 → 글. */
export function parseApiPost(raw: unknown): BlogPost | null {
  const summary = parseApiSummary(raw);
  const r = raw as Record<string, unknown>;
  if (!summary || typeof r.body_markdown !== "string") return null;
  return {
    ...summary,
    authorName: text(r.author_name) || TEAM,
    appCta: BLOG_APP_CTAS.find((known) => known === r.app_cta) ?? "none",
    body: { kind: "markdown", markdown: r.body_markdown },
  };
}

/** API 요약 + 내장 글. slug 충돌이면 API 가 이기고, 최신순으로 돌려준다. */
export function mergeSummaries(apiPosts: readonly BlogPostSummary[]): BlogPostSummary[] {
  const taken = new Set(apiPosts.map((post) => post.slug));
  return [...apiPosts, ...BUILTIN_POSTS.filter((post) => !taken.has(post.slug))].sort(
    (a, b) => Date.parse(b.publishedAt) - Date.parse(a.publishedAt),
  );
}

/** 같은 분류의 다른 글 셋. */
export function relatedPosts(current: BlogPostSummary, all: readonly BlogPostSummary[]) {
  return all.filter((p) => p.slug !== current.slug && p.category === current.category).slice(0, 3);
}
