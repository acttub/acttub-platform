import LandingClient from "./landing-client";
import {
  buildMobileApplicationJsonLd,
  buildOrganizationJsonLd,
  buildWebSiteJsonLd,
} from "@/lib/seo/json-ld";
import { JsonLd } from "@/lib/seo/json-ld-scripts";
import { buildLandingMetadata } from "@/lib/seo/site-metadata";

export const metadata = buildLandingMetadata();

export default function LandingPage() {
  const jsonLdValues = [
    buildWebSiteJsonLd(),
    ...buildMobileApplicationJsonLd(),
    buildOrganizationJsonLd(),
  ];

  return (
    <>
      <JsonLd values={jsonLdValues} />
      <LandingClient />
    </>
  );
}
