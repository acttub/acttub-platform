import { errorMessage } from "@/lib/api/v2/errors";

/** 동의 문서(/terms)와 처리방침(/privacy) 공개 페이지의 바깥틀. */
export function DocumentPage({
  title,
  lead,
  children,
}: {
  title: string;
  lead?: string;
  children: React.ReactNode;
}) {
  return (
    <main className="mx-auto min-h-dvh w-full max-w-3xl px-6 py-12 sm:py-16">
      <p className="text-sm font-semibold text-[#3182f6]">Acttub 안전 약속</p>
      <h1 className="mt-3 text-3xl font-bold tracking-[-0.03em] text-[#191f28]">{title}</h1>
      {lead ? <p className="mt-3 max-w-2xl text-base leading-7 text-[#4e5968]">{lead}</p> : null}
      <div className="mt-8">{children}</div>
    </main>
  );
}

/** 본문을 받지 못했을 때. 빈 화면 대신 까닭과 다시 시도를 보인다. */
export function DocumentPageFailed({
  title,
  error,
  retry,
}: {
  title: string;
  error: unknown;
  retry: () => void;
}) {
  return (
    <DocumentPage title={title}>
      <p role="alert" className="rounded-2xl bg-[#fff4f4] p-4 text-sm leading-6 text-[#d92d20]">
        {errorMessage(error, "잠시 뒤 다시 시도해 주세요.")}
      </p>
      <button
        type="button"
        onClick={retry}
        className="mt-5 h-12 w-full rounded-2xl bg-[#3182f6] px-4 text-sm font-black text-white transition hover:bg-[#1b64da]"
      >
        다시 시도하기
      </button>
    </DocumentPage>
  );
}
