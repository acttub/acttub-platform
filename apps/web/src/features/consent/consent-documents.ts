import { listConsentDocuments, listConsentNotices } from "@/lib/api/v2/consents";
import type { ConsentDocumentsResponse, ConsentNoticesResponse } from "@/lib/api/v2/types";

/**
 * 동의 문서 공개 페이지(/terms)가 그리는 것(account.consent). 동의 문서에는 판과 시행일이 있고 기능 안의
 * 시트에서 결정을 받는다. 개인정보 처리방침 같은 고지는 결정 대상이 아니라서 판도 결정 버튼도 없다(결정 I-6).
 */
export type ConsentDocumentsPageData = ConsentDocumentsResponse & ConsentNoticesResponse;

/**
 * 둘을 함께 받는다. 하나라도 못 받으면 실패다 — 처리방침이 빠진 반쪽 페이지는 처리방침이
 * 없는 것처럼 보이므로, 그리지 않고 다시 시도하게 한다.
 */
export async function loadConsentDocumentsPage(signal?: AbortSignal): Promise<ConsentDocumentsPageData> {
  const page = documentsPageOf(await Promise.all([listConsentDocuments({ signal }), listConsentNotices({ signal })]));
  if (!page) throw new Error("동의 문서의 답이 목록이 아니다");
  return page;
}

/** 200 인데 목록이 아닌 답(중간 장비가 끼운 글 등)은 못 받은 것으로 보고 null 을 준다. */
export function documentsPageOf(
  [documents, notices]: [ConsentDocumentsResponse | null, ConsentNoticesResponse | null],
): ConsentDocumentsPageData | null {
  if (!Array.isArray(documents?.documents) || !Array.isArray(notices?.notices)) return null;
  return { ...documents, ...notices };
}
