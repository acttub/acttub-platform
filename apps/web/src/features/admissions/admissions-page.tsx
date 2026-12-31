"use client";

import Link from "next/link";
import { useMemo, useState } from "react";

import {
  activeFilterCount,
  availableFacets,
  cardBadge,
  filterGroups,
  groupByUniversity,
  DISCIPLINE_LABEL,
  EMPTY_FILTERS,
  PRACTICAL_LABEL,
  TYPE_LABEL,
  latestAdmissionYear,
  upcomingNotices,
  type AdmissionFilters,
  type AdmissionGroup,
  type AdmissionsResponse,
} from "@acttub/shared/admissions";
import { kstDayKey } from "@acttub/shared/kst";

import { SiteLayout } from "@/features/site/site-chrome";
import { Badge, Chip } from "@/features/site/badge";
import { summaryLine } from "@/lib/api/v2/admissions";
import { useBrowserValue } from "@/lib/react/use-browser-value";

import { resultYears, yearResultRows } from "./by-year";
import { PracticeCallout } from "./practice-callout";

type Axis = keyof ReturnType<typeof availableFacets>;

/** 필터 줄. 고를 값은 자료에 실제로 있는 것만 낸다(availableFacets). */
const AXES: { axis: Axis; label: string; names?: Record<string, string> }[] = [
  { axis: "regions", label: "지역" },
  { axis: "tracks", label: "전형" },
  { axis: "disciplines", label: "계열", names: DISCIPLINE_LABEL },
  { axis: "practicals", label: "실기 종목", names: PRACTICAL_LABEL },
  { axis: "types", label: "학교", names: TYPE_LABEL },
];

const LINE = "truncate text-[12px] font-semibold text-[#8b95a1]";
const EMPTY = "py-10 text-center text-sm font-semibold text-[#8b95a1]";
const filterButton = (on: string | false) =>
  `rounded-xl px-4 py-2.5 text-[13px] font-black ${on || "border border-[#e5e8eb] bg-white text-[#4e5968]"}`;

