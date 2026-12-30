import { BlogIndexView } from "@/features/blog/blog-index-view";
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
      <BlogIndexView posts={posts} />
    </>
  );
}
