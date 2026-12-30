import { Suspense } from "react";

import { KeywordShell } from "@/features/keyword-pages/keyword-shell";

import { BlogList, BlogListByCategory } from "./blog-list";
import type { BlogPostSummary } from "./types";

export function BlogIndexView({ posts }: { posts: readonly BlogPostSummary[] }) {
  return (
    <KeywordShell current="blog">
      <div className="mx-auto max-w-3xl px-5 pb-24 pt-14 sm:pt-20">
        <h1 className="text-4xl font-black tracking-[-0.05em] sm:text-5xl">블로그</h1>
        <p className="mt-4 break-keep text-base font-semibold leading-7 text-[#4e5968] sm:text-lg">
          연기 연습법, 입시, 오디션 이야기와 액터브 소식을 전해요.
        </p>
        <Suspense fallback={<BlogList posts={posts} category={null} />}>
          <BlogListByCategory posts={posts} />
        </Suspense>
      </div>
    </KeywordShell>
  );
}
