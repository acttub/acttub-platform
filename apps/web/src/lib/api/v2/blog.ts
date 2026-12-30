import {
  findBuiltinPost,
  mergeSummaries,
  parseApiPost,
  parseApiSummary,
} from "../../../features/blog/posts";
import type { BlogPost, BlogPostSummary } from "../../../features/blog/types";
import { getServerJson, type ServerFetchOptions } from "./server-json";

// 블로그는 공개 읽기 전용이다. 웹 서버가 렌더 때 API 에 직접 묻고, 실패하면 내장 글만 쓴다. 서버에서만 import 한다.

/** API 글 요약. 실패(네트워크·4xx·5xx·모양 오류)는 빈 배열이다. */
export async function fetchApiPostSummaries(options?: ServerFetchOptions): Promise<BlogPostSummary[]> {
  const result = await getServerJson("/v2/blog/posts?limit=50", options);
  const items = (result as { items?: unknown } | null)?.items;
  if (!Array.isArray(items)) return [];
  return items.flatMap((item) => parseApiSummary(item) ?? []);
}

/** 목록 화면용: API + 내장 글, 최신순. */
export async function loadBlogSummaries(options?: ServerFetchOptions): Promise<BlogPostSummary[]> {
  return mergeSummaries(await fetchApiPostSummaries(options));
}

/** 상세: API 글이 먼저고, 없으면(404·실패 포함) 같은 slug 의 내장 글이다. */
export async function loadBlogPost(
  slug: string,
  options?: ServerFetchOptions,
): Promise<BlogPost | null> {
  const result = await getServerJson(`/v2/blog/posts/${encodeURIComponent(slug)}`, options);
  return parseApiPost(result) ?? findBuiltinPost(slug);
}
