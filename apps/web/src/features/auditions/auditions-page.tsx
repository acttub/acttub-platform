"use client";

// app.audition — /auditions. 공고는 매일 두 번 바뀌므로 프리렌더된 HTML에는 싣지 않고, 열 때마다 /v2/auditions 를
// 묻는다. 찜·봤음은 이 브라우저에만 둔다(marks). 공고 제목·출연료 문구는 외부 원문이라 React 텍스트로만 넣는다.

import { queryOptions, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
  EMPTY_AUDITION_FILTERS,
  auditionSections,
  filterAuditions,
  groupCounts,
  isNewPosting,
  payText,
  shortDate,
} from "@acttub/shared/auditions";
import { kstDayKey } from "@acttub/shared/kst";

import { Badge, Chip } from "@/features/site/badge";
import { SiteLayout } from "@/features/site/site-chrome";
import { getAuditions, type AuditionPosting } from "@/lib/api/v2/auditions";
import { errorMessage } from "@/lib/api/v2/errors";
import { withPageQueries } from "@/lib/react/page-queries";

import {
  BUCKET_LABEL,
  CATEGORY_LABEL,
  GROUP_LABEL,
  collectedAgo,
  ddayLabel,
  type DdayTone,
} from "./audition-list";
import { readMarks, writeMarks, type AuditionMark } from "./marks";

const TOGGLES = [
  ["week", "7일 안에 마감"],
  ["paid", "출연료 명시"],
  ["starred", "★ 찜한 공고"],
] as const;

/** 표시한 공고들과, 하나를 켜거나 끄는 함수. */
function useMarks(mark: AuditionMark) {
  // 서버 렌더에서는 저장소가 없어 빈 집합이다. 카드는 응답이 온 뒤에야 그려지므로 하이드레이션과 어긋나지 않는다.
  const [ids, setIds] = useState(() => readMarks(mark));
  const set = (id: string, on: boolean) => {
    const next = new Set(ids);
    if (on) next.add(id);
    else next.delete(id);
    setIds(next);
    writeMarks(mark, next);
  };
  return [ids, set] as const;
}

const auditionsQuery = queryOptions({
  queryKey: ["auditions"],
  queryFn: getAuditions,
  staleTime: 300_000,
});

export const AuditionsPage = withPageQueries(AuditionsPageContent);

