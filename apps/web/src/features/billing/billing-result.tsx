"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, useSyncExternalStore } from "react";

import { fetchBillingMe, type BillingMe } from "@/lib/api/v2/billing";
import { cardResultViewOf, resultViewOf, returnStatusOf } from "./billing-flow";
import { lastCheckoutPurpose } from "./checkout-purpose";

const subscribe = () => () => {};
const readSearch = () => window.location.search;
const serverSearch = () => "";
const serverPurpose = () => null;

/**
 * 토스에서 카드 등록을 마치고 돌아온 결과 화면 (SOMA-818). 첫 결제와 카드 바꾸기가 함께 쓴다.
 * 주소의 status 는 참고만 하고 구독과 카드는 서버 상태로 보인다.
 */
export function BillingResultApp() {
  const router = useRouter();
  const status = returnStatusOf(useSyncExternalStore(subscribe, readSearch, serverSearch));
  const purpose = useSyncExternalStore(subscribe, lastCheckoutPurpose, serverPurpose);
  const [me, setMe] = useState<BillingMe | null>(null);
  const [checking, setChecking] = useState(true);
  // 늘리면 서버 상태를 다시 읽는다.
  const [attempt, setAttempt] = useState(0);

  // 카드 바꾸기 창을 그냥 닫았으면 바뀐 것이 없으니 눌렀던 화면으로 돌아간다.
  const backToAccount = purpose === "change_card" && status === "canceled";
  useEffect(() => {
    if (backToAccount) router.replace("/account");
  }, [backToAccount, router]);

  useEffect(() => {
    const controller = new AbortController();
    fetchBillingMe({ signal: controller.signal })
      .then(setMe, () => {})
      .finally(() => {
        if (!controller.signal.aborted) setChecking(false);
      });
    return () => controller.abort();
  }, [attempt]);

  if (purpose === null || backToAccount) return <main className="min-h-dvh" aria-busy="true" />;

  const view = purpose === "change_card"
    ? cardResultViewOf(status, me, checking)
    : { ...resultViewOf(status, me?.pro === true && me.status === "active", me), next: { href: "/pricing", label: "ACTTUB Pro 안내로 돌아가기" } };
  return (
    <main className="mx-auto flex min-h-dvh max-w-xl flex-col items-center justify-center px-6 text-center text-[#191f28]">
      <div role="status">
        <h1 className="text-2xl font-black">{view.title}</h1>
        <p className="mt-3 text-base font-bold leading-7 text-[#4e5968]">{view.body}</p>
      </div>
      <Link href={view.next.href} className="mt-8 inline-flex h-12 items-center rounded-2xl bg-[#3182f6] px-6 text-base font-black text-white">
        {view.next.label}
      </Link>
      {purpose === "change_card" && view.tone === "wait" ? (
        <button
          type="button"
          disabled={checking}
          onClick={() => {
            setChecking(true);
            setAttempt((value) => value + 1);
          }}
          className="mt-4 text-sm font-semibold text-[#4e5968] underline underline-offset-2"
        >
          {checking ? "확인하고 있어요" : "다시 확인하기"}
        </button>
      ) : null}
    </main>
  );
}
