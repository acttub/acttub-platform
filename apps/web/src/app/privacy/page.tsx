import { findPrivacyPolicy } from "@/features/consent/privacy-policy";
import { PrivacyPolicyPage } from "@/features/consent/privacy-policy-page";
import { getServerJson } from "@/lib/api/v2/server-json";
import type { ConsentNoticesResponse } from "@/lib/api/v2/types";
import { buildPrivacyMetadata } from "@/lib/seo/site-metadata";

export const revalidate = 300;
export const metadata = buildPrivacyMetadata();

export default async function PrivacyPage() {
  const policy = findPrivacyPolicy(
    (await getServerJson("/v2/consents/notices")) as ConsentNoticesResponse | null,
  );
  // 이미지를 구울 때는 API 가 없어 본문 없이 만들고 브라우저가 받는다. 띄운 뒤에 못 받으면 던져서
  // Next 가 마지막으로 잘 만든 페이지를 계속 쓰게 한다.
  if (!policy && process.env.NODE_ENV === "production" && process.env.NEXT_PHASE !== "phase-production-build") {
    throw new Error("개인정보 처리방침을 API에서 받지 못했다");
  }
  return <PrivacyPolicyPage initial={policy} />;
}
