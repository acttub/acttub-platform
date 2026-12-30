import { apiFetch } from "./client";

// ACTTUB Pro 웹 정기결제 (SOMA-818). 계약은 /v2/billing/* (docs/specs/billing/subscription.md).
//
// 카드 번호·authKey·빌링키는 이 모듈이 만지지 않는다. 서버가 일회용 카드 등록 창 주소를 주고, 브라우저는 그 주소로
// 이동할 뿐이다. 카드 등록은 토스 화면에서 하고, 토스가 서버 콜백으로 보낸 뒤 서버가 첫 결제를 한다.
// ⚠ 심사용 /v2/pg-review 와 다른 API 다 — 회원 토큰(Authorization)으로 부르고 pg-review 쿠키 세션과 섞이지 않는다.

export type BillingStatus = "none" | "active" | "canceled" | "past_due" | "expired";

/** 카드 등록 창을 여는 까닭. change_card 는 지금 구독의 카드만 바꾼다(밀린 결제가 있으면 새 카드로 바로 결제한다). */
export type CheckoutPurpose = "subscribe" | "change_card";

/** 요금제(SOMA-1068). 웹 연 구독은 서버·웹 빌드 스위치가 모두 켜졌을 때만 고를 수 있다. */
export type BillingPlan = "monthly" | "yearly";

export type BillingMe = {
  status: BillingStatus;
  pro: boolean;
  amount: number;
  period_end: string | null;
  next_billing_at: string | null;
  card_company: string | null;
  card_last4: string | null;
  provider?: "toss" | "apple" | "google" | null;
  grant_ends_at?: string | null;
  plan?: BillingPlan;
};

export type BillingCheckout = { checkout_url: string; return_url: string; expires_at: string };

/** 구독 상태. 게스트도 읽을 수 있고, 결제 기능이 닫혀 있으면 404 billing_unavailable 이다. */
export async function fetchBillingMe(options: { signal?: AbortSignal } = {}): Promise<BillingMe> {
  const { data } = await apiFetch<BillingMe>("/v2/billing/me", {
    auth: true,
    signal: options.signal,
  });
  return data;
}

/**
 * 일회용 카드 등록 창 주소를 받는다. 게스트는 403 billing_member_required 다. plan 은 새 구독에만 쓰고, 주지 않으면
 * 서버가 월 구독으로 연다. 바꿀 구독이 없으면 change_card 는 409 no_subscription 이다. 서버 연 구독 스위치가 꺼져 있으면 yearly 는 422 plan_unavailable 이다.
 * 새 판 문서를 결정하지 않은 회원은 403 consent_required 라서 시트를 띄우고, 결정하면 같은 요청을 다시 보낸다.
 * 창 주소를 받을 뿐 결제는 아직 일어나지 않으므로 다시 보내도 해롭지 않다.
 */
export async function startBillingCheckout(
  { purpose = "subscribe", plan, signal }: { purpose?: CheckoutPurpose; plan?: BillingPlan; signal?: AbortSignal } = {},
): Promise<BillingCheckout> {
  const { data } = await apiFetch<BillingCheckout>("/v2/billing/checkout", {
    method: "POST",
    body: plan ? { purpose, plan } : { purpose },
    auth: true,
    signal,
  });
  return data;
}

/**
 * 다음 자동결제를 멈춘다. 이번 결제기간이 끝날 때까지 Pro 는 그대로다. 해지된 구독을 다시 불러도 같은 상태가 온다.
 * 그래서 새 판 문서 결정(403 consent_required) 뒤에 같은 요청을 다시 보내도 해롭지 않다.
 */
export async function cancelBillingSubscription(options: { signal?: AbortSignal } = {}): Promise<BillingMe> {
  const { data } = await apiFetch<BillingMe>("/v2/billing/subscription/cancel", {
    method: "POST",
    body: {},
    auth: true,
    signal: options.signal,
  });
  return data;
}
