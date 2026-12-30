import { queryOptions } from "@tanstack/react-query";

import { listConsentDocuments, listConsentNotices } from "@/lib/api/v2/consents";

// /terms 와 /privacy 모두 서버가 본문을 싣고 300초마다 새로 만든다.
export const documentsQuery = queryOptions({
  queryKey: ["consents", "documents"],
  queryFn: async ({ signal }) => {
    const answer = await listConsentDocuments({ signal });
    if (!Array.isArray(answer?.documents)) throw new Error("동의 문서의 답이 목록이 아니다");
    return answer.documents;
  },
  staleTime: 300_000,
});

export const noticesQuery = queryOptions({
  queryKey: ["consents", "notices"],
  queryFn: async ({ signal }) => {
    const answer = await listConsentNotices({ signal });
    if (!Array.isArray(answer?.notices)) throw new Error("동의 문서의 답이 목록이 아니다");
    return answer.notices;
  },
  staleTime: 300_000,
});
