"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

import { startBillingCheckout, type BillingPlan, type CheckoutPurpose } from "@/lib/api/v2/billing";
import { useTask } from "@/lib/react/use-task";

import { PLAN_OPTIONS, safeCheckoutUrl, startMessage, startOutcomeOf, won } from "./billing-flow";
import { rememberCheckoutPurpose } from "./checkout-purpose";

/**
 * 「Pro 구독하기」 (SOMA-818). 서버에서 일회용 카드 등록 창 주소를 받아 그 주소로 이동한다 — 카드는 토스 화면에서만 입력하고
 * 우리 페이지는 카드 정보를 받지 않는다. NEXT_PUBLIC_BILLING_WEB_ENABLED 빌드에서만 /pricing 이 이 버튼을 쓴다.
 * plan 을 주지 않으면 요금제 없이(서버가 월 구독으로) 연다. 내 계정의 「카드 바꾸기」도 purpose 만 바꿔 이 버튼을 쓴다.
 */
export function SubscribeButton({
  className,
  children,
  plan,
  purpose = "subscribe",
}: {
  className: string;
  children: React.ReactNode;
  plan?: BillingPlan;
  purpose?: CheckoutPurpose;
}) {
  const router = useRouter();
  const { busy, error, run } = useTask(
    async () => {
      const url = safeCheckoutUrl((await startBillingCheckout({ purpose, plan })).checkout_url);
      if (!url) throw new Error("unsafe_checkout_url");
      rememberCheckoutPurpose(purpose);
      window.location.assign(url);
    },
    (cause) => {
      const outcome = startOutcomeOf(cause);
      if (outcome.kind !== "login_required") return startMessage(outcome);
      // 문서를 새로 열면 광고로 들어온 표시(signup-utm)를 잃는다.
      router.push(purpose === "change_card" ? "/login?next=/account" : "/login?next=/pricing");
      return null;
    },
  );

  return (
    <>
      <button type="button" onClick={() => void run()} disabled={busy} className={className}>
        {children}
      </button>
      {error ? (
        <p role="alert" className="mt-3 text-sm font-bold leading-6 text-[#f04452]">
          {error}
        </p>
      ) : null}
    </>
  );
}

/**
 * 월/연 선택과 구독 버튼(SOMA-1068). WEB_YEARLY_ENABLED 빌드의 /pricing Pro 카드에서만 쓴다. 기본은 월이고, 고른 요금제로 결제 창을 연다.
 * 새 창·시트 없이 카드 안의 두 칸 라디오다.
 */
export function PlanSubscribe({ className, children }: { className: string; children: React.ReactNode }) {
  const [chosen, setChosen] = useState<BillingPlan>("monthly");
  return (
    <>
      <fieldset className="mt-5">
        <legend className="text-[13.5px] font-bold text-[#4e5968]">요금제 선택</legend>
        <div className="mt-2 grid grid-cols-2 gap-2">
          {PLAN_OPTIONS.map(({ plan, label, amount }) => {
            const selected = plan === chosen;
            return (
              <label
                key={plan}
                className={`flex cursor-pointer flex-col rounded-[14px] border-2 bg-white px-4 py-3 transition focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-[#4880ee] ${
                  selected ? "border-[#4880ee]" : "border-[#e5e8eb] hover:border-[#c9d6f5]"
                }`}
              >
                <input type="radio" name="pro-plan" value={plan} checked={selected} onChange={() => setChosen(plan)} className="sr-only" />
                <span className={`text-[13.5px] font-bold ${selected ? "text-[#3268d8]" : "text-[#6b7684]"}`}>{label} 구독</span>
                <span className="mt-0.5 text-[17px] font-extrabold tracking-[-0.02em] text-[#191f28]">
                  {label} {won(amount)}
                </span>
              </label>
            );
          })}
        </div>
      </fieldset>
      <SubscribeButton className={className} plan={chosen}>
        {children}
      </SubscribeButton>
    </>
  );
}
