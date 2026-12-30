import {
  findBuiltinPost,
  mergeSummaries,
  parseApiPost,
  parseApiSummary,
} from "../../../features/blog/posts";
import type { BlogPost, BlogPostSummary } from "../../../features/blog/types";
import { getServerJson, type ServerFetchOptions } from "./server-json";

// 블로그는 공개 읽기 전용이다. 웹 서버가 렌더 때 API 에 직접 묻는다. 서버에서만 import 한다.

/** API 글 요약. 실패(네트워크·4xx·5xx·모양 오류)는 빈 배열이다. */
export async function fetchApiPostSummaries(options?: ServerFetchOptions): Promise<BlogPostSummary[]> {
  const result = await getServerJson("/v2/blog/posts?limit=50", options).catch(() => null);
  const items = (result as { items?: unknown } | null)?.items;
  if (!Array.isArray(items)) return [];
  return items.flatMap((item) => parseApiSummary(item) ?? []);
}

/** 목록 화면용: API + 내장 글, 최신순. */
export async function loadBlogSummaries(options?: ServerFetchOptions): Promise<BlogPostSummary[]> {
  return mergeSummaries(await fetchApiPostSummaries(options));
}

/** 서버가 받는 slug 모양(BlogRules). 아니면 물을 것도 없이 없는 글이다. */
const SLUG = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;

/**
 * 상세: API 글이 먼저고, 없거나 못 읽으면 같은 slug 의 내장 글이다. 내장 글도 없는데 못 읽었으면 던진다 — Next 가
 * 「없는 글」을 저장하지 않고 마지막으로 만든 화면을 계속 보인다.
 */
export async function loadBlogPost(
  slug: string,
  options?: ServerFetchOptions,
): Promise<BlogPost | null> {
  if (!SLUG.test(slug)) return null;
  const builtin = findBuiltinPost(slug);
  const result = await getServerJson(`/v2/blog/posts/${slug}`, options).catch((error: unknown) => {
    if (builtin) return null;
    throw error;
  });
  const post = parseApiPost(result) ?? builtin;
  if (!post && result !== null) throw new Error(`블로그 글 ${slug} 의 모양이 다르다`);
  return post;
}
