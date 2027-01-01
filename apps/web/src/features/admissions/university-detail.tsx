"use client";

import Link from "next/link";

import {
  countdown,
  formatSeconds,
  periodText,
  weightBars,
  DISCIPLINE_LABEL,
  PRACTICAL_LABEL,
  SOURCE_LABEL,
  type AdmissionNotice,
  type AdmissionResource,
  type AdmissionTip,
  type AdmissionUniversity,
  type AdmissionsResponse,
} from "@acttub/shared/admissions";
import { kstDayKey } from "@acttub/shared/kst";

import { ADMISSIONS_GUIDE_LINKS } from "@/features/keyword-pages/guide-links";
import { SiteLayout } from "@/features/site/site-chrome";
import { Badge, type BadgeTone } from "@/features/site/badge";
import { useBrowserValue } from "@/lib/react/use-browser-value";

import {
  noticeStage,
  practiceCalloutTitle,
  resultHistory,
  splitByYear,
  tipsByYear,
  universityDigest,
  type AdmissionResultRow,
} from "./by-year";
import { PracticeCallout } from "./practice-callout";

const TITLE = "text-[17px] font-black tracking-[-0.02em] text-[#191f28]";
const LABEL = "text-[12px] font-black text-[#191f28]";
const LINE = "text-[13px] font-semibold leading-5 text-[#4e5968]";
const NOTE = "text-[12px] font-semibold leading-5 text-[#8b95a1]";
const SMALL_NOTE = "text-[11px] font-semibold leading-4 text-[#8b95a1]";

/** 전형 카드 머리의 배지. */
const Tag = (props: React.ComponentProps<typeof Badge>) => <Badge size="md" {...props} />;

/** 출처 배지의 색. 학원 글과 대학 공식 자료가 한눈에 갈려야 한다. */
const SOURCE_TONE: Record<string, BadgeTone> = { official: "blue", academy: "red" };

export function UniversityDetailPage({
  payload,
  latestYear,
}: {
  /** 이 대학 하나와 그 공고만 든 자료. */
  payload: AdmissionsResponse;
  /** 전체 데이터 기준 최신 학년도. 이 대학만 보면 올해 요강이 없는지 알 수 없다. */
  latestYear: number | null;
}) {
  // 한국 시간의 오늘. 페이지를 빌드할 때 미리 만들므로 HTML과 첫 렌더에서는 모른다(null).
  const today = useBrowserValue(kstDayKey);
  const { notices, universities } = payload;
  const [university] = universities;

  return (
    <SiteLayout stickyBottomSpace>
      <main className="h-full">
        <div className="mx-auto w-full max-w-[760px] px-5 py-10">
          <Link
            href="/admissions"
            className="text-[13px] font-black text-[#8b95a1] hover:text-[#4e5968]"
          >
            ← 입시 정보
          </Link>

          <Header university={university} />

          <p className="mt-4 rounded-2xl bg-[#fff4e6] px-4 py-3 text-[13px] font-bold leading-5 text-[#b45309]">
            ⓘ {payload.disclaimer}
          </p>

          <Digest lines={universityDigest(notices, university.tips, latestYear)} />

          <PracticeCallout
            sticky
            eyebrow={`${university.name} 실기 대비`}
            title={practiceCalloutTitle(notices, latestYear)}
            body="연습할 대본을 넣고 상대역 목소리와 맞춰 보세요. 연기 영상은 AI 코치가 장면별로 봐 줘요."
            action="앱에서 실기 연습하기"
            surface="admissions_detail"
          />

          {notices.length === 0 && (
            <p className="mt-8 rounded-2xl bg-[#f8fbff] px-5 py-6 text-[14px] font-semibold leading-6 text-[#4e5968]">
              {university.note ??
                "아직 전형 정보를 확인하지 못했어요. 입학처 원문에서 확인해 주세요."}
            </p>
          )}
          {splitByYear(notices, latestYear).map(({ year, standIn, notices }) => (
            <section key={year ?? "unknown"} className="mt-8">
              <h2 className={TITLE}>{year ? `${year}학년도 모집요강` : "학년도 미확인 공고"}</h2>
              {/* 지난 학년도 것을 대신 보여줄 때는 그 사실을 묶음 머리에 적는다 —
                  날짜·과제가 그대로 올해 것인 줄 알면 안 된다. */}
              {standIn && (
                <p className="mt-1.5 rounded-xl bg-[#f2f4f6] px-4 py-2.5 text-[12px] font-bold leading-5 text-[#4e5968]">
                  {latestYear}학년도 요강이 아직 나오지 않아 {year}학년도 요강을 옮겨 뒀어요. 일정과
                  실기 과제는 올해 바뀔 수 있으니 참고로만 봐 주세요.
                </p>
              )}
              <div className="mt-3 space-y-4">
                {/* 지난 학년도 공고의 날짜로 D-day나 진행 상태를 그리면 거짓말이 된다. */}
                {notices.map((notice) => (
                  <NoticeCard
                    key={notice.id}
                    notice={notice}
                    today={standIn ? null : today}
                    standIn={standIn}
                  />
                ))}
              </div>
            </section>
          ))}

          <ResultHistory notices={notices} />
          {university.tips.length > 0 && <TipList tips={university.tips} />}
          {university.resources.length > 0 && <ResourceList resources={university.resources} />}
          <GuideLinks />

          <p className={`mt-8 ${NOTE}`}>
            {payload.updated_at} 기준 · 각 대학 모집요강 원문을 사람이 직접 읽고 채우고 있어요
            <br />
            입시결과에 적힌 학생부 숫자는 최종등록자의 교과 성적이에요. 실기 성적은 대부분의 대학이
            공개하지 않지만, 공개한 곳은 함께 적어 뒀어요.
          </p>
        </div>
      </main>
    </SiteLayout>
  );
}

