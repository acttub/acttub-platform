"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";

import {
  BLOG_CATEGORIES,
  BLOG_CATEGORY_LABEL,
  type BlogCategory,
  type BlogPostSummary,
  filterByCategory,
  postMeta,
} from "./types";

const listMeta = (post: BlogPostSummary) =>
  `${BLOG_CATEGORY_LABEL[post.category]} · ${postMeta(post)}`;

function FeaturedCard({ post }: { post: BlogPostSummary }) {
  // 대표 이미지가 없는 글은 빈 회색 상자 대신 글 자체를 크게 보여 준다.
  const cover = post.coverImageUrl;
  return (
    <Link
      href={`/blog/${post.slug}`}
      className={`group ${cover ? "block" : "flex min-h-[260px] flex-col rounded-2xl bg-[#f2f4f6] p-7 sm:p-8"}`}
    >
      {cover && (
        // eslint-disable-next-line @next/next/no-img-element
        <img
          src={cover}
          alt=""
          loading="lazy"
          className="aspect-[16/10] w-full rounded-2xl bg-[#f2f4f6] object-cover"
        />
      )}
      <p className={`text-sm font-semibold text-[#8b95a1] ${cover ? "mt-4" : ""}`}>
        {listMeta(post)}
      </p>
      <h2
        className={`break-keep font-black leading-snug tracking-[-0.03em] text-[#191f28] group-hover:underline ${cover ? "mt-2 text-xl" : "mt-3 text-2xl"}`}
      >
        {post.title}
      </h2>
      {!cover && (
        <p className="mt-auto break-keep pt-6 text-[15px] leading-6 text-[#4e5968]">
          {post.summary}
        </p>
      )}
    </Link>
  );
}

/** 분류는 브라우저가 주소(`?category=`)에서 읽는다. 서버가 읽으면 목록을 미리 만들어 둘 수 없다. */
export function BlogListByCategory({ posts }: { posts: readonly BlogPostSummary[] }) {
  const value = useSearchParams().get("category");
  return <BlogList posts={posts} category={BLOG_CATEGORIES.find((known) => known === value)} />;
}

type Props = { posts: readonly BlogPostSummary[]; category?: BlogCategory | null };

export function BlogList({ posts: all, category = null }: Props) {
  const posts = filterByCategory(all, category);
  return (
    <>
      <nav
        aria-label="분류"
        className="-mx-5 mt-8 flex gap-6 overflow-x-auto overflow-y-hidden border-b border-[#e5e8eb] px-5 sm:mx-0 sm:px-0"
      >
        {[null, ...BLOG_CATEGORIES].map((key) => (
          <Link
            key={key}
            href={key ? `/blog?category=${key}` : "/blog"}
            aria-current={key === category ? "page" : undefined}
            className={`-mb-px shrink-0 border-b-2 pb-3 text-base font-bold ${
              key === category
                ? "border-[#191f28] text-[#191f28]"
                : "border-transparent text-[#8b95a1] hover:text-[#4e5968]"
            }`}
          >
            {key ? BLOG_CATEGORY_LABEL[key] : "전체"}
          </Link>
        ))}
      </nav>

      {posts.length > 0 ? (
        <div className="mt-10 grid gap-8 sm:grid-cols-2">
          {posts.slice(0, 2).map((post) => (
            <FeaturedCard key={post.slug} post={post} />
          ))}
        </div>
      ) : (
        <p className="mt-12 text-base font-semibold text-[#8b95a1]">아직 올라온 글이 없어요.</p>
      )}
      {posts.length > 2 && (
        <ul className="mt-10 divide-y divide-[#e5e8eb] border-y border-[#e5e8eb]">
          {posts.slice(2).map((post) => (
            <li key={post.slug}>
              <Link href={`/blog/${post.slug}`} className="group block py-6">
                <p className="text-sm font-semibold text-[#8b95a1]">{listMeta(post)}</p>
                <h3 className="mt-2 break-keep text-lg font-black leading-snug text-[#191f28] group-hover:underline">
                  {post.title}
                </h3>
                {post.summary && (
                  <p className="mt-2 break-keep text-base leading-7 text-[#4e5968]">
                    {post.summary}
                  </p>
                )}
              </Link>
            </li>
          ))}
        </ul>
      )}
    </>
  );
}
