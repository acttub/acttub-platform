"use client";

import { queryOptions, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { TextLink } from "@/features/site/text-link";
import { ApiError, errorMessage } from "@/lib/api/v2/errors";
import { getPgReviewResult, logoutPgReview, type PgReviewResult } from "@/lib/api/v2/pg-review";
import { withPageQueries } from "@/lib/react/page-queries";

import { describeResult } from "./pg-review-flow";

// 서버가 세션에 보관한 안전한 결과만 읽는다. 주소에는 authKey·state 가 남지 않는다(서버가 302 로 지운다).

const POLL_MS = 3_000;
const MAX_POLLS = 20;

const TONE_CLASS = {
  success: "bg-[#e8f7ee] text-[#0b6b2e]",
  danger: "bg-[#fdecec] text-[#a1262b]",
  pending: "bg-[#eef4ff] text-[#1b4fb8]",
  neutral: "bg-[#f2f4f6] text-[#4e5968]",
} as const;

function reviewResultQuery(asked: number | null) {
  return queryOptions({
    queryKey: ["pg-review", "result", asked],
    enabled: asked !== null,
    queryFn: ({ signal }) => getPgReviewResult(signal),
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    refetchIntervalInBackground: true,
    refetchInterval: ({ state }) => {
      // 첫 답도 한 번으로 센다. 요청이 끝나야 다음 3초를 재고, 실패하면 수동 확인만 남긴다.
      if (state.fetchStatus !== "idle" || state.status !== "success" || !state.data) return false;
      return state.dataUpdateCount <= MAX_POLLS && describeResult(state.data).polling ? POLL_MS : false;
    },
  });
}

export const PgReviewResultApp = withPageQueries(PgReviewResultAppContent);

function PgReviewResultAppContent() {
  // 직접 다시 확인하면 늘려 처음부터 읽는다. 저절로 다시 읽는 동안에는 앞의 결과를 그대로 보인다.
  const [asked, setAsked] = useState(0);
  const [loggedOut, setLoggedOut] = useState(false);
  const read = useQuery(reviewResultQuery(loggedOut ? null : asked));

  function refresh() {
    setAsked(asked + 1);
  }

  const signedOut = read.error instanceof ApiError && [401, 403].includes(read.error.status);
  return (
    <main className="ph-no-capture mx-auto min-h-dvh w-full max-w-3xl px-6 py-12 sm:py-16" data-ph-no-capture>
      <p className="text-sm font-semibold text-[#3182f6]">ACTTUB 결제 심사용 화면</p>
      <h1 className="mt-3 text-3xl font-bold tracking-[-0.03em] text-[#191f28]">테스트 결제 결과</h1>
      <div aria-live="polite" className="mt-8">
        {loggedOut || signedOut ? (
          <section className="rounded-3xl border border-[#e5e8eb] bg-white p-6">
            <p className="text-base leading-7 text-[#4e5968]">심사용 로그인이 끝났어요. 결과를 보려면 다시 로그인해 주세요.</p>
            <TextLink href="/pg-review" className="mt-4 inline-block underline underline-offset-4">
              로그인 화면으로
            </TextLink>
          </section>
        ) : read.isLoadingError ? (
          <section role="alert" className="rounded-3xl border border-[#e5e8eb] bg-white p-6">
            <p className="text-base leading-7 text-[#4e5968]">{errorMessage(read.error, "결과를 불러오지 못했어요. 잠시 뒤 다시 시도해 주세요.")}</p>
            <button type="button" onClick={refresh} className="mt-4 min-h-11 font-semibold text-[#3182f6] underline underline-offset-4">
              다시 불러오기
            </button>
          </section>
        ) : read.data ? (
          <ResultCard result={read.data} onRefresh={refresh} onLogout={() => logoutPgReview().finally(() => setLoggedOut(true))} />
        ) : (
          <p role="status" className="text-base text-[#6b7684]">
            결과를 불러오는 중이에요.
          </p>
        )}
      </div>
    </main>
  );
}

function ResultCard({ result, onRefresh, onLogout }: { result: PgReviewResult; onRefresh: () => void; onLogout: () => void }) {
  const { tone, title, body, polling, canRetry } = describeResult(result);
  const facts = [
    { label: "상품", value: <>ACTTUB Pro 월 구독 테스트 · {result.amount.toLocaleString("ko-KR")}원(부가세 포함)</> },
    { label: "주문번호", value: result.orderId, className: "inline break-all" },
    { label: "승인 시각", value: result.approvedAt && formatTime(result.approvedAt) },
    { label: "오류 코드", value: tone === "danger" && result.errorCode, className: "inline break-all" },
  ];
  return (
    <section className="rounded-3xl border border-[#e5e8eb] bg-white p-6 sm:p-8">
      <div className={`rounded-2xl p-5 ${TONE_CLASS[tone]}`}>
        <h2 className="text-xl font-bold">{title}</h2>
        <p className="mt-2 text-sm leading-7">{body}</p>
      </div>
      <dl className="mt-6 space-y-2 text-sm leading-6 text-[#4e5968]">
        {facts
          .filter((fact) => fact.value)
          .map(({ label, value, className = "inline" }) => (
            <div key={label}>
              <dt className="inline font-bold text-[#191f28]">{label} </dt>
              <dd className={className}>{value}</dd>
            </div>
          ))}
      </dl>
      <p className="mt-6 text-sm leading-6 text-[#6b7684]">테스트 결제예요. 실제 돈은 빠져나가지 않았고, 구독 권한과 자동 갱신은 없어요.</p>
      <div className="mt-6 flex flex-col gap-3 sm:flex-row">
        {polling || result.status === "unknown" ? (
          <button type="button" onClick={onRefresh} className="min-h-12 rounded-2xl bg-[#3182f6] px-5 font-bold text-white">
            결과 다시 확인
          </button>
        ) : null}
        {canRetry && (
          <Link
            href="/pg-review"
            className="inline-flex min-h-12 items-center justify-center rounded-2xl bg-[#3182f6] px-5 font-bold text-white"
          >
            처음 화면으로
          </Link>
        )}
        <button type="button" onClick={onLogout} className="min-h-12 rounded-2xl border border-[#d1d6db] px-5 font-semibold text-[#4e5968]">
          심사용 로그아웃
        </button>
      </div>
    </section>
  );
}

function formatTime(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString("ko-KR", { timeZone: "Asia/Seoul", hour12: false });
}
