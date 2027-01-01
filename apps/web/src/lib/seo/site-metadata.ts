import type { Metadata } from "next";

import { loadAdmissionsStatic } from "@/features/admissions/admissions-static";
import { resultYears } from "@/features/admissions/by-year";
import { latestAdmissionYear, type AdmissionsResponse } from "@acttub/shared/admissions";

const DEFAULT_SITE_URL = "https://acttub.com";

/**
 * 한글 표기. 스토어 앱 이름이 "Acttub(액터브)"라 본문 표기는 "액터브"로 맞춘다.
 * "엑터브"는 사람들이 실제로 치는 오타 변형이라 구조화 데이터의 alternateName 에만 둔다
 * (본문에 둘 다 적으면 문서가 지저분해지고, 구글은 alternateName 으로 같은 브랜드임을 안다).
 */
export const BRAND_ALTERNATE_NAMES = ["액터브", "엑터브"];

export const SITE_DESCRIPTION =
  "AI 연기 코칭 앱 Acttub(액터브). 내 연기 영상을 올리면 장면 맥락에서 확인한 단서가 질문으로 돌아와요. 질문으로 연기 장면을 다시 생각하는 연기 연습 도구예요.";

/**
 * 사이트는 항상 도메인 루트에서 서빙된다(basePath 없음). path·인증정보·query·fragment가 섞인 값은 배포 오설정이므로
 * origin만 취한다.
 */
export function resolveSiteUrl(raw = process.env.NEXT_PUBLIC_SITE_URL): string {
  try {
    const { protocol, origin } = new URL(raw?.trim() ?? "");
    return protocol === "http:" || protocol === "https:" ? origin : DEFAULT_SITE_URL;
  } catch {
    return DEFAULT_SITE_URL;
  }
}

/** 이 빌드가 서빙될 주소. */
export const SITE_URL = resolveSiteUrl();

export function buildRootMetadata(siteUrl = SITE_URL): Metadata {
  return {
    metadataBase: new URL(siteUrl),
    title: {
      default: "Acttub(액터브) — AI 연기 코칭, 질문으로 다시 보는 연기 연습",
      template: "%s | Acttub",
    },
    description: SITE_DESCRIPTION,
    openGraph: {
      siteName: "Acttub",
      locale: "ko_KR",
      type: "website",
    },
    twitter: { card: "summary_large_image" },
    // 검색엔진 소유권 확인 값은 페이지 소스에 그대로 공개되는 값이라 코드에 둔다.
    verification: {
      google: "zABzA1FHYUFDJR1hJmCKZqAdJDjZ7-Tz_zhWpOZ8hzg",
      other: { "naver-site-verification": "697b757ca85289cefc70141c0a879284c3ef8563" },
    },
  };
}

type Page = {
  path: string;
  title?: string;
  description?: string;
  type?: "article" | "website";
};

/**
 * 공개 페이지 하나의 metadata. 루트 값 위에 canonical과 공유 카드(og)를 그 페이지 것으로 덮는다.
 * 제목이 없으면(랜딩) 루트의 제목·설명을 그대로 둔다 — undefined 로 덮으면 루트 title 템플릿이 사라진다.
 */
function buildPageMetadata({ path, title, description, type = "website" }: Page): Metadata {
  const root = buildRootMetadata();
  return {
    ...root,
    ...(title !== undefined && { title, description }),
    alternates: { canonical: path },
    openGraph: {
      ...root.openGraph,
      type,
      url: `${SITE_URL}${path}`,
      ...(title !== undefined && { title: `${title} | Acttub`, description }),
    },
  };
}

const metadataOf = (page: Page) => () => buildPageMetadata(page);

export const buildLandingMetadata = metadataOf({ path: "/" });

/**
 * `/app`은 랜딩과 함께 색인되는 두 번째 공개 페이지다. 인스타그램 프로필 링크가 이 주소를 가리키므로 공유 카드(og)가
 * 랜딩과 달라야 한다. "앱 다운로드"만으로는 검색 결과에서 무엇을 하는 앱인지 안 보인다. 이 페이지가 가장 많이
 * 노출되는데(서치콘솔 2026-09-24 노출 17) 그 검색어는 브랜드와 "AI 연기 코칭"이다.
 * 루트 템플릿이 " | Acttub"을 붙이므로 영문 브랜드는 여기서 반복하지 않는다.
 */
export const buildAppDownloadMetadata = metadataOf({
  path: "/app",
  title: "AI 연기 코칭 앱 액터브 — iOS·Android 무료",
  description:
    "연기 영상을 폰에서 올리면 AI가 장면 속 순간을 짚어 질문해요. 말로 답하면 다음 테이크에서 붙잡을 문장이 연습 노트로 남아요. App Store·Google Play 무료.",
});