function AuditionsPageContent() {
  const auditions = useQuery(auditionsQuery);
  const [filters, setFilters] = useState(EMPTY_AUDITION_FILTERS);
  const [starred, star] = useMarks("starred");
  const [seen, see] = useMarks("seen");

  const items = auditions.data?.items ?? [];
  // D-day 와 「몇 시간 전 수집」은 응답을 받은 순간을 기준으로 센다.
  const now = auditions.dataUpdatedAt;
  const today = kstDayKey(now);
  const ago = collectedAgo(auditions.data?.collected_at, now);
  const visible = filterAuditions(items, filters, today, starred);
  const sources = [...new Set(items.map(({ source_name }) => source_name))];
  const filtered =
    filters.query.trim() !== "" || filters.group !== "all" || TOGGLES.some(([key]) => filters[key]);

  return (
    <SiteLayout>
      <main className="h-full">
        <div className="mx-auto w-full max-w-[760px] px-4 py-8 sm:px-5 sm:py-10">
          <h1 className="text-[26px] font-black tracking-[-0.03em] text-[#191f28]">오디션 공고</h1>
          <p className="mt-2 text-sm font-semibold leading-6 text-[#4e5968]">
            여러 곳에 흩어진 배우 오디션 공고를 하루 두 번 모아, 마감이 가까운 순으로 보여 줘요.
          </p>

          <p className="mt-4 rounded-2xl bg-[#fff4e6] px-4 py-3 text-[13px] font-bold leading-5 text-[#b45309]">
            ⓘ 공고 내용과 지원은 반드시 원문에서 확인하세요. 카드를 누르면 원문이 새 탭으로 열려요.
          </p>

          {auditions.isPending && <Status>공고를 불러오고 있어요.</Status>}

          {auditions.isLoadingError && (
            <div className="mt-8 flex flex-wrap items-center gap-3">
              <p className="text-sm font-semibold text-[#e5484d]">{errorMessage(auditions.error, "오디션 공고를 불러오지 못했어요.")}</p>
              <button
                type="button"
                onClick={() => void auditions.refetch()}
                className="rounded-xl border border-[#e5e8eb] bg-white px-4 py-2 text-[13px] font-black text-[#4e5968]"
              >
                다시 시도
              </button>
            </div>
          )}

          {auditions.data && items.length === 0 && (
            <Status>
              지금 지원할 수 있는 공고가 없어요.
              <br />
              하루 두 번 새로 모아요.
            </Status>
          )}

          {items.length > 0 && (
            <>
              <p className="mt-6 text-[12px] font-bold text-[#8b95a1]">
                지원 가능 {items.length}건{ago ? ` · ${ago} 수집` : ""}
              </p>

              <input
                type="search"
                value={filters.query}
                onChange={(event) => setFilters({ ...filters, query: event.target.value })}
                placeholder="제목·출연료·출처 검색"
                aria-label="공고 검색"
                className="mt-2 w-full rounded-xl border border-[#e5e8eb] bg-white px-4 py-2.5 text-[14px] font-semibold text-[#191f28] outline-none placeholder:text-[#b0b8c1] focus:border-[#3182f6]"
              />

              <div className="mt-3 flex flex-wrap gap-1.5" aria-label="분야">
                {groupCounts(items).map(({ key, count }) => (
                  <Chip
                    key={key}
                    on={filters.group === key}
                    colors={[
                      "bg-[#191f28] text-white",
                      "bg-white text-[#4e5968] ring-1 ring-[#e5e8eb]",
                    ]}
                    onClick={() => setFilters({ ...filters, group: key })}
                  >
                    {GROUP_LABEL[key]} <span className="opacity-70">{count}</span>
                  </Chip>
                ))}
              </div>

              <div className="mt-2 flex flex-wrap gap-1.5">
                {TOGGLES.map(([key, label]) => (
                  <Chip
                    key={key}
                    on={filters[key]}
                    onClick={() => setFilters({ ...filters, [key]: !filters[key] })}
                  >
                    {label}
                  </Chip>
                ))}
              </div>

              <div className="mt-4 flex items-center justify-between">
                <p className="text-[12px] font-bold text-[#8b95a1]">{visible.length}건</p>
                {filtered && (
                  <button
                    type="button"
                    onClick={() => setFilters(EMPTY_AUDITION_FILTERS)}
                    className="text-[12px] font-black text-[#3182f6] hover:underline"
                  >
                    필터 초기화
                  </button>
                )}
              </div>

              {auditionSections(visible, today).map(({ bucket, data }) => (
                <section key={bucket} className="mt-4">
                  <h2 className="text-[13px] font-black text-[#4e5968]">
                    {BUCKET_LABEL[bucket]} · {data.length}
                  </h2>
                  <div className="mt-2 space-y-2">
                    {data.map((posting) => (
                      <PostingCard
                        key={posting.id}
                        posting={posting}
                        today={today}
                        starred={starred.has(posting.id)}
                        seen={seen.has(posting.id)}
                        star={star}
                        see={see}
                      />
                    ))}
                  </div>
                </section>
              ))}

              {visible.length === 0 && (
                <Status>
                  {filters.starred ? (
                    <>
                      찜한 공고가 없어요.
                      <br />
                      카드 오른쪽 별을 눌러 모아 두세요.
                    </>
                  ) : (
                    "조건에 맞는 공고가 없어요."
                  )}
                </Status>
              )}
            </>
          )}

          <p className="mt-10 text-[12px] font-semibold leading-5 text-[#8b95a1]">
            이 화면은 공고 목록의 사실 정보(제목·분야·출연료 문구·접수 기간)만 보여 줘요. 공고
            내용과 지원은 원문 기준이에요.
            {sources.length > 0 && (
              <>
                <br />
                출처: {sources.join(" · ")}
              </>
            )}
          </p>
        </div>
      </main>
    </SiteLayout>
  );
}

