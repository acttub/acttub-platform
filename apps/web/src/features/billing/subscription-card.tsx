"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import { PAYMENT_START_NOTICE } from "@/features/help/help-content";
import { TextLink } from "@/features/site/text-link";
import { cancelBillingSubscription, type BillingMe } from "@/lib/api/v2/billing";
import { ApiError } from "@/lib/api/v2/errors";
import { useTask } from "@/lib/react/use-task";

import { CONSENT_REQUIRED_MESSAGE, cancelConfirmMessage, cancelDoneMessage, isConsentRequired, subscriptionViewOf } from "./billing-flow";
import { billingQuery } from "./billing-query";
import { SubscribeButton } from "./subscribe-button";

/**
 * 내 계정의 「구독」 칸 (SOMA-818, SOMA-834). 이 화면에서 상자로 묶는 곳은 여기 하나뿐이다.
 * 웹(토스) 구독은 상태를 보고 여기서 카드를 바꾸거나 해지한다. 앱 스토어 구독은 그 스토어에서 바꾸고 해지하는 길만 안내한다.
 * 서버가 결제를 닫아 두면(404) 결제 시작 안내만 보인다. 웹 결제를 연 빌드가 아니어도 스토어 구독은 읽는다.
 */
export function SubscriptionCard() {
  const billing = useQuery(billingQuery);
  return (
    <section aria-labelledby="account-subscription" aria-busy={billing.isPending}>
      <h2 id="account-subscription" className="text-xl font-black">
        구독
      </h2>
      <div className="mt-5 rounded-[28px] bg-[#f2f4f6] p-6 sm:p-8">
        {billing.data ? (
          <Subscription me={billing.data} />
        ) : billing.isPending ? (
          <>
            <div className="h-6 w-24 animate-pulse rounded bg-[#e5e8eb]" />
            <div className="mt-4 h-4 w-56 animate-pulse rounded bg-[#e5e8eb]" />
          </>
        ) : isConsentRequired(billing.error) ? (
          // 새 판 문서를 결정하지 않아 서버가 막았고, 배우가 동의 시트를 닫았다. 다시 읽다가 또 막히면 시트가 다시 뜬다.
          <>
            <p className="text-base leading-7 text-[#4e5968]">{CONSENT_REQUIRED_MESSAGE} 동의하면 구독 정보를 볼 수 있어요.</p>
            <button
              type="button"
              onClick={() => void billing.refetch()}
              className="mt-3 rounded-2xl bg-[#3182f6] px-4 py-2.5 text-sm font-bold text-white"
            >
              동의 문서 보기
            </button>
          </>
        ) : (
          <>
            <p className="text-base leading-7 text-[#4e5968]">
              {billing.error instanceof ApiError && billing.error.status === 404
                ? PAYMENT_START_NOTICE
                : "구독 정보를 불러오지 못했어요. 잠시 뒤 다시 열어 주세요."}
            </p>
            <TextLink href="/pricing" className="mt-3 inline-block text-sm">
              요금 안내 보기
            </TextLink>
          </>
        )}
      </div>
    </section>
  );
}

function Subscription({ me }: { me: BillingMe }) {
  // 해지하면 서버가 준 새 상태로 바꿔 보인다.
  const client = useQueryClient();
  const [canceled, setCanceled] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const cancel = useTask(
    async () => {
      const updated = await cancelBillingSubscription();
      await client.cancelQueries(billingQuery);
      client.setQueryData(billingQuery.queryKey, updated);
      setCanceled(true);
      setConfirming(false);
    },
    () => "해지하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
  const done = canceled && !cancel.busy && (me.status === "canceled" || me.status === "expired");
  const notice = done ? cancelDoneMessage(me) : cancel.error;
  const view = subscriptionViewOf(me);
  return (
    <>
      <p className="flex flex-wrap items-center gap-2.5">
        <span className="text-xl font-black text-[#191f28]">{view.title}</span>
        {view.badge ? <span className="rounded-lg bg-white px-2.5 py-1 text-[13px] font-bold text-[#4e5968]">{view.badge}</span> : null}
      </p>
      {view.summary ? <p className="mt-3 text-base leading-7 text-[#191f28]">{view.summary}</p> : null}
      <ul className="mt-3 space-y-1 text-[15px] leading-7 text-[#4e5968]">
        {view.lines.map((line) => (
          <li key={line}>{line}</li>
        ))}
      </ul>
      {notice ? (
        <p role="status" className="mt-4 rounded-2xl bg-[#e8f3ff] p-4 text-sm leading-6 text-[#1b64da]">
          {notice}
        </p>
      ) : null}
      {view.showPricing ? (
        <TextLink href="/pricing" className="mt-4 inline-block text-sm">
          요금 안내·Pro 구독하기
        </TextLink>
      ) : null}
      {view.cancelable ? (
        <SubscribeButton
          purpose="change_card"
          className="mt-4 block rounded-2xl bg-white px-4 py-2.5 text-sm font-bold text-[#191f28] ring-1 ring-[#e5e8eb]"
        >
          카드 바꾸기
        </SubscribeButton>
      ) : null}
      {view.cancelable && !confirming ? (
        <button
          type="button"
          onClick={() => setConfirming(true)}
          className="mt-4 block text-sm font-semibold text-[#4e5968] underline underline-offset-2"
        >
          구독 해지하기
        </button>
      ) : null}
      {view.cancelable && confirming ? (
        <div className="mt-4 space-y-3">
          <p className="text-sm leading-6 text-[#4e5968]">
            {cancelConfirmMessage(me)} 환불은 <TextLink href="/refund">해지·환불 정책</TextLink>을 따라요.
          </p>
          <div className="flex gap-2">
            <button
              type="button"
              disabled={cancel.busy}
              onClick={() => void cancel.run()}
              className="rounded-2xl bg-[#191f28] px-4 py-2.5 text-sm font-bold text-white"
            >
              {cancel.busy ? "해지하는 중이에요" : "해지"}
            </button>
            <button
              type="button"
              disabled={cancel.busy}
              onClick={() => setConfirming(false)}
              className="rounded-2xl px-4 py-2.5 text-sm font-bold text-[#4e5968] ring-1 ring-[#e5e8eb]"
            >
              그만두기
            </button>
          </div>
        </div>
      ) : null}
    </>
  );
}
