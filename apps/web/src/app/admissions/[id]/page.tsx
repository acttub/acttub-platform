import { UniversityDetailPage } from "@/features/admissions/university-detail";
import {
  loadAdmissionsStatic,
  loadUniversityAdmissionsStatic,
} from "@/features/admissions/admissions-static";
import { latestAdmissionYear } from "@acttub/shared/admissions";
import { universityIds } from "@/features/admissions/university-ids";
import {
  buildAdmissionsBreadcrumbJsonLd,
  buildAdmissionsWebPageJsonLd,
  buildOrganizationJsonLd,
} from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildUniversityAdmissionsMetadata } from "@/lib/seo/site-metadata";
import { notFound } from "next/navigation";

// 공개 입시 정보는 sitemap과 색인 허용 목록에 함께 둔다.
export async function generateMetadata({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  const payload = loadUniversityAdmissionsStatic(id);
  if (!payload) notFound();
  return buildUniversityAdmissionsMetadata(payload);
}

// 대학 목록은 빌드 때 정해진다. 경로를 전부 만들어 두고, 여기 없는 id 는 그리지 않고 404 로 답한다.
export const dynamicParams = false;

export function generateStaticParams() {
  return universityIds().map((id) => ({ id }));
}

export default async function Page({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  const payload = loadUniversityAdmissionsStatic(id);
  if (!payload) notFound();

  const university = payload.universities[0];
  const pageMetadata = buildUniversityAdmissionsMetadata(payload);
  const description = String(pageMetadata.description);
  const jsonLdValues = [
    buildAdmissionsWebPageJsonLd({
      id,
      name: `${university.name} 연기 입시 정보`,
      description,
      updatedAt: payload.updated_at,
    }),
    buildAdmissionsBreadcrumbJsonLd(university),
    buildOrganizationJsonLd(),
  ];

  return (
    <>
      <JsonLd values={jsonLdValues} />
      <UniversityDetailPage
        payload={payload}
        latestYear={latestAdmissionYear(loadAdmissionsStatic().notices)}
      />
    </>
  );
}