/** 고객센터는 "액터브 환불", "액터브 탈퇴"처럼 이름과 함께 찾는 사람이 닿아야 한다. */
export const buildHelpMetadata = metadataOf({
  path: "/help",
  title: "고객센터 — 공지·자주 묻는 질문·문의하기",
  description:
    "액터브(ACTTUB) 공지와 자주 묻는 질문이에요. 로그인, 결제·해지·환불, 코칭·리딩·챌린지 이용, 계정 삭제 방법을 확인하고, 로그인하지 않아도 문의를 남길 수 있어요.",
});

/** 스토어·앱·푸터가 가리키는 공개 주소라 색인한다. "액터브 개인정보"처럼 이름과 함께 찾는 사람이 닿아야 한다. */
export const buildPrivacyMetadata = metadataOf({
  path: "/privacy",
  title: "개인정보 처리방침",
  description:
    "액터브(ACTTUB)가 수집하는 개인정보 항목과 이용 목적, 보관 기간, 처리 위탁, 이용자의 권리와 행사 방법을 안내해요.",
});

export const buildBlogIndexMetadata = metadataOf({
  path: "/blog",
  title: "블로그 — 연기 연습법, 입시, 오디션 이야기",
  description: "혼자 하는 연기 연습법, 연극영화과 입시, 오디션 준비와 액터브 소식을 정리했어요.",
});

export const buildPatchNotesMetadata = metadataOf({
  path: "/patch-notes",
  title: "패치노트 — 앱 업데이트 내역",
  description: "액터브(ACTTUB) 앱의 버전별 업데이트 내역이에요. 새 기능과 개선, 고친 오류를 확인할 수 있어요.",
});

type Article = { path: string; title: string; description: string };

export function buildKeywordPageMetadata({ path, title, description }: Article): Metadata {
  return buildPageMetadata({ path, title, description, type: "article" });
}

export function buildBlogPostMetadata(post: { slug: string; title: string; summary: string }): Metadata {
  return buildKeywordPageMetadata({ path: `/blog/${post.slug}`, title: post.title, description: post.summary });
}

export function buildAdmissionsIndexMetadata(): Metadata {
  const { notices, universities } = loadAdmissionsStatic();
  const latest = latestAdmissionYear(notices);
  const past = resultYears(notices)
    .filter((year) => latest === null || year < latest)
    .slice(0, 2);
  const results = past.length > 0 ? `과 ${past.join("·")}학년도 입시결과·응시 후기` : "";
  return buildPageMetadata({
    path: "/admissions",
    title: `연극영화과 입시 정보 — ${latest}학년도 대학별 모집요강·실기·입시결과`,
    description: `전국 연극영화과·연기 전공 ${universities.length}개 대학의 ${latest}학년도 모집요강, 실기 과제, 원서 접수 일정${results}를 한곳에 정리했어요. 최종 확인은 각 대학 입학처 공고로 해주세요.`,
  });
}

const distinct = (values: (string | null | undefined)[]) => [...new Set(values.filter(Boolean))];

export function buildUniversityAdmissionsMetadata({ universities: [university], notices }: AdmissionsResponse): Metadata {
  const latest = latestAdmissionYear(notices);
  const departments = distinct(notices.map(({ department }) => department)).slice(0, 3);
  const tracks = distinct(notices.map(({ track }) => track));
  const past = resultYears(notices).slice(0, 2);
  const extras = [
    past.length > 0 && `${past.join("·")}학년도 입시결과`,
    university.tips?.length && "응시 후기",
  ].filter(Boolean);
  const summary = notices.length
    ? `${departments.join(" · ")} ${latest}학년도 ${tracks.join(" · ")} 전형의 실기 과제와 접수 일정${
        extras.length > 0 ? `, ${extras.join("와 ")}` : ""
      }를`
    : "연기 전공 입시 정보를";
  return buildPageMetadata({
    path: `/admissions/${university.id}`,
    title: `${university.name} 연기 입시 정보 — ${latest ? `${latest}학년도 ` : ""}모집요강·입시결과·후기`,
    description: `${university.name} ${summary} 정리했어요. 최종 확인은 대학 입학처 공고로 해주세요.`,
  });
}

export function buildNoindexMetadata(title?: string, description?: string): Metadata {
  const robots = { index: false, follow: false };
  if (!description) return { ...(title && { title }), robots };
  return {
    title, description, robots,
    openGraph: { ...buildRootMetadata().openGraph, title, description, images: ["/opengraph-image"] },
    twitter: { card: "summary_large_image", title, description, images: ["/twitter-image"] },
  };
}