/** 새 창으로 여는 원문 링크. 주소가 없으면 그리지 않는다. */
function SourceLink({
  href,
  className,
  children,
}: {
  href?: string | null;
  className: string;
  children: string;
}) {
  if (!href) return null;
  return (
    <a
      href={href}
      target="_blank"
      rel="noreferrer noopener"
      className={`font-black text-[#3182f6] hover:underline ${className}`}
    >
      {children}
    </a>
  );
}

function Header({ university }: { university: AdmissionUniversity }) {
  return (
    <header className="mt-4">
      <div className="flex flex-wrap items-center gap-2">
        <h1 className="text-[26px] font-black tracking-[-0.03em] text-[#191f28]">
          {university.name}
        </h1>
        {university.campus && <Badge size="lg">{university.campus}</Badge>}
        {university.type === "college" && <Badge size="lg">전문대</Badge>}
      </div>
      <div className="mt-2 flex flex-wrap items-center gap-3">
        {university.region && (
          <span className="text-[13px] font-bold text-[#8b95a1]">{university.region}</span>
        )}
        <SourceLink href={university.admission_url} className="text-[13px]">
          입학처 원문 ↗
        </SourceLink>
      </div>
    </header>
  );
}

type NoticeProps = { notice: AdmissionNotice; today: string | null; standIn: boolean };

