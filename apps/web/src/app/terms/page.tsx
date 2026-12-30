import { ConsentDocumentsPage } from "@/features/consent/consent-documents-page";
import { getServerJson, loadPageBody } from "@/lib/api/v2/server-json";
import type { ConsentDocumentsResponse, ConsentNoticesResponse } from "@/lib/api/v2/types";
import { buildNoindexMetadata } from "@/lib/seo/site-metadata";

export const revalidate = 300;
export const metadata = buildNoindexMetadata("안전 약속");

export default async function TermsPage() {
  const initial = await loadPageBody(async () => {
    const [documents, notices] = await Promise.all([
      getServerJson<ConsentDocumentsResponse>("/v2/consents/documents"),
      getServerJson<ConsentNoticesResponse>("/v2/consents/notices"),
    ]);
    return documents && notices && { ...documents, ...notices };
  });
  return <ConsentDocumentsPage initial={initial} />;
}
