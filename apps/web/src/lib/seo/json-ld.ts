import type { KeywordPageContent } from "@/features/keyword-pages/types";

import { APP_STORE_URL, GOOGLE_PLAY_URL } from "../app-download/store-links";
import { BRAND_ALTERNATE_NAMES, SITE_DESCRIPTION, SITE_URL } from "./site-metadata";

/** `id` 는 사이트 뿌리부터 적은 식별자다. */
const schema = <T extends object>(type: string, id: string, fields: T) => ({
  "@context": "https://schema.org",
  "@type": type,
  "@id": `${SITE_URL}${id}`,
  ...fields,
});

const ACTTUB = { "@id": `${SITE_URL}/#org` };

const BRAND = {
  name: "Acttub",
  // 한글로 브랜드를 검색하는 사람이 많다 — 구글에 같은 이름임을 알린다.
  alternateName: BRAND_ALTERNATE_NAMES,
};

export function buildOrganizationJsonLd() {
  return schema("Organization", "/#org", {
    ...BRAND,
    url: `${SITE_URL}/`,
    // 스토어 두 곳을 sameAs 로 잇는다 — 검색엔진이 웹과 앱을 같은 서비스로 묶는 근거다.
    sameAs: ["https://www.instagram.com/acttub_com/", APP_STORE_URL, GOOGLE_PLAY_URL],
    email: "acttub0527@gmail.com",
  });
}

export function buildWebSiteJsonLd() {
  return schema("WebSite", "/#website", {
    ...BRAND,
    url: `${SITE_URL}/`,
    inLanguage: "ko",
    publisher: ACTTUB,
  });
}

/**
 * 스토어에 올라간 앱 두 개. 코칭과 리딩은 앱에서만 하므로 웹앱은 선언하지 않는다.
 * `installUrl`이 있어야 검색 결과에서 스토어로 바로 이어진다.
 */
export function buildMobileApplicationJsonLd() {
  return [
    { id: "ios", operatingSystem: "iOS", storeUrl: APP_STORE_URL },
    { id: "android", operatingSystem: "Android", storeUrl: GOOGLE_PLAY_URL },
  ].map(({ id, operatingSystem, storeUrl }) =>
    schema("MobileApplication", `/#app-${id}`, {
      ...BRAND,
      url: `${SITE_URL}/app`,
      description: SITE_DESCRIPTION,
      applicationCategory: "EducationalApplication",
      operatingSystem,
      installUrl: storeUrl,
      downloadUrl: storeUrl,
      offers: { "@type": "Offer", price: "0", priceCurrency: "KRW" },
      publisher: ACTTUB,
    }),
  );
}

/** 홈에서 이 페이지까지의 길. 마지막 걸음이 이 페이지다. */
function breadcrumb(...steps: { path: string; name: string }[]) {
  return schema("BreadcrumbList", `${steps[steps.length - 1].path}#breadcrumb`, {
    itemListElement: [{ path: "/", name: "홈" }, ...steps].map(({ path, name }, index) => ({
      "@type": "ListItem",
      position: index + 1,
      name,
      item: `${SITE_URL}${path}`,
    })),
  });
}

export function buildBreadcrumbJsonLd({ path, eyebrow }: Pick<KeywordPageContent, "path" | "eyebrow">) {
  return breadcrumb({ path, name: eyebrow });
}

export function buildAdmissionsBreadcrumbJsonLd(university?: { id: string; name: string }) {
  const list = { path: "/admissions", name: "입시 정보" };
  if (!university) return breadcrumb(list);
  return breadcrumb(list, { path: `/admissions/${university.id}`, name: university.name });
}

export function buildFaqPageJsonLd({ path, faq }: Pick<KeywordPageContent, "path" | "faq">) {
  return schema("FAQPage", `${path}#faq`, {
    mainEntity: faq.map(({ question, answer }) => ({
      "@type": "Question",
      name: question,
      acceptedAnswer: { "@type": "Answer", text: answer },
    })),
  });
}

/** 글 하나. 글쓴이를 적지 않으면 Acttub 이 쓴 글이다. */
function article(
  path: string,
  fields: { headline: string; description: string; dateModified: string; datePublished?: string; image?: string; author?: object },
) {
  return schema("Article", `${path}#article`, {
    inLanguage: "ko",
    mainEntityOfPage: `${SITE_URL}${path}`,
    author: ACTTUB,
    publisher: ACTTUB,
    ...fields,
  });
}

export function buildKeywordArticleJsonLd(page: Pick<KeywordPageContent, "path" | "h1" | "description" | "updatedAt">) {
  return article(page.path, { headline: page.h1, description: page.description, dateModified: page.updatedAt });
}

export function buildBlogArticleJsonLd(post: {
  slug: string;
  title: string;
  summary: string;
  publishedAt: string;
  authorName: string;
  coverImageUrl: string | null;
}) {
  return article(`/blog/${post.slug}`, {
    headline: post.title,
    description: post.summary,
    datePublished: post.publishedAt,
    dateModified: post.publishedAt,
    ...(post.coverImageUrl ? { image: post.coverImageUrl } : {}),
    author: { "@type": "Person", name: post.authorName },
  });
}

export function buildBlogItemListJsonLd(posts: readonly { slug: string; title: string }[]) {
  return schema("ItemList", "/blog#list", {
    itemListElement: posts.map((post, index) => ({
      "@type": "ListItem",
      position: index + 1,
      url: `${SITE_URL}/blog/${post.slug}`,
      name: post.title,
    })),
  });
}

export function buildAdmissionsWebPageJsonLd(page: { id: string; name: string; description: string; updatedAt: string }) {
  const path = `/admissions/${page.id}`;
  return schema("WebPage", `${path}#webpage`, {
    name: page.name,
    description: page.description,
    inLanguage: "ko",
    dateModified: page.updatedAt,
    url: `${SITE_URL}${path}`,
    isPartOf: { "@id": `${SITE_URL}/#website` },
    publisher: ACTTUB,
  });
}
