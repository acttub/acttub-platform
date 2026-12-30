import { queryOptions } from "@tanstack/react-query";

import { listConsentDocuments, listConsentNotices } from "@/lib/api/v2/consents";

// 화면은 한글이 든 오류 글을 그대로 보인다(errorMessage). 코드로 던져 기본 안내가 나오게 한다.
const NOT_A_LIST = "malformed_response";

// /terms 와 /privacy 모두 서버가 본문을 싣고 300초마다 새로 만든다.
export const documentsQuery = queryOptions({
  queryKey: ["consents", "documents"],
  queryFn: async ({ signal }) => {
    const answer = await listConsentDocuments({ signal });
    if (!Array.isArray(answer?.documents)) throw new Error(NOT_A_LIST);
    return answer.documents;
  },
  staleTime: 300_000,
});

export const noticesQuery = queryOptions({
  queryKey: ["consents", "notices"],
  queryFn: async ({ signal }) => {
    const answer = await listConsentNotices({ signal });
    if (!Array.isArray(answer?.notices)) throw new Error(NOT_A_LIST);
    return answer.notices;
  },
  staleTime: 300_000,
});
