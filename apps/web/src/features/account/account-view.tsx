"use client";

import { queryOptions, skipToken, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { SubscriptionCard } from "@/features/billing/subscription-card";
import { TextLink } from "@/features/site/text-link";
import { fetchMe, logout, withdraw, type Me } from "@/lib/api/v2/auth";
import { ApiError, errorMessage } from "@/lib/api/v2/errors";
import { fetchMyInquiries } from "@/lib/api/v2/support";
import {
  memberProvider,
  sessionOwner,
  setMemberTokens,
  getAccessToken,
  getRefreshToken,
  subscribeAuthChange,
} from "@/lib/auth/token-store";
import { SessionQueries } from "@/lib/react/page-queries";
import { useBrowserValue } from "@/lib/react/use-browser-value";
import { useTask } from "@/lib/react/use-task";

import { PROVIDER_NAME, maskEmail } from "./account-format";
import { InquiryList } from "./inquiry-list";
import { loadMarketing, saveMarketing, type Marketing } from "./marketing-consent";

const SECTION = "border-t border-[#edf0f3] pt-10";

/** 내 계정(SOMA-834). 로그인하지 않았으면 로그인 안내만 보이고, 아래 삭제 안내는 누구에게나 보인다. */
export function AccountView() {
  // 다른 탭에서 로그인한 사람이 바뀌면 앞사람의 정보를 버리고 처음부터 다시 그린다.
  return <SessionQueries><AccountOfSession /></SessionQueries>;
}

/** 계정을 읽고, 상단 메뉴의 「<이름> 님」도 채운다(로그인 때 이름을 못 받았거나 앱에서 바꾼 경우). */
async function loadMe(provider: string, signal: AbortSignal): Promise<Me> {
  const owner = sessionOwner();
  const me = await fetchMe(signal);
  // 화면을 떠나 취소된 조회는 상단 메뉴도 바꾸지 않는다.
  signal.throwIfAborted();
  const access = getAccessToken();
  const refresh = getRefreshToken();
  if (access && refresh && sessionOwner() === owner) {
    const { id, email, status } = me;
    setMemberTokens({ access_token: access, refresh_token: refresh }, { id, email, status, name: me.profile?.name ?? null }, provider);
  }
  return me;
}

function accountQuery(provider: string | null) {
  return queryOptions({
    queryKey: ["account", provider],
    queryFn: provider ? ({ signal }) => loadMe(provider, signal) : skipToken,
  });
}

const inquiriesQuery = queryOptions({
  queryKey: ["account", "inquiries"],
  queryFn: ({ signal }) => fetchMyInquiries(signal),
});

const marketingQuery = queryOptions({
  queryKey: ["account", "marketing"],
  queryFn: ({ signal }) => loadMarketing(signal),
});

function AccountOfSession() {
  // null = 아직 브라우저를 못 봤다(서버 그림), "" = 회원 아님, 그 밖 = 로그인한 제공자.
  const provider = useBrowserValue(() => memberProvider() ?? "", subscribeAuthChange);
  const withdrawn = useBrowserValue(() => new URLSearchParams(window.location.search).get("withdrawn") === "1");
  const account = useQuery(accountQuery(provider));

  if (provider === "" && withdrawn) {
    return (
      <section role="status">
        <h2 className="text-xl font-black">탈퇴가 끝났어요</h2>
        <p className="mt-2 text-base leading-7 text-[#4e5968]">
          그동안 ACTTUB을 써 주셔서 고마워요. App Store·Google Play에서 구독했다면 그곳에서 따로 해지해 주세요.
        </p>
        <TextLink href="/" className="mt-4 inline-block text-sm">
          처음으로
        </TextLink>
      </section>
    );
  }
  if (provider === "") {
    return (
      <section>
        <p className="text-base leading-7 text-[#4e5968]">로그인하면 구독과 문의를 확인하고, 로그아웃과 탈퇴를 할 수 있어요.</p>
        <Link
          href="/login?next=/account"
          className="mt-5 inline-flex h-14 items-center rounded-2xl bg-[#3182f6] px-8 text-[17px] font-bold text-white"
        >
          로그인
        </Link>
        <p className="mt-4 text-[15px] text-[#4e5968]">
          계정이 없나요?{" "}
          <Link href="/signup" className="font-bold text-[#3182f6]">
            가입하기
          </Link>
        </p>
      </section>
    );
  }
  if (account.isLoadingError) {
    // 잠깐의 실패에 다시 로그인하라고 하지 않는다. 로그인이 정말 풀린 401 만 로그인으로 보낸다.
    const loginAgain = account.error instanceof ApiError && account.error.status === 401;
    return (
      <section role="alert">
        <p className="text-base">{errorMessage(account.error, "계정 정보를 불러오지 못했어요.")}</p>
        {loginAgain ? (
          <TextLink href="/login?next=/account" className="mt-3 inline-block">
            다시 로그인하기
          </TextLink>
        ) : (
          <button type="button" onClick={() => void account.refetch()} className="mt-3 font-semibold text-[#3182f6]">
            다시 시도하기
          </button>
        )}
      </section>
    );
  }
  if (!provider || !account.data) {
    return (
      <div aria-hidden="true" className="space-y-4">
        <div className="h-7 w-24 animate-pulse rounded bg-[#e5e8eb]" />
        <div className="h-32 animate-pulse rounded-[28px] bg-[#f2f4f6]" />
        <div className="h-4 w-56 animate-pulse rounded bg-[#e5e8eb]" />
      </div>
    );
  }
  return <MemberAccount me={account.data} provider={provider} />;
}

function MemberAccount({ me, provider }: { me: Me; provider: string }) {
  // 둘 다 못 읽으면 그 칸만 숨긴다. 문의하기 링크는 남는다.
  const inquiries = useQuery(inquiriesQuery).data;
  const marketing = useQuery(marketingQuery).data;
  const [confirming, setConfirming] = useState(false);
  const signOut = useTask(async () => {
    await logout().catch(() => undefined);
    window.location.assign("/");
    return "leaving";
  }, "");
  const leave = useTask(async () => {
    await withdraw();
    window.location.assign("/account?withdrawn=1");
    return "leaving";
  }, "탈퇴하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
  const busy = signOut.busy || leave.busy;

  return (
    <div className="space-y-10">
      <SubscriptionCard />

      <section aria-labelledby="account-info" className={SECTION}>
        <h2 id="account-info" className="text-xl font-black">
          계정
        </h2>
        <dl className="mt-5 space-y-4 text-base leading-7">
          {[
            ["이름", me.profile?.name || "아직 없어요"],
            ["이메일", maskEmail(me.email)],
            ["로그인", PROVIDER_NAME[provider] ?? provider],
          ].map(([label, value]) => (
            <div key={label} className="flex gap-6">
              <dt className="w-20 shrink-0 text-[#8b95a1]">{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
        <p className="mt-5 text-sm leading-6 text-[#8b95a1]">사진·소개 같은 프로필은 앱 프로필 탭에서 바꿔요.</p>
      </section>

      <section aria-labelledby="account-inquiries" className={SECTION}>
        <div className="flex items-baseline justify-between gap-4">
          <h2 id="account-inquiries" className="text-xl font-black">
            내 문의
          </h2>
          <TextLink href="/help/contact" className="text-[15px]">
            새 문의하기
          </TextLink>
        </div>
        {inquiries ? <InquiryList items={inquiries} /> : null}
      </section>

      {marketing ? <MarketingSwitch loaded={marketing} /> : null}

      <section className={SECTION}>
        {!confirming ? (
          <div className="flex gap-6 text-[15px] text-[#8b95a1]">
            <button type="button" disabled={busy} onClick={() => void signOut.run()}>
              로그아웃
            </button>
            <button type="button" disabled={busy} onClick={() => setConfirming(true)}>
              회원 탈퇴
            </button>
          </div>
        ) : (
          <div className="space-y-3">
            <p className="text-sm leading-6 text-[#4e5968]">
              탈퇴하면 되돌릴 수 없어요. 아래 안내를 확인했다면 한 번 더 눌러 주세요.
              <br />
              <span className="font-semibold text-[#191f28]">탈퇴해도 App Store·Google Play 구독은 자동으로 해지되지 않아요.</span>
            </p>
            <div className="flex gap-2">
              <button
                type="button"
                disabled={busy}
                onClick={() => void leave.run()}
                className="rounded-2xl bg-[#f04452] px-4 py-2.5 text-sm font-bold text-white"
              >
                탈퇴
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => setConfirming(false)}
                className="rounded-2xl px-4 py-2.5 text-sm font-bold text-[#4e5968] ring-1 ring-[#e5e8eb]"
              >
                그만두기
              </button>
            </div>
          </div>
        )}
        {leave.error ? (
          <p role="alert" className="mt-4 text-sm leading-6 text-[#f04452]">
            {leave.error}
          </p>
        ) : null}
        {busy ? (
          <p role="status" className="mt-4 text-sm font-semibold text-[#4e5968]">
            {signOut.busy ? "로그아웃하는 중이에요" : "탈퇴하는 중이에요"}
          </p>
        ) : null}
      </section>
    </div>
  );
}

function MarketingSwitch({ loaded }: { loaded: Marketing }) {
  const client = useQueryClient();
  const { on } = loaded;
  const change = useTask(
    async () => {
      await saveMarketing(loaded.documentIds, !on);
      await client.cancelQueries(marketingQuery);
      client.setQueryData(marketingQuery.queryKey, { ...loaded, on: !on });
    },
    () => "바꾸지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
  return (
    <section aria-labelledby="account-notify" className={SECTION}>
      <h2 id="account-notify" className="text-xl font-black">
        알림
      </h2>
      <div className="mt-5 flex items-center justify-between gap-4">
        <span id="marketing-label" className="text-base">
          혜택·이벤트 소식 받기
        </span>
        <button
          type="button"
          role="switch"
          aria-checked={on}
          aria-labelledby="marketing-label"
          disabled={change.busy}
          onClick={() => void change.run()}
          className={`relative h-8 w-14 shrink-0 rounded-full transition ${on ? "bg-[#3182f6]" : "bg-[#d1d6db]"}`}
        >
          <span className={`absolute top-1 h-6 w-6 rounded-full bg-white transition-all ${on ? "left-7" : "left-1"}`} />
        </button>
      </div>
      {change.error ? (
        <p role="alert" className="mt-3 text-sm text-[#f04452]">
          {change.error}
        </p>
      ) : null}
    </section>
  );
}