function NoticeCard({ notice, today, standIn }: NoticeProps) {
  const remaining = today && countdown(notice, today);
  const stage = noticeStage(notice, today);
  const bars = weightBars(notice.weights);

  return (
    <section className="rounded-2xl border border-[#e5e8eb] bg-white p-5">
      <div className="flex flex-wrap items-center gap-2">
        {notice.track && <Tag tone="blue">{notice.track}</Tag>}
        {notice.discipline && <Tag>{DISCIPLINE_LABEL[notice.discipline] ?? notice.discipline}</Tag>}
        {standIn && <Tag tone="orange">{notice.admission_year}학년도 기준</Tag>}
        {remaining ? (
          <Tag tone="dark" className="ml-auto">
            {remaining.label} D-{remaining.days === 0 ? "DAY" : remaining.days}
          </Tag>
        ) : (
          stage && (
            <Tag tone={stage.tone === "live" ? "blue" : "off"} className="ml-auto">
              {stage.label}
            </Tag>
          )
        )}
      </div>

      <h3 className="mt-2 text-[19px] font-black tracking-[-0.02em] text-[#191f28]">
        {notice.department ?? "학과 미확인"}
      </h3>
      {notice.screening && (
        <p className="mt-1 text-[13px] font-bold text-[#4e5968]">{notice.screening}</p>
      )}

      <Schedule notice={notice} />
      {bars.length > 0 ? (
        <WeightBar bars={bars} note={notice.weights_note} />
      ) : (
        <Block label="전형요소 반영비율" value={notice.weights_note} />
      )}
      {notice.stages.length > 0 && <Stages notice={notice} />}
      {notice.practical_items.length > 0 && <PracticalItems notice={notice} />}

      <div className="mt-4 space-y-3">
        <Block label="실기 과제 원문" value={notice.practical_task} />
        <Block label="복장" value={notice.dress_code} />
        <Block label="준비물" value={notice.preparation} />
        <Block label="제출서류" value={notice.documents} />
        <Block label="수능 최저" value={notice.csat_minimum} />
        {notice.designated_works.length > 0 && (
          <div>
            <p className={LABEL}>지정 작품</p>
            <ul className="mt-1 space-y-0.5">
              {notice.designated_works.map((work) => (
                <li key={work} className={LINE}>
                  · {work}
                </li>
              ))}
            </ul>
          </div>
        )}
        {notice.essay_questions.length > 0 && (
          <div>
            <p className={LABEL}>제출 문항</p>
            <ol className="mt-1 space-y-1">
              {notice.essay_questions.map((question, index) => (
                <li key={question} className={LINE}>
                  {index + 1}. {question}
                </li>
              ))}
            </ol>
          </div>
        )}
      </div>

      {notice.note && <p className={`mt-4 ${NOTE}`}>{notice.note}</p>}
      <SourceLink href={notice.source_url} className="mt-4 block text-[12px]">
        원문 공고 보기 ↗
      </SourceLink>
    </section>
  );
}

/** 원서접수 → 실기 → 발표. 세로로 세워 순서가 눈에 들어오게 한다. */
function Schedule({ notice }: { notice: AdmissionNotice }) {
  const rows = [
    ["원서접수", periodText(notice.apply_start, notice.apply_end)],
    ["실기고사", periodText(notice.practical_date, notice.practical_date_end)],
    ["합격발표", notice.announce_date],
    ["모집인원", notice.quota],
    ["전형료", notice.fee],
  ].filter(([, value]) => value);
  if (rows.length === 0) return null;

  return (
    <dl className="mt-4 grid gap-x-4 gap-y-2 rounded-xl bg-[#f8fbff] p-4 text-[13px] font-semibold text-[#4e5968] sm:grid-cols-2">
      {rows.map(([label, value]) => (
        <div key={label} className="flex gap-3">
          <dt className="w-[60px] shrink-0 text-[#8b95a1]">{label}</dt>
          <dd className="min-w-0 flex-1 text-[#191f28]">{value}</dd>
        </div>
      ))}
    </dl>
  );
}

const BAR_COLOR = {
  practical: "bg-[#3182f6]",
  transcript: "bg-[#8b95a1]",
  csat: "bg-[#b0b8c1]",
  interview: "bg-[#00c7ae]",
  portfolio: "bg-[#f5a623]",
  other: "bg-[#e5e8eb]",
};

function WeightBar({ bars, note }: { bars: ReturnType<typeof weightBars>; note?: string | null }) {
  const total = bars.reduce((sum, { value }) => sum + value, 0);

  return (
    <div className="mt-4">
      <p className={LABEL}>전형요소 반영비율</p>
      <div className="mt-2 flex h-3 overflow-hidden rounded-full">
        {bars.map(({ key, value }) => (
          <div
            key={key}
            className={BAR_COLOR[key]}
            style={{ width: `${(value / total) * 100}%` }}
          />
        ))}
      </div>
      <div className="mt-2 flex flex-wrap gap-x-3 gap-y-1">
        {bars.map(({ key, label, value }) => (
          <span
            key={key}
            className="flex items-center gap-1.5 text-[12px] font-bold text-[#4e5968]"
          >
            <i className={`inline-block h-2 w-2 rounded-full ${BAR_COLOR[key]}`} />
            {label} {value}%
          </span>
        ))}
      </div>
      {note && <p className={`mt-1.5 ${NOTE}`}>{note}</p>}
    </div>
  );
}

