import type { components } from "../v2-schema";
import { hasGuestSession } from "../../auth/token-store";
import { apiData } from "./client";

type Schemas = components["schemas"];
export type InquiryInput = Schemas["SupportInquiryRequest"];
export type MyInquiry = Schemas["MySupportInquiry"];

/**
 * 고객센터 문의 접수(POST /v2/support/inquiries). 로그인하지 않아도 보낼 수 있다 —
 * 로그인이 안 돼서 문의하는 사람도 있다. 세션이 있으면 토큰을 실어 누가 보냈는지 남기고,
 * 없으면 토큰 없이 보낸다.
 */
export function submitInquiry(input: InquiryInput) {
  return apiData<Schemas["SupportInquiryResponse"]>("/v2/support/inquiries", {
    method: "POST",
    body: input,
    auth: hasGuestSession(),
    consentPrompt: false,
  });
}

/** 내 문의 목록(GET /v2/support/inquiries/mine, 최근 20건). 회원만 부른다. 못 읽으면 부르는 쪽이 목록을 숨긴다. */
export async function fetchMyInquiries(signal: AbortSignal): Promise<MyInquiry[]> {
  const list = await apiData<Schemas["MySupportInquiryList"]>("/v2/support/inquiries/mine", { consentPrompt: false, signal });
  return Array.isArray(list?.items) ? list.items : [];
}
