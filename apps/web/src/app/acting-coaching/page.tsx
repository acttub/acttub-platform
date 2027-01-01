import { ACTING_COACHING } from "@/features/keyword-pages/content/acting-coaching";
import { KeywordPageView } from "@/features/keyword-pages/keyword-page-view";
import { buildKeywordPageMetadata } from "@/lib/seo/site-metadata";

export const metadata = buildKeywordPageMetadata(ACTING_COACHING);

export default function ActingCoachingPage() {
  return <KeywordPageView content={ACTING_COACHING} />;
}
