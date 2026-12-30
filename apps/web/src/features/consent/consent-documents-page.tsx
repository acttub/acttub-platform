"use client";

import { useQuery } from "@tanstack/react-query";

import { ConsentMarkdown } from "@/features/consent/consent-markdown";
import { withPageQueries } from "@/lib/react/page-queries";

import type { ConsentDocumentsPageData } from "./consent-documents";
import { DocumentPage, DocumentPageFailed } from "./document-page";
import { documentsQuery, noticesQuery } from "./queries";

/**
 * 동의 문서 공개 페이지(/terms). 누구에게나 모든 동의 문서의 현재 판 전문과 개인정보
 * 처리방침(고지) 전문을 보여 주고 결정 버튼이 없다 — 게스트 토큰이 있든 없든 같다
 * (account.consent). 결정은 기능 안의 시트에서만 받는다(consent-sheet.tsx). 판은 API 가
 * 주는 것을 그대로 그린다. 본문은 웹 서버가 받아 HTML 에 싣고(`initial`), 못 실었으면 브라우저가 바로 묻는다.
 */
export const ConsentDocumentsPage = withPageQueries(ConsentDocumentsPageContent);

function ConsentDocumentsPageContent({ initial }: { initial: ConsentDocumentsPageData | null }) {
  const docs = useQuery({ ...documentsQuery, initialData: initial?.documents });
  const info = useQuery({ ...noticesQuery, initialData: initial?.notices });
  if (docs.isLoadingError || info.isLoadingError) {
    return (
      <DocumentPageFailed
        title="동의 문서를 불러오지 못했어요"
        error={docs.isLoadingError ? docs.error : info.error}
        retry={() => {
          if (docs.isLoadingError) void docs.refetch();
          if (info.isLoadingError) void info.refetch();
        }}
      />
    );
  }
  if (!docs.data || !info.data) {
    return (
      <DocumentPage title="동의 문서를 불러오고 있어요">
        <p className="rounded-2xl bg-[#f2f4f6] p-4 text-sm text-[#4e5968]">
          필요한 문서를 불러오는 중이에요.
        </p>
      </DocumentPage>
    );
  }

  const documents = docs.data;
  const notices = info.data;
  return (
    <DocumentPage
      title="동의 문서"
      lead="지금 적용 중인 동의 문서와 개인정보 처리방침을 확인할 수 있어요."
    >
      <div className="space-y-5">
        {documents.length === 0 ? (
          <p className="rounded-3xl border border-[#e5e8eb] bg-white p-6 text-sm text-[#4e5968]">
            현재 공개된 동의 문서가 없어요.
          </p>
        ) : null}
        {documents.map((document) => (
          <DocumentCard key={document.id} {...document} label={document.required ? "필수 동의" : "선택 동의"}>
            <footer className="flex flex-wrap gap-x-4 gap-y-1 border-t border-[#f2f4f6] bg-[#f9fafb] px-6 py-4 text-xs text-[#8b95a1]">
              <span>버전 {document.version}</span>
              <span>시행일 {formatPublishedAt(document.published_at)}</span>
            </footer>
          </DocumentCard>
        ))}
        {/* 고지는 동의 문서가 아니라서 판도 시행일도 없다 — 서버가 주지 않는 값을 지어내 그리지 않는다(결정 I-6). */}
        {notices.map((notice) => (
          <DocumentCard key={notice.type} {...notice} label="안내" />
        ))}
      </div>
    </DocumentPage>
  );
}

function DocumentCard({
  label,
  title,
  body,
  children,
}: {
  label: string;
  title: string;
  body: string;
  children?: React.ReactNode;
}) {
  return (
    <article className="overflow-hidden rounded-3xl border border-[#e5e8eb] bg-white shadow-sm">
      <div className="p-6">
        <p className="text-xs font-semibold text-[#8b95a1]">{label}</p>
        <h2 className="mt-1 text-lg font-bold tracking-[-0.02em] text-[#191f28]">{title}</h2>
        <div
          tabIndex={0}
          className="lay-out-late mt-5 max-h-64 overflow-y-auto rounded-2xl bg-[#f9fafb] p-4 outline-none focus:ring-2 focus:ring-[#90c2ff]"
        >
          <ConsentMarkdown source={body} />
        </div>
      </div>
      {children}
    </article>
  );
}

// 시행일은 발행 시각이다. 문서는 발행하는 순간 효력이 생긴다(account.consent).
function formatPublishedAt(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleDateString("ko-KR", { dateStyle: "long", timeZone: "Asia/Seoul" });
}
