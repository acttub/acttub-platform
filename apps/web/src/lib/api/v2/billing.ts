import type { components } from "../v2-schema";
import { apiData } from "./client";

// ACTTUB Pro 웹 정기결제 (SOMA-818). 계약은 /v2/billing/* (docs/specs/billing/subscription.md).
//
// 카드 번호·authKey·빌링키는 이 모듈이 만지지 않는다. 서버가 일회용 카드 등록 창 주소를 주고, 브라우저는 그 주소로
// 이동할 뿐이다. 카드 등록은 토스 화면에서 하고, 토스가 서버 콜백으로 보낸 뒤 서버가 첫 결제를 한다.
// ⚠ 심사용 /v2/pg-review 와 다른 API 다 — 회원 토큰(Authorization)으로 부르고 pg-review 쿠키 세션과 섞이지 않는다.

export type BillingMe = components["schemas"]["BillingMe"];
export type BillingPlan = BillingMe["plan"];

/** 카드 등록 창을 여는 까닭. change_card 는 지금 구독의 카드만 바꾼다(밀린 결제가 있으면 새 카드로 바로 결제한다). */
export type CheckoutPurpose = "subscribe" | "change_card";

/** 구독 상태. 게스트도 읽을 수 있고, 결제 기능이 닫혀 있으면 404 billing_unavailable 이다. */
export function fetchBillingMe(signal?: AbortSignal) {
  return apiData<BillingMe>("/v2/billing/me", { signal });
}

/**
 * 일회용 카드 등록 창 주소를 받는다. 게스트는 403 billing_member_required 다. plan 은 새 구독에만 쓰고, 주지 않으면
 * 서버가 월 구독으로 연다. 바꿀 구독이 없으면 change_card 는 409 no_subscription 이다. 서버 연 구독 스위치가 꺼져 있으면 yearly 는 422 plan_unavailable 이다.
 * 새 판 문서를 결정하지 않은 회원은 403 consent_required 라서 시트를 띄우고, 결정하면 같은 요청을 다시 보낸다.
 * 창 주소를 받을 뿐 결제는 아직 일어나지 않으므로 다시 보내도 해롭지 않다.
 */
export function startBillingCheckout({ purpose = "subscribe", plan }: { purpose?: CheckoutPurpose; plan?: BillingPlan } = {}) {
  return apiData<components["schemas"]["BillingCheckout"]>("/v2/billing/checkout", { method: "POST", body: { purpose, plan } });
}

/**
 * 다음 자동결제를 멈춘다. 이번 결제기간이 끝날 때까지 Pro 는 그대로다. 해지된 구독을 다시 불러도 같은 상태가 온다.
 * 그래서 새 판 문서 결정(403 consent_required) 뒤에 같은 요청을 다시 보내도 해롭지 않다.
 */
export function cancelBillingSubscription() {
  return apiData<BillingMe>("/v2/billing/subscription/cancel", { method: "POST", body: {} });
}
