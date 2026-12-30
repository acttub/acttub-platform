import { Suspense } from "react";

import { BlogList, BlogListByCategory } from "@/features/blog/blog-list";
import { PageShell } from "@/features/site/page-shell";
import { loadBlogSummaries } from "@/lib/api/v2/blog";
import { buildBlogItemListJsonLd, buildOrganizationJsonLd } from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildBlogIndexMetadata } from "@/lib/seo/site-metadata";

// Next 가 정적으로 읽어야 해서 숫자 그대로 둔다(lib/api/v2/server-json.ts 의 SERVER_REVALIDATE_SECONDS 와 같은 값).
export const revalidate = 300;
export const metadata = buildBlogIndexMetadata();

export default async function BlogIndexPage() {
  const posts = await loadBlogSummaries();
  return (
    <>
      <JsonLd values={[buildBlogItemListJsonLd(posts), buildOrganizationJsonLd()]} />
      <PageShell current="blog">
        <div className="mx-auto max-w-3xl px-5 pb-24 pt-14 sm:pt-20">
          <h1 className="text-4xl font-black tracking-[-0.05em] sm:text-5xl">블로그</h1>
          <p className="mt-4 break-keep text-base font-semibold leading-7 text-[#4e5968] sm:text-lg">
            연기 연습법, 입시, 오디션 이야기와 액터브 소식을 전해요.
          </p>
          <Suspense fallback={<BlogList posts={posts} />}>
            <BlogListByCategory posts={posts} />
          </Suspense>
        </div>
      </PageShell>
    </>
  );
}