/** 몇 배수를 뽑는지가 지원 판단을 가른다. 단계를 접지 않고 그대로 편다. */
function Stages({ notice }: { notice: AdmissionNotice }) {
  return (
    <div className="mt-4">
      <p className={LABEL}>단계별 전형</p>
      <ol className="mt-2 space-y-2">
        {[...notice.stages]
          .sort((a, b) => a.order - b.order)
          .map((stage) => (
            <li key={stage.order} className="rounded-xl border border-[#e5e8eb] px-4 py-3">
              <div className="flex flex-wrap items-center gap-2">
                <Badge tone="dark">{stage.order}단계</Badge>
                <span className="text-[14px] font-black text-[#191f28]">{stage.name}</span>
                {stage.multiple && <Badge tone="blue">{stage.multiple}</Badge>}
                {typeof stage.weight === "number" && (
                  <span className="ml-auto text-[12px] font-bold text-[#4e5968]">
                    {stage.weight === 0 ? "성적 미반영" : `반영 ${stage.weight}%`}
                  </span>
                )}
              </div>
              {(stage.date || stage.evaluates.length > 0) && (
                <p className="mt-1.5 text-[12px] font-semibold text-[#4e5968]">
                  {stage.date}
                  {stage.date && stage.evaluates.length > 0 && " · "}
                  {stage.evaluates
                    .map((category) => PRACTICAL_LABEL[category] ?? category)
                    .join(", ")}
                </p>
              )}
              {stage.note && <p className={`mt-1 ${NOTE}`}>{stage.note}</p>}
            </li>
          ))}
      </ol>
    </div>
  );
}

function PracticalItems({ notice }: { notice: AdmissionNotice }) {
  return (
    <div className="mt-4">
      <p className={LABEL}>실기 종목</p>
      <ul className="mt-2 space-y-1.5">
        {notice.practical_items.map((item, index) => (
          <li
            key={index}
            className="flex flex-wrap items-baseline gap-x-2 gap-y-1 rounded-xl bg-[#f8fbff] px-4 py-2.5"
          >
            <span className="text-[13px] font-black text-[#191f28]">
              {PRACTICAL_LABEL[item.category] ?? item.category}
            </span>
            {item.label && (
              <span className="text-[12px] font-semibold text-[#4e5968]">{item.label}</span>
            )}
            {item.required === false && (
              <Badge size="xs" tone="faint">
                선택
              </Badge>
            )}
            <span className="ml-auto flex flex-wrap gap-x-2 text-[12px] font-bold text-[#4e5968]">
              {item.count != null && <span>{item.count}편</span>}
              {item.time_limit_sec != null && <span>{formatSeconds(item.time_limit_sec)}</span>}
              {item.weight != null && <span>{item.weight}%</span>}
              {item.stage != null && <span className="text-[#8b95a1]">{item.stage}단계</span>}
            </span>
            {item.note && <p className={`w-full ${NOTE}`}>{item.note}</p>}
          </li>
        ))}
      </ul>
    </div>
  );
}

/** 맨 위 요약. 데이터 필드를 템플릿에 끼운 문장뿐이다(by-year의 universityDigest). */
function Digest({ lines }: { lines: string[] }) {
  if (lines.length === 0) return null;
  return (
    <section className="mt-6 rounded-2xl border border-[#e5e8eb] bg-white px-5 py-4">
      <h2 className="text-[15px] font-black text-[#191f28]">한눈에 보기</h2>
      <ul className="mt-2 space-y-1">
        {lines.map((line) => (
          <li key={line} className="text-[13px] font-semibold leading-6 text-[#4e5968]">
            · {line}
          </li>
        ))}
      </ul>
    </section>
  );
}

/**
 * 지난 입시결과를 전형별로 학년도를 쌓아 보여준다. 공고 카드마다 흩어 두면 해마다
 * 경쟁률이 어떻게 움직였는지 한눈에 안 들어온다.
 */