export function AdmissionsPage({ payload }: { payload: AdmissionsResponse }) {
  // 한국 시간의 오늘. 페이지를 빌드할 때 미리 만들므로 HTML과 첫 렌더에서는 모른다(null).
  const today = useBrowserValue(kstDayKey);
  const [filters, setFilters] = useState(EMPTY_FILTERS);
  const [filterOpen, setFilterOpen] = useState(false);
  /** "notices" = 올해 모집 목록, 숫자 = 그 학년도 입시결과 */
  const [view, setView] = useState<"notices" | number>("notices");

  const latest = useMemo(() => latestAdmissionYear(payload.notices), [payload]);
  const facets = useMemo(() => availableFacets(payload), [payload]);
  // 결과는 지난 학년도 것만 탭으로 세운다. 올해 결과는 아직 있을 수 없다.
  const pastYears = useMemo(
    () => resultYears(payload.notices).filter((year) => latest === null || year < latest),
    [payload, latest],
  );
  const groups = useMemo(() => groupByUniversity(payload, today), [payload, today]);
  const visible = useMemo(() => filterGroups(groups, filters, today), [groups, filters, today]);
  const upcoming = today ? upcomingNotices(groups, today, 3) : [];
  const activeCount = activeFilterCount(filters);

  const change = (part: Partial<AdmissionFilters>) => setFilters((was) => ({ ...was, ...part }));
  /** 필터 축 하나를 켜고 끈다. 같은 축 안에서는 여러 개를 고를 수 있다(OR). */
  const toggle = (axis: Axis, value: string) =>
    setFilters((was) => ({
      ...was,
      [axis]: was[axis].includes(value)
        ? was[axis].filter((v) => v !== value)
        : [...was[axis], value],
    }));

  return (
    <SiteLayout>
      <main className="h-full">
        <div className="mx-auto w-full max-w-[760px] px-5 py-10">
          <h1 className="text-[26px] font-black tracking-[-0.03em] text-[#191f28]">
            연기 입시 정보
          </h1>
          <p className="mt-2 text-sm font-semibold leading-6 text-[#4e5968]">
            연기·뮤지컬 실기 전형만 모았어요. 각 대학 모집요강 원문을 사람이 직접 읽고 채우고
            있어요.
          </p>

          {/* 목록만으로는 대학 이름이 늘어선 얇은 페이지라 검색엔진이 색인을 거절했다
            (2026-09-24). 이 페이지를 어떻게 읽는지와 입시 구조를 서버 HTML에 싣는다. */}
          <section className="mt-6 space-y-2 text-sm font-semibold leading-6 text-[#4e5968]">
            <h2 className="text-[15px] font-black text-[#191f28]">
              연극영화과 입시, 이 페이지는 이렇게 보면 돼요
            </h2>
            <p>
              연극영화과·연기 전공 실기 전형은 학교마다 조합이 달라요. 자유연기만 보는 곳,
              지정연기와 특기를 같이 보는 곳, 면접이나 즉흥연기를 더하는 곳이 있어요. 수시와
              정시에서 실기 비중이 다른 학교도 많아요.
            </p>
            <p>
              아래 목록은 학년도별로 나눠 두었어요. 첫 탭은 {latest ?? "올해"}학년도 모집으로,
              대학마다 전형(수시·정시), 실기 종목, 원서 접수 시기를 한 줄로 요약했어요. 그 옆
              탭에서는 지난 학년도 입시결과(경쟁률·학생부 교과 성적)를 대학 입학처 원문 기준으로
              경쟁률 높은 순으로 볼 수 있어요.
            </p>
            <p>
              대학을 누르면 학과별 실기 과제와 단계별 일정, 학년도별 입시결과, 먼저 응시한 사람들의
              후기를 응시한 해별로 볼 수 있어요. 올해 요강이 아직 나오지 않은 전형은 지난 학년도
              요강을 옮기고 그 사실을 따로 표시했어요.
            </p>
            <p>
              모집요강은 해마다 바뀌어요. 여기 정리한 내용은 원문을 사람이 직접 읽고 채운 것이지만,
              원서를 쓰기 전에는 반드시 각 대학 입학처의 그해 공고로 한 번 더 확인하세요.
            </p>
            <p>
              입시를 언제부터 어떻게 준비할지는{" "}
              <Link
                href="/blog/acting-exam-prep-timeline"
                className="underline underline-offset-4 hover:text-[#191f28]"
              >
                연극영화과 입시 준비 순서
              </Link>
              에, 자유연기 작품을 고르는 기준은{" "}
              <Link
                href="/blog/choosing-free-acting-piece"
                className="underline underline-offset-4 hover:text-[#191f28]"
              >
                자유연기 작품 고르는 법
              </Link>
              에 정리해 두었어요.
            </p>
          </section>

          <p className="mt-4 rounded-2xl bg-[#fff4e6] px-4 py-3 text-[13px] font-bold leading-5 text-[#b45309]">
            ⓘ {payload.disclaimer}
          </p>

          {upcoming.length > 0 && (
            <section className="mt-6">
              <h2 className="text-[13px] font-black text-[#8b95a1]">다가오는 마감</h2>
              <div className="mt-2 flex gap-2 overflow-x-auto pb-1">
                {upcoming.map(({ university, notice, remaining }) => (
                  <div
                    key={notice.id}
                    className="min-w-[168px] flex-1 rounded-2xl bg-[#191f28] px-4 py-3 text-white"
                  >
                    <p className="text-[11px] font-bold text-[#b0b8c1]">{remaining.label}</p>
                    <p className="mt-0.5 text-[22px] font-black leading-none">
                      D-{remaining.days === 0 ? "DAY" : remaining.days}
                    </p>
                    <p className="mt-2 truncate text-[12px] font-black">{university.name}</p>
                    <p className="truncate text-[11px] font-semibold text-[#b0b8c1]">
                      {notice.department ?? ""}
                    </p>
                  </div>
                ))}
              </div>
            </section>
          )}

          <PracticeCallout
            eyebrow="정시 실기 준비"
            title="지정연기·자유연기, 앱에서 혼자 연습해요"
            body="대본을 넣으면 상대역 목소리와 리딩하고, 연기 영상을 올리면 AI 코치가 봐 줘요. 무료로 시작해요."
            action="앱에서 연습하기"
            surface="admissions_list"
          />

          <div className="mt-6 flex flex-wrap items-center gap-2">
            <input
              value={filters.query}
              onChange={(event) => change({ query: event.target.value })}
              placeholder="대학·학과·지역 검색"
              className="min-w-[200px] flex-1 rounded-xl border border-[#e5e8eb] bg-white px-4 py-2.5 text-[14px] font-semibold text-[#191f28] outline-none placeholder:text-[#b0b8c1] focus:border-[#3182f6]"
            />
            <button
              type="button"
              onClick={() => change({ openOnly: !filters.openOnly })}
              className={filterButton(filters.openOnly && "bg-[#3182f6] text-white")}
            >
              접수 가능만
            </button>
            <button
              type="button"
              onClick={() => setFilterOpen(!filterOpen)}
              className={filterButton(activeCount > 0 && "bg-[#191f28] text-white")}
            >
              필터{activeCount > 0 ? ` ${activeCount}` : ""}
            </button>
          </div>

          {filterOpen && (
            <div className="mt-2 space-y-3 rounded-2xl border border-[#e5e8eb] bg-white p-4">
              {/* 고를 값이 없는 줄은 감춘다. 라벨만 남은 빈 줄은 고장으로 읽힌다. 「학교」 줄은 수능 최저 칩이 늘 있다. */}
              {AXES.filter(({ axis }) => axis === "types" || facets[axis].length > 0).map(
                ({ axis, label, names }) => (
                  <div key={axis} className="flex flex-wrap items-center gap-x-2 gap-y-1.5">
                    <span className="w-[64px] shrink-0 text-[12px] font-black text-[#8b95a1]">
                      {label}
                    </span>
                    {facets[axis].map((value) => (
                      <Chip
                        key={value}
                        on={filters[axis].includes(value)}
                        onClick={() => toggle(axis, value)}
                      >
                        {names?.[value] ?? value}
                      </Chip>
                    ))}
                    {axis === "types" && (
                      <Chip
                        on={filters.noCsatOnly}
                        onClick={() => change({ noCsatOnly: !filters.noCsatOnly })}
                      >
                        수능 최저 없음
                      </Chip>
                    )}
                  </div>
                ),
              )}
              {activeCount > 0 && (
                <button
                  type="button"
                  onClick={() => change({ ...EMPTY_FILTERS, query: filters.query })}
                  className="text-[12px] font-black text-[#3182f6] hover:underline"
                >
                  필터 초기화
                </button>
              )}
            </div>
          )}

          <div
            role="tablist"
            aria-label="학년도"
            className="mt-4 flex gap-1 overflow-x-auto rounded-xl bg-[#f2f4f6] p-1"
          >
            {(["notices", ...pastYears] as const).map((tab) => (
              <button
                key={tab}
                type="button"
                role="tab"
                aria-selected={view === tab}
                onClick={() => setView(tab)}
                className={`shrink-0 flex-1 whitespace-nowrap rounded-lg px-3 py-2 text-[13px] font-black ${
                  view === tab ? "bg-white text-[#191f28] shadow-sm" : "text-[#8b95a1]"
                }`}
              >
                {tab !== "notices" ? (
                  <>{tab}학년도 결과</>
                ) : latest ? (
                  `${latest}학년도 모집`
                ) : (
                  "모집"
                )}
              </button>
            ))}
          </div>

          {view === "notices" ? (
            <>
              <p className="mt-3 text-[12px] font-bold text-[#8b95a1]">대학 {visible.length}곳</p>
              <div className="mt-2 space-y-3">
                {visible.map((group) => (
                  <UniversityCard
                    key={group.university.id}
                    {...group}
                    today={today}
                    latest={latest}
                  />
                ))}
                {visible.length === 0 && <p className={EMPTY}>조건에 맞는 대학이 없어요.</p>}
              </div>
            </>
          ) : (
            <YearResults year={view} groups={visible} />
          )}

          <p className="mt-8 text-[12px] font-semibold leading-5 text-[#8b95a1]">
            {payload.updated_at} 기준 · 확인한 곳부터 차례로 채우고 있어요
            <br />
            입시결과에 적힌 학생부 숫자는 최종등록자의 교과 성적이에요. 실기 성적은 대부분의 대학이
            공개하지 않지만, 공개한 곳은 함께 적어 뒀어요.
          </p>
        </div>
      </main>
    </SiteLayout>
  );
}

