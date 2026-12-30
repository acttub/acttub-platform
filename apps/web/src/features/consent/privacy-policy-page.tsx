"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { ConsentMarkdown } from "@/features/consent/consent-markdown";
import type { ConsentNotice } from "@/lib/api/v2/types";
import { withPageQueries } from "@/lib/react/page-queries";

import { DocumentPage, DocumentPageFailed } from "./document-page";
import { requirePrivacyPolicy } from "./privacy-policy";
import { noticesQuery } from "./queries";

const CARD = "rounded-3xl border border-[#e5e8eb] bg-white p-6 shadow-sm sm:p-8";

/**
 * 개인정보 처리방침 공개 페이지(/privacy). 스토어·푸터·앱이 가리키는 주소다. /terms 와 같은
 * 고지(GET /v2/consents/notices)를 받아 전문을 그대로 그린다. 정본은 서버의
 * consent-docs/privacy_policy.md 하나라서 웹에 사본을 두지 않는다.
 *
 * 검색 엔진이 읽도록 본문은 웹 서버가 받아 HTML에 싣는다(`initial`). 서버가 받지 못했으면
 * 브라우저가 묻는다.
 */
export const PrivacyPolicyPage = withPageQueries(PrivacyPolicyPageContent);

function PrivacyPolicyPageContent({ initial }: { initial: ConsentNotice | null }) {
  const policy = useQuery({
    ...noticesQuery,
    initialData: initial ? [initial] : undefined,
    select: requirePrivacyPolicy,
  });
  if (policy.isLoadingError) {
    return (
      <DocumentPageFailed
        title="개인정보 처리방침을 불러오지 못했어요"
        error={policy.error}
        retry={() => void policy.refetch()}
      />
    );
  }
  if (!policy.data) {
    return (
      <DocumentPage title="개인정보 처리방침">
        <PrivacyPolicySkeleton />
      </DocumentPage>
    );
  }

  return (
    <DocumentPage title={policy.data.title}>
      <article className={`lay-out-late ${CARD}`}>
        <ConsentMarkdown source={policy.data.body} />
      </article>
      <p className="mt-6 text-sm text-[#6b7684]">
        이용약관과 동의 문서는{" "}
        <Link href="/terms" className="font-semibold text-[#3182f6] underline underline-offset-4">
          안전 약속
        </Link>
        에서 볼 수 있어요.
      </p>
    </DocumentPage>
  );
}

const SKELETON_LINES = ["w-11/12", "w-full", "w-4/5", "w-full", "w-3/5", "w-10/12", "w-full", "w-2/3"];

/** 본문 자리를 미리 잡아 둔다. 문구 대신 모양만 보이고, 화면 낭독기에는 불러오는 중이라고 알린다. */
function PrivacyPolicySkeleton() {
  return (
    <div role="status" aria-busy="true" aria-label="개인정보 처리방침을 불러오는 중" className={CARD}>
      <div className="animate-pulse space-y-6">
        {[0, 1].map((section) => (
          <div key={section} className="space-y-3">
            <div className="h-5 w-1/3 rounded-lg bg-[#eef1f4]" />
            {SKELETON_LINES.slice(section * 3, section * 3 + 5).map((width, index) => (
              <div key={index} className={`h-3.5 rounded-md bg-[#f2f4f6] ${width}`} />
            ))}
          </div>
        ))}
      </div>
    </div>
  );
}