function ResultHistory({ notices }: { notices: AdmissionNotice[] }) {
  const history = resultHistory(notices);
  if (history.length === 0) return null;

  return (
    <section className="mt-10">
      <h2 className={TITLE}>지난 입시결과</h2>
      <p className={`mt-1 ${NOTE}`}>
        대학 입학처가 공개한 원문에서 옮겼어요. 학생부 숫자는 최종등록자의 교과 성적이고, 실기
        성적은 공개한 대학만 적었어요.
      </p>
      <div className="mt-3 space-y-3">
        {history.map(({ notice: { id, department, track, screening }, rows }) => (
          <div key={id} className="rounded-2xl border border-[#e5e8eb] bg-white p-4">
            <p className="text-[14px] font-black text-[#191f28]">{department ?? "학과 미확인"}</p>
            <p className="mt-0.5 text-[12px] font-bold text-[#8b95a1]">
              {/* 전형명이 "정시 ⓒ군 실기우수자"처럼 이미 수시·정시로 시작하면 겹쳐 쓰지 않는다. */}
              {[screening?.startsWith(track ?? "") ? null : track, screening]
                .filter(Boolean)
                .join(" · ")}
            </p>
            <div className="mt-3 divide-y divide-[#f2f4f6]">
              {rows.map((result) => (
                <ResultRow key={`${result.year}-${result.segment ?? ""}`} result={result} />
              ))}
            </div>
          </div>
        ))}
      </div>
    </section>
  );
}

function ResultRow({ result }: { result: AdmissionResultRow }) {
  const facts = [
    result.quota != null && `모집 ${result.quota}명`,
    result.applicants != null && `지원 ${result.applicants.toLocaleString("ko-KR")}명`,
    result.transcript_avg && `학생부 평균 ${result.transcript_avg}`,
    result.transcript_cut50 && `50%컷 ${result.transcript_cut50}`,
    result.transcript_cut70 && `70%컷 ${result.transcript_cut70}`,
    result.transcript_low && `최저 ${result.transcript_low}`,
    result.fill_rate && `충원율 ${result.fill_rate}`,
    result.waitlist_last != null &&
      (result.waitlist_last === 0 ? "추가합격 없음" : `예비 ${result.waitlist_last}번까지`),
    result.waitlist_count != null && `추가합격 ${result.waitlist_count}명`,
  ].filter(Boolean);
  const practical = [
    result.practical_avg && `실기 평균 ${result.practical_avg}`,
    result.practical_cut50 && `50%컷 ${result.practical_cut50}`,
    result.practical_cut70 && `70%컷 ${result.practical_cut70}`,
  ].filter(Boolean);
  const known = facts.length > 0 || practical.length > 0;

  return (
    <div className="py-2.5 first:pt-0 last:pb-0">
      <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
        <span className="w-[72px] shrink-0 text-[12px] font-black text-[#4e5968]">
          {result.year}학년도
        </span>
        <span className="text-[16px] font-black text-[#191f28]">
          {result.competition_rate ?? (known ? "경쟁률 미공개" : "공개 안 함")}
        </span>
        {result.segment && <Badge>{result.segment}</Badge>}
      </div>
      {facts.length > 0 && (
        <p className="mt-1 text-[12px] font-bold leading-5 text-[#4e5968]">{facts.join(" · ")}</p>
      )}
      {practical.length > 0 && (
        <p className="mt-1 inline-block rounded bg-[#e8f3ff] px-1.5 py-0.5 text-[12px] font-bold text-[#3182f6]">
          {practical.join(" · ")}
        </p>
      )}
      {(result.note || result.source_url) && (
        <details className="mt-1">
          <summary className="cursor-pointer text-[11px] font-black text-[#8b95a1]">
            근거 보기
          </summary>
          {result.note && <p className={`mt-1 ${SMALL_NOTE}`}>{result.note}</p>}
          <SourceLink href={result.source_url} className="mt-1 block text-[11px]">
            입학처 원문 ↗
          </SourceLink>
        </details>
      )}
    </div>
  );
}

/**
 * 다녀온 사람들이 남긴 실전 정보.
 *
 * 요강에 없는 것만 담는다 — 대기 시간, 고사장 가는 길, 실기실 환경처럼 겪어 봐야
 * 아는 것들이다. 후기 글을 옮긴 게 아니라 거기서 확인한 사실을 다시 쓴 것이고,
 * 원문 링크를 함께 줘서 판단은 읽는 사람이 하게 한다.
 */