/**
 * 목록 카드. 대학이 쉰 곳이라 여기서 펼치지 않고 상세 페이지로 보낸다 —
 * 아코디언 두 겹으로는 훑을 수도, 링크를 공유할 수도 없었다.
 */
function UniversityCard({
  university,
  notices,
  today,
  latest,
}: AdmissionGroup & { today: string | null; latest: number | null }) {
  const badge = cardBadge(notices, today);
  const summary = summaryLine(notices);
  // 같은 학과가 수시·정시로 두 번 잡히면 한 줄에 같은 이름이 두 번 뜬다.
  const departments = [...new Set(notices.map(({ department }) => department ?? "학과 미확인"))];
  // 올해 요강이 없어 지난 학년도 요강을 옮겨 둔 전형. 카드에서도 밝혀 둔다.
  const standIns = new Set(
    notices
      .filter(({ admission_year }) => latest && admission_year && admission_year < latest)
      .map(({ track, admission_year }) => `${track ?? "일부 전형"} ${admission_year}학년도 기준`),
  );

  return (
    <Link
      href={`/admissions/${university.id}`}
      className="flex items-center gap-3 rounded-2xl border border-[#e5e8eb] bg-white px-5 py-4 hover:border-[#3182f6]"
    >
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="truncate text-[17px] font-black text-[#191f28]">{university.name}</h2>
          {university.campus && <Badge className="shrink-0">{university.campus}</Badge>}
          {university.region && (
            <span className="shrink-0 text-[12px] font-bold text-[#8b95a1]">
              {university.region}
            </span>
          )}
        </div>
        <p className={`mt-1 ${LINE}`}>
          {departments.join(" · ") || "전형 정보 확인 중"}
          {university.resources.length > 0 && ` · 영상 ${university.resources.length}`}
        </p>
        {summary && <p className={`mt-0.5 ${LINE}`}>{summary}</p>}
        {standIns.size > 0 && (
          <p className="mt-0.5 truncate text-[11px] font-black text-[#b45309]">
            {[...standIns].join(" · ")}
          </p>
        )}
      </div>
      {badge && (
        <Badge size="md" tone={badge.tone === "muted" ? "faint" : "dark"} className="shrink-0">
          {badge.label}
        </Badge>
      )}
      <span className="shrink-0 text-[12px] font-black text-[#b0b8c1]">›</span>
    </Link>
  );
}

