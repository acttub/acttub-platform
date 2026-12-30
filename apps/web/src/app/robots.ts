import type { MetadataRoute } from "next";
import { SITE_URL } from "../lib/seo/site-metadata";

export const dynamic = "force-static";

export default function robots(): MetadataRoute.Robots {
  return {
    rules: {
      userAgent: "*",
      allow: "/",
      // 같은 오리진에 노출되는 API 경로는 크롤링에서 제외한다.
      disallow: ["/v2/", "/health"],
    },
    sitemap: `${SITE_URL}/sitemap.xml`,
  };
}
