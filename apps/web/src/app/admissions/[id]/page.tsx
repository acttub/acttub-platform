import { notFound } from "next/navigation";

import { latestAdmissionYear } from "@acttub/shared/admissions";

import {
  loadAdmissionsStatic,
  loadUniversityAdmissionsStatic,
  universityIds,
} from "@/features/admissions/admissions-static";
import { UniversityDetailPage } from "@/features/admissions/university-detail";
import {
  buildAdmissionsBreadcrumbJsonLd,
  buildAdmissionsWebPageJsonLd,
  buildOrganizationJsonLd,
} from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildUniversityAdmissionsMetadata } from "@/lib/seo/site-metadata";

type Props = { params: Promise<{ id: string }> };

async function load({ params }: Props) {
  return loadUniversityAdmissionsStatic((await params).id) ?? notFound();
}

// 공개 입시 정보는 sitemap과 색인 허용 목록에 함께 둔다.
export async function generateMetadata(props: Props) {
  return buildUniversityAdmissionsMetadata(await load(props));
}

// 대학 목록은 빌드 때 정해진다. 경로를 전부 만들어 두고, 여기 없는 id 는 그리지 않고 404 로 답한다.
export const dynamicParams = false;

export function generateStaticParams() {
  return universityIds().map((id) => ({ id }));
}

export default async function Page(props: Props) {
  const payload = await load(props);
  const [university] = payload.universities;
  const jsonLdValues = [
    buildAdmissionsWebPageJsonLd({
      id: university.id,
      name: `${university.name} 연기 입시 정보`,
      description: String(buildUniversityAdmissionsMetadata(payload).description),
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