/**
 * 한 학년도의 입시결과를 경쟁률 높은 순으로. 위 필터(지역·전형·계열…)가 그대로 걸린다.
 * 숫자는 전부 대학 입학처 원문에서 옮긴 것이고, 상세 페이지에 근거를 남겨 둔다.
 */
function YearResults({ year, groups }: { year: number; groups: AdmissionGroup[] }) {
  const rows = useMemo(() => yearResultRows(groups, year), [groups, year]);
  return (
    <section className="mt-3">
      <p className="text-[12px] font-bold leading-5 text-[#8b95a1]">
        {year}학년도 전형 {rows.length}개 · 학생부 숫자는 최종등록자 교과 성적이에요. 대학을 누르면
        원문 근거를 볼 수 있어요.
      </p>
      <div className="mt-2 space-y-2">
        {rows.map(({ university, notice, result }) => {
          const facts = [
            result.quota != null && `모집 ${result.quota}`,
            result.applicants != null && `지원 ${result.applicants.toLocaleString("ko-KR")}`,
            result.transcript_avg && `학생부 평균 ${result.transcript_avg}`,
            result.transcript_cut70 && `70%컷 ${result.transcript_cut70}`,
          ].filter(Boolean);
          return (
            <Link
              key={`${notice.id}-${notice.results.indexOf(result)}`}
              href={`/admissions/${university.id}`}
              className="flex items-center gap-3 rounded-2xl border border-[#e5e8eb] bg-white px-4 py-3 hover:border-[#3182f6]"
            >
              <div className="min-w-0 flex-1">
                <p className="truncate text-[14px] font-black text-[#191f28]">{university.name}</p>
                <p className={LINE}>
                  {[notice.department, notice.track, result.segment].filter(Boolean).join(" · ")}
                </p>
                {facts.length > 0 && (
                  <p className="mt-0.5 truncate text-[11px] font-bold text-[#4e5968]">
                    {facts.join(" · ")}
                  </p>
                )}
              </div>
              <span className="shrink-0 text-[16px] font-black text-[#191f28]">
                {result.competition_rate ?? "—"}
              </span>
            </Link>
          );
        })}
        {rows.length === 0 && <p className={EMPTY}>조건에 맞는 {year}학년도 입시결과가 없어요.</p>}
      </div>
    </section>
  );
}