function TipList({ tips }: { tips: AdmissionTip[] }) {
  return (
    <section className="mt-10">
      <h2 className={TITLE}>먼저 다녀온 사람들 이야기</h2>
      <p className={`mt-1 ${NOTE}`}>
        요강에 없는 것만 응시한 학년도별로 모았어요. 후기에서 확인한 사실을 저희 말로 다시 쓴 것이라
        원문과 표현이 다르고, 저희가 검증한 건 아니에요. 해마다 달라질 수 있어요.
      </p>

      <div className="mt-4 space-y-6">
        {tipsByYear(tips).map(({ year, label, groups }) => (
          <div key={year ?? "unknown"}>
            <h3 className="text-[14px] font-black text-[#191f28]">{label}</h3>
            <div className="mt-2 space-y-4">
              {groups.map((group) => (
                <div key={group.category}>
                  <p className="text-[12px] font-black text-[#4e5968]">{group.label}</p>
                  <ul className="mt-1.5 space-y-1.5">
                    {group.items.map((tip, index) => (
                      <Tip key={index} tip={tip} />
                    ))}
                  </ul>
                </div>
              ))}
            </div>
          </div>
        ))}
      </div>
    </section>
  );
}

function Tip({ tip }: { tip: AdmissionTip }) {
  return (
    <li className="rounded-xl bg-[#f8fbff] px-4 py-3">
      <p className="text-[13px] font-semibold leading-6 text-[#191f28]">{tip.text}</p>
      <div className="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1">
        {(tip.corroborations ?? 1) > 1 && (
          <Badge size="xs" tone="blue">
            후기 {tip.corroborations}건에서 확인
          </Badge>
        )}
        {/* 배지는 '누가 썼나'다. 학원 사이트에 올라온 수험생 글을
            학원 글로 찍으면 실제보다 신뢰도가 낮아 보인다.
            올라와 있는 곳은 host로 따로 밝힌다. */}
        <Badge size="xs" tone={SOURCE_TONE[tip.source_type] ?? "faint"}>
          {SOURCE_LABEL[tip.source_type] ?? tip.source_type}
        </Badge>
        {tip.host && <span className="text-[10px] font-bold text-[#b0b8c1]">{tip.host}</span>}
        <SourceLink href={tip.source_url} className="text-[11px]">
          출처 ↗
        </SourceLink>
      </div>
      {tip.note && <p className={`mt-1 ${SMALL_NOTE}`}>{tip.note}</p>}
    </li>
  );
}

function ResourceList({ resources }: { resources: AdmissionResource[] }) {
  return (
    <div className="mt-8 border-t border-[#f2f4f6] pt-6">
      <p className="text-[15px] font-black text-[#191f28]">참고 영상</p>
      <p className={`mt-1 ${NOTE}`}>
        합격했다고 밝힌 영상이 섞여 있어요. 본인 주장이라 저희가 확인한 건 아니고, 입시학원 홍보
        영상도 따로 표시해 뒀어요.
      </p>
      <ul className="mt-3 space-y-2.5">
        {resources.map(({ url, source_type, publisher, title, note }) => (
          <li key={url}>
            <a
              href={url}
              target="_blank"
              rel="noreferrer noopener"
              className="block rounded-xl bg-[#f8fbff] p-3 hover:bg-[#eef5ff]"
            >
              <div className="flex items-center gap-2">
                <Badge size="xs" tone={SOURCE_TONE[source_type]} className="shrink-0">
                  {SOURCE_LABEL[source_type] ?? source_type}
                </Badge>
                <span className="truncate text-[12px] font-bold text-[#8b95a1]">{publisher}</span>
              </div>
              <p className="mt-1.5 text-[13px] font-bold leading-5 text-[#191f28]">{title}</p>
              {note && <p className={`mt-1 ${NOTE}`}>{note}</p>}
            </a>
          </li>
        ))}
      </ul>
    </div>
  );
}

function GuideLinks() {
  return (
    <div className="mt-8 border-t border-[#f2f4f6] pt-6">
      <p className="text-[15px] font-black text-[#191f28]">실기 준비에 도움 되는 글</p>
      <ul className="mt-3 space-y-2">
        {ADMISSIONS_GUIDE_LINKS.map((link) => (
          <li key={link.href}>
            <Link
              href={link.href}
              prefetch={false}
              className="text-[14px] font-bold text-[#3182f6] underline underline-offset-4 hover:text-[#1b64da]"
            >
              {link.label}
            </Link>
          </li>
        ))}
      </ul>
    </div>
  );
}

function Block({ label, value }: { label: string; value?: string | null }) {
  if (!value) return null;
  return (
    <div>
      <p className={LABEL}>{label}</p>
      <p className="mt-1 text-[13px] font-semibold leading-6 text-[#4e5968]">{value}</p>
    </div>
  );
}
