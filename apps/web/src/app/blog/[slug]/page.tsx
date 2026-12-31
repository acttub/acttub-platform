import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";

import { AppQr, StoreBadges } from "@/features/app-download/store-badges";
import { GuideBody } from "@/features/blog/guide-body";
import { MarkdownView } from "@/features/blog/markdown-view";
import { BUILTIN_POSTS, relatedPosts } from "@/features/blog/posts";
import { BLOG_CATEGORY_LABEL, postMeta } from "@/features/blog/types";
import { PageShell } from "@/features/site/page-shell";
import { loadBlogPost, loadBlogSummaries } from "@/lib/api/v2/blog";
import { buildBlogArticleJsonLd, buildOrganizationJsonLd } from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildBlogPostMetadata } from "@/lib/seo/site-metadata";

// Next 가 정적으로 읽어야 해서 숫자 그대로 둔다(lib/api/v2/server-json.ts 의 SERVER_REVALIDATE_SECONDS 와 같은 값).
export const revalidate = 300;

type BlogPostPageProps = { params: Promise<{ slug: string }> };

// 내장 글만 미리 만든다. API 글은 첫 요청 때 만들어 300초마다 갱신한다.
export function generateStaticParams() {
  return BUILTIN_POSTS.map((post) => ({ slug: post.slug }));
}

export async function generateMetadata({ params }: BlogPostPageProps): Promise<Metadata> {
  const post = await loadBlogPost((await params).slug);
  if (!post) notFound();
  return buildBlogPostMetadata(post);
}

export default async function BlogPostPage({ params }: BlogPostPageProps) {
  const post = await loadBlogPost((await params).slug);
  if (!post) notFound();
  const related = relatedPosts(post, await loadBlogSummaries());

  return (
    <>
      <JsonLd values={[buildBlogArticleJsonLd(post), buildOrganizationJsonLd()]} />
      <PageShell current="blog">
        <article className="mx-auto max-w-2xl px-5 pb-24 pt-10 sm:pt-14">
          <Link href="/blog" className="text-sm font-bold text-[#8b95a1] hover:text-[#4e5968]">
            ← 블로그
          </Link>
          <header className="mt-8">
            <p className="text-sm font-semibold text-[#8b95a1]">
              {BLOG_CATEGORY_LABEL[post.category]} · {postMeta(post)}
            </p>
            <h1 className="mt-3 break-keep text-3xl font-black leading-[1.25] tracking-[-0.04em] sm:text-4xl">
              {post.title}
            </h1>
            <p className="mt-4 text-sm font-semibold text-[#4e5968]">{post.authorName}</p>
          </header>

          {post.coverImageUrl && (
            // eslint-disable-next-line @next/next/no-img-element
            <img
              src={post.coverImageUrl}
              alt=""
              className="mt-8 aspect-[16/10] w-full rounded-2xl bg-[#f2f4f6] object-cover"
            />
          )}

          <div className="mt-10 space-y-5 break-keep text-base leading-8 text-[#333d4b] sm:text-lg sm:leading-9">
            {post.body.kind === "markdown" ? (
              <MarkdownView markdown={post.body.markdown} />
            ) : (
              <GuideBody slug={post.body.slug} />
            )}
          </div>

          {post.appCta !== "none" && <AppCta {...CTA_COPY[post.appCta]} />}

          {related.length > 0 && (
            <section className="mt-16">
              <h2 className="text-xl font-black">같은 분류의 글</h2>
              <ul className="mt-4 divide-y divide-[#e5e8eb] border-y border-[#e5e8eb]">
                {related.map((item) => (
                  <li key={item.slug}>
                    <Link href={`/blog/${item.slug}`} className="block py-5">
                      <p className="text-sm font-semibold text-[#8b95a1]">{postMeta(item)}</p>
                      <p className="mt-1 break-keep text-lg font-black leading-snug text-[#191f28]">
                        {item.title}
                      </p>
                    </Link>
                  </li>
                ))}
              </ul>
            </section>
          )}
        </article>
      </PageShell>
    </>
  );
}

const CTA_COPY = {
  coaching: {
    title: "찍은 연기, 코치와 같이 봐요",
    sub: "연기 영상을 올리면 코치가 질문으로 장면을 같이 다시 봐요.",
    action: "앱에서 코칭 받기",
  },
  reading: {
    title: "대본 리딩, 앱에서 이어가요",
    sub: "대본을 올리고 상대역과 소리 내어 읽어 보세요.",
    action: "앱에서 대본 리딩하기",
  },
  challenge: {
    title: "이번 주 대사 챌린지",
    sub: "매주 열리는 대사 챌린지에 앱에서 참여해 보세요.",
    action: "앱에서 챌린지 참여하기",
  },
};

function AppCta({ title, sub, action }: (typeof CTA_COPY)["coaching"]) {
  return (
    <section className="mt-16 rounded-3xl bg-[#f2f4f6] p-7 sm:p-9">
      <div className="flex items-center gap-8">
        <div className="min-w-0 flex-1">
          <h2 className="break-keep text-2xl font-black tracking-[-0.03em] text-[#191f28]">
            {title}
          </h2>
          <p className="mt-3 break-keep text-base leading-7 text-[#4e5968]">{sub}</p>
          <p className="mt-6 text-sm font-bold text-[#8b95a1]">{action}</p>
          <div className="mt-3">
            <StoreBadges surface="keyword_page" />
          </div>
        </div>
        {/* 데스크톱에서만 QR 을 보인다. 폰에서는 스토어 배지로 바로 간다. */}
        <div className="hidden shrink-0 text-center sm:block">
          <AppQr size={112} className="rounded-xl bg-white p-2" />
          <p className="mt-2 text-xs font-semibold text-[#8b95a1]">폰으로 스캔해요</p>
        </div>
      </div>
    </section>
  );
}
