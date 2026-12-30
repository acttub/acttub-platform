"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect } from "react";

import { fetchBillingMe } from "@/lib/api/v2/billing";
import { useBrowserValue } from "@/lib/react/use-browser-value";
import { useResource } from "@/lib/react/use-resource";

import { cardResultViewOf, resultViewOf, returnStatusOf } from "./billing-flow";
import { lastCheckoutPurpose } from "./checkout-purpose";

/**
 * 토스에서 카드 등록을 마치고 돌아온 결과 화면 (SOMA-818). 첫 결제와 카드 바꾸기가 함께 쓴다.
 * 주소의 status 는 참고만 하고 구독과 카드는 서버 상태로 보인다.
 */
export function BillingResultApp() {
  const router = useRouter();
  const status = returnStatusOf(useBrowserValue(() => window.location.search) ?? "");
  const purpose = useBrowserValue(lastCheckoutPurpose);
  // 못 읽으면 앞서 읽은 상태로 보인다.
  const { data: me, state, retry } = useResource("billing", (_key, signal) => fetchBillingMe(signal), "");
  const checking = state === "loading";

  // 카드 바꾸기 창을 그냥 닫았으면 바뀐 것이 없으니 눌렀던 화면으로 돌아간다.
  const backToAccount = purpose === "change_card" && status === "canceled";
  useEffect(() => {
    if (backToAccount) router.replace("/account");
  }, [backToAccount, router]);

  if (purpose === null || backToAccount) return <main className="min-h-dvh" aria-busy="true" />;

  const changing = purpose === "change_card";
  const card = cardResultViewOf(status, me, checking);
  const { tone, title, body } = changing ? card : resultViewOf(status, me?.pro === true && me.status === "active", me);
  const [href, label] = !changing
    ? ["/pricing", "ACTTUB Pro 안내로 돌아가기"]
    : card.ended
      ? ["/pricing", "다시 구독하기"]
      : ["/account", "내 계정으로 돌아가기"];
  return (
    <main className="mx-auto flex min-h-dvh max-w-xl flex-col items-center justify-center px-6 text-center text-[#191f28]">
      <div role="status">
        <h1 className="text-2xl font-black">{title}</h1>
        <p className="mt-3 text-base font-bold leading-7 text-[#4e5968]">{body}</p>
      </div>
      <Link href={href} className="mt-8 inline-flex h-12 items-center rounded-2xl bg-[#3182f6] px-6 text-base font-black text-white">
        {label}
      </Link>
      {changing && tone === "wait" ? (
        <button
          type="button"
          disabled={checking}
          onClick={retry}
          className="mt-4 text-sm font-semibold text-[#4e5968] underline underline-offset-2"
        >
          {checking ? "확인하고 있어요" : "다시 확인하기"}
        </button>
      ) : null}
    </main>
  );
}