const DDAY_TONE: Record<DdayTone, string> = {
  urgent: "bg-[#fff0f0] text-[#e5484d]",
  soon: "bg-[#fff4e6] text-[#b45309]",
  calm: "bg-[#e8f3ff] text-[#3182f6]",
  none: "bg-[#f2f4f6] text-[#8b95a1]",
};

/**
 * 공고 카드. 카드 전체가 원문 링크이고, 별(찜)만 링크 밖의 버튼이다 — 링크 안에 버튼을 넣으면
 * 별을 눌러도 원문이 열린다.
 */
function PostingCard({
  posting,
  today,
  starred,
  seen,
  star,
  see,
}: {
  posting: AuditionPosting;
  today: string;
  starred: boolean;
  seen: boolean;
  star: (id: string, on: boolean) => void;
  see: (id: string, on: boolean) => void;
}) {
  const { id, title } = posting;
  const dday = ddayLabel(posting, today);
  const pay = payText(posting);
  const posted = shortDate(posting.posted_on);
  return (
    <article className="flex items-stretch rounded-2xl border border-[#e5e8eb] bg-white hover:border-[#3182f6]">
      <a
        href={posting.source_url}
        target="_blank"
        rel="noopener noreferrer"
        onClick={() => see(id, true)}
        aria-label={`${title} 원문 열기`}
        className="flex min-w-0 flex-1 items-start gap-3 py-3 pl-3 sm:pl-4"
      >
        <div
          className={`flex w-[64px] shrink-0 flex-col items-center justify-center rounded-xl px-1 py-2 text-center ${DDAY_TONE[dday.tone]}`}
        >
          <span className="text-[15px] font-black leading-tight">{dday.main}</span>
          <span className="mt-0.5 text-[10px] font-bold leading-tight opacity-80">{dday.sub}</span>
        </div>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-1">
            {isNewPosting(posting, today) && (
              <Badge size="xs" tone="strong">
                NEW
              </Badge>
            )}
            <Badge>{CATEGORY_LABEL[posting.category] ?? "기타"}</Badge>
            <span className="text-[11px] font-bold text-[#8b95a1]">{posting.source_name}</span>
            {seen && <span className="text-[11px] font-bold text-[#b0b8c1]">· 봤음</span>}
          </div>
          <p
            className={`mt-1 line-clamp-2 break-words text-[15px] font-black leading-snug ${
              seen ? "text-[#8b95a1]" : "text-[#191f28]"
            }`}
          >
            {title}
          </p>
          <p className="mt-1 break-words text-[12px] font-semibold text-[#8b95a1]">
            {[pay && `출연료 ${pay}`, posted && `${posted} 등록`].filter(Boolean).join(" · ")}
          </p>
        </div>
      </a>
      <button
        type="button"
        onClick={() => star(id, !starred)}
        aria-pressed={starred}
        aria-label={starred ? "찜 해제" : "찜하기"}
        className={`shrink-0 px-3 text-[20px] leading-none sm:px-4 ${
          starred ? "text-[#f59e0b]" : "text-[#d1d6db] hover:text-[#8b95a1]"
        }`}
      >
        {starred ? "★" : "☆"}
      </button>
    </article>
  );
}

function Status({ children }: { children: React.ReactNode }) {
  return (
    <p className="mt-8 py-6 text-center text-sm font-semibold leading-6 text-[#8b95a1]">
      {children}
    </p>
  );
}
