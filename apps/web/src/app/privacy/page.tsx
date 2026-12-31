import { findPrivacyPolicy } from "@/features/consent/privacy-policy";
import { PrivacyPolicyPage } from "@/features/consent/privacy-policy-page";
import { getServerJson, loadPageBody } from "@/lib/api/v2/server-json";
import type { ConsentNoticesResponse } from "@/lib/api/v2/types";
import { buildPrivacyMetadata } from "@/lib/seo/site-metadata";

export const revalidate = 300;
export const metadata = buildPrivacyMetadata();

export default async function PrivacyPage() {
  const initial = await loadPageBody(async () =>
    findPrivacyPolicy(await getServerJson<ConsentNoticesResponse>("/v2/consents/notices")),
  );
  return <PrivacyPolicyPage initial={initial} />;
}
