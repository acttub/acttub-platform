import AppDownloadView from "./app-download-view";
import {
  buildMobileApplicationJsonLd,
  buildOrganizationJsonLd,
} from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildAppDownloadMetadata } from "@/lib/seo/site-metadata";

export const metadata = buildAppDownloadMetadata();

export default function AppDownloadPage() {
  const jsonLdValues = [
    ...buildMobileApplicationJsonLd(),
    buildOrganizationJsonLd(),
  ];

  return (
    <>
      <JsonLd values={jsonLdValues} />
      <AppDownloadView />
    </>
  );
}
