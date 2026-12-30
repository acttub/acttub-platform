import { AI_ACTING_COACHING } from "@/features/keyword-pages/content/ai-acting-coaching";
import { KeywordPageView } from "@/features/keyword-pages/keyword-page-view";
import { buildKeywordPageMetadata } from "@/lib/seo/site-metadata";

export const metadata = buildKeywordPageMetadata(AI_ACTING_COACHING);

export default function AiActingCoachingPage() {
  return <KeywordPageView content={AI_ACTING_COACHING} />;
}
