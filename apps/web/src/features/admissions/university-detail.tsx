"use client";

import Link from "next/link";

import {
  countdown,
  getUniversityAdmissions,
  groupTips,
  weightBars,
  DISCIPLINE_LABEL,
  PRACTICAL_LABEL,
  SOURCE_LABEL,
  type AdmissionNotice,
  type AdmissionResource,
  type AdmissionTip,
  type AdmissionUniversity,
  type AdmissionsResponse,
} from "@/lib/api/v2/admissions";
import { useResource } from "@/lib/react/use-resource";
import { SiteLayout } from "@/features/site/site-chrome";

import { ADMISSIONS_GUIDE_LINKS } from "@/features/keyword-pages/guide-links";
import { answeredAdmissions } from "./answered";
import {
  noticeStage,
  practiceCalloutTitle,
  resultHistory,
  splitByYear,
  tipsByYear,
  universityDigest,
  type AdmissionResultRow,
  type YearSection,
} from "./by-year";
import { PracticeCallout, StickyPracticeButton } from "./practice-callout";
import { StatusLine } from "./status-line";

const PRACTICE_CALLOUT_ID = "practice-callout";
const PRACTICE_ACTION = "앱에서 실기 연습하기";

export function UniversityDetailPage({
  universityId,
  initial,
  latestYear,
}: {
  universityId: string;
  initial: AdmissionsResponse;
  /** 전체 데이터 기준 최신 학년도. 이 대학만 보면 올해 요강이 없는지 알 수 없다. */
  latestYear: number | null;
}) {
  // 키가 대학 id 라 다른 대학으로 가면 옛 답을 버리고 로딩으로 되돌아간다. 옛 코드는
  // 그러지 않았지만 갈린 것이 보이지는 않는다 — `[id]` 가 라우트 세그먼트이고
  // generateStaticParams 로 대학마다 페이지가 따로 서므로 이 컴포넌트가 다시 마운트된다.
  const admissions = useResource(
    universityId,
    (id, signal) => getUniversityAdmissions(id, { signal }),
    "입시 정보를 불러오지 못했어요.",
  );

  const { payload, today } = answeredAdmissions(admissions, initial);

  const university = payload.universities[0] ?? null;

  return (
    <SiteLayout stickyBottomSpace={university !== null}>
      <main className="h-full">
        <div className="mx-auto w-full max-w-[760px] px-5 py-10">
          <Link
            href="/admissions"
            className="text-[13px] font-black text-[#8b95a1] hover:text-[#4e5968]"
          >
            ← 입시 정보
          </Link>

          {/*
            서버가 준 말(`admissions.message`)을 일부러 쓰지 않는다 — 옛 코드가 오류를
            세워 두고도 렌더에서 버리고 이 문구만 그렸다. 목록 화면(admissions-page)은
            서버 말을 그리므로 둘이 갈려 있고, 어느 쪽으로 맞출지는 이 커밋의 일이 아니다.
          */}
          {admissions.state === "failed" && (
            <StatusLine tone="error">
              입시 정보를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.
            </StatusLine>
          )}

          {!university && (
            <StatusLine tone="muted">해당 대학을 찾을 수 없어요.</StatusLine>
          )}

          {university && (
            <>
              <Header university={university} />

              <p className="mt-4 rounded-2xl bg-[#fff4e6] px-4 py-3 text-[13px] font-bold leading-5 text-[#b45309]">
                ⓘ {payload.disclaimer}
              </p>

              <Digest
                lines={universityDigest(payload.notices, university.tips, latestYear)}
              />

              <PracticeCallout
                id={PRACTICE_CALLOUT_ID}
                eyebrow={`${university.name} 실기 대비`}
                title={practiceCalloutTitle(payload.notices, latestYear)}
                body="연습할 대본을 넣고 상대역 목소리와 맞춰 보세요. 연기 영상은 AI 코치가 장면별로 봐 줘요."
                action={PRACTICE_ACTION}
                surface="admissions_detail"
              />
              <StickyPracticeButton
                anchorId={PRACTICE_CALLOUT_ID}
                action={PRACTICE_ACTION}
                surface="admissions_detail"
              />

              {payload.notices.length === 0 ? (
                <p className="mt-8 rounded-2xl bg-[#f8fbff] px-5 py-6 text-[14px] font-semibold leading-6 text-[#4e5968]">
                  {university.note ??
                    "아직 전형 정보를 확인하지 못했어요. 입학처 원문에서 확인해 주세요."}
                </p>
              ) : (
                splitByYear(payload.notices, latestYear).map((section) => (
                  <YearNotices
                    key={section.year ?? "unknown"}
                    section={section}
                    latestYear={latestYear}
                    today={today}
                  />
                ))
              )}

              <ResultHistory notices={payload.notices} />

              {university.tips.length > 0 && <TipList tips={university.tips} />}

              {university.resources.length > 0 && (
                <ResourceList resources={university.resources} />
              )}

              <GuideLinks />

              <p className="mt-8 text-[12px] font-semibold leading-5 text-[#8b95a1]">
                {payload.updated_at} 기준 · 각 대학 모집요강 원문을 사람이 직접 읽고
                채우고 있어요
                <br />
                입시결과에 적힌 학생부 숫자는 최종등록자의 교과 성적이에요. 실기 성적은
                대부분의 대학이 공개하지 않지만, 공개한 곳은 함께 적어 뒀어요.
              </p>
            </>
          )}
        </div>
      </main>
    </SiteLayout>
  );
}

function Header({ university }: { university: AdmissionUniversity }) {
  return (
    <header className="mt-4">
      <div className="flex flex-wrap items-center gap-2">
        <h1 className="text-[26px] font-black tracking-[-0.03em] text-[#191f28]">
          {university.name}
        </h1>
        {university.campus && (
          <span className="rounded-full bg-[#f2f4f6] px-2.5 py-1 text-[12px] font-black text-[#4e5968]">
            {university.campus}
          </span>
        )}
        {university.type === "college" && (
          <span className="rounded-full bg-[#f2f4f6] px-2.5 py-1 text-[12px] font-black text-[#4e5968]">
            전문대
          </span>
        )}
      </div>
      <div className="mt-2 flex flex-wrap items-center gap-3">
        {university.region && (
          <span className="text-[13px] font-bold text-[#8b95a1]">
            {university.region}
          </span>
        )}
        <a
          href={university.admission_url}
          target="_blank"
          rel="noreferrer noopener"
          className="text-[13px] font-black text-[#3182f6] hover:underline"
        >
          입학처 원문 ↗
        </a>
      </div>
    </header>
  );
}

/**
 * 학년도 한 묶음. 최신 학년도 요강이 아직 없어 지난 학년도 것을 대신 보여줄 때는
 * 그 사실을 묶음 머리에 적는다 — 날짜·과제가 그대로 올해 것인 줄 알면 안 된다.
 */
function YearNotices({
  section,
  latestYear,
  today,
}: {
  section: YearSection;
  latestYear: number | null;
  today: string | null;
}) {
  return (
    <section className="mt-8">
      <h2 className="text-[17px] font-black tracking-[-0.02em] text-[#191f28]">
        {section.year ? `${section.year}학년도 모집요강` : "학년도 미확인 공고"}
      </h2>
      {section.standIn && (
        <p className="mt-1.5 rounded-xl bg-[#f2f4f6] px-4 py-2.5 text-[12px] font-bold leading-5 text-[#4e5968]">
          {latestYear}학년도 요강이 아직 나오지 않아 {section.year}학년도 요강을 옮겨 뒀어요.
          일정과 실기 과제는 올해 바뀔 수 있으니 참고로만 봐 주세요.
        </p>
      )}
      <div className="mt-3 space-y-4">
        {section.notices.map((notice) => (
          <NoticeCard
            key={notice.id}
            notice={notice}
            today={today}
            standIn={section.standIn}
          />
        ))}
      </div>
    </section>
  );
}

function NoticeCard({
  notice,
  today,
  standIn,
}: {
  notice: AdmissionNotice;
  today: string | null;
  standIn: boolean;
}) {
  // 지난 학년도 공고의 날짜로 D-day나 진행 상태를 그리면 거짓말이 된다.
  const remaining = !standIn && today ? countdown(notice, today) : null;
  const stage = standIn ? null : noticeStage(notice, today);
  const bars = weightBars(notice.weights);

  return (
    <section className="rounded-2xl border border-[#e5e8eb] bg-white p-5">
      <div className="flex flex-wrap items-center gap-2">
        {notice.track && (
          <span className="rounded-full bg-[#e8f3ff] px-2.5 py-1 text-[11px] font-black text-[#3182f6]">
            {notice.track}
          </span>
        )}
        {notice.discipline && (
          <span className="rounded-full bg-[#f2f4f6] px-2.5 py-1 text-[11px] font-black text-[#4e5968]">
            {DISCIPLINE_LABEL[notice.discipline] ?? notice.discipline}
          </span>
        )}
        {standIn && notice.admission_year && (
          <span className="rounded-full bg-[#fff4e6] px-2.5 py-1 text-[11px] font-black text-[#b45309]">
            {notice.admission_year}학년도 기준
          </span>
        )}
        {remaining ? (
          <span className="ml-auto rounded-full bg-[#191f28] px-2.5 py-1 text-[11px] font-black text-white">
            {remaining.label} D-{remaining.days === 0 ? "DAY" : remaining.days}
          </span>
        ) : (
          stage && (
            <span
              className={`ml-auto rounded-full px-2.5 py-1 text-[11px] font-black ${
                stage.tone === "live"
                  ? "bg-[#e8f3ff] text-[#3182f6]"
                  : "bg-[#e5e8eb] text-[#8b95a1]"
              }`}
            >
              {stage.label}
            </span>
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

      {bars.length > 0 && <WeightBar bars={bars} note={notice.weights_note} />}
      {bars.length === 0 && notice.weights_note && (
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
            <p className="text-[12px] font-black text-[#191f28]">지정 작품</p>
            <ul className="mt-1 space-y-0.5">
              {notice.designated_works.map((work) => (
                <li
                  key={work}
                  className="text-[13px] font-semibold leading-5 text-[#4e5968]"
                >
                  · {work}
                </li>
              ))}
            </ul>
          </div>
        )}

        {notice.essay_questions.length > 0 && (
          <div>
            <p className="text-[12px] font-black text-[#191f28]">제출 문항</p>
            <ol className="mt-1 space-y-1">
              {notice.essay_questions.map((question, index) => (
                <li
                  key={question}
                  className="text-[13px] font-semibold leading-5 text-[#4e5968]"
                >
                  {index + 1}. {question}
                </li>
              ))}
            </ol>
          </div>
        )}
      </div>

      {notice.note && (
        <p className="mt-4 text-[12px] font-semibold leading-5 text-[#8b95a1]">
          {notice.note}
        </p>
      )}

      {notice.source_url && (
        <a
          href={notice.source_url}
          target="_blank"
          rel="noreferrer noopener"
          className="mt-4 block text-[12px] font-black text-[#3182f6] hover:underline"
        >
          원문 공고 보기 ↗
        </a>
      )}
    </section>
  );
}

/** 원서접수 → 실기 → 발표. 세로로 세워 순서가 눈에 들어오게 한다. */
function Schedule({ notice }: { notice: AdmissionNotice }) {
  const steps = [
    { label: "원서접수", value: period(notice.apply_start, notice.apply_end) },
    {
      label: "실기고사",
      value: period(notice.practical_date, notice.practical_date_end),
    },
    { label: "합격발표", value: notice.announce_date ?? null },
  ].filter((step) => step.value);

  if (steps.length === 0 && !notice.quota && !notice.fee) return null;

  return (
    <dl className="mt-4 grid gap-x-4 gap-y-2 rounded-xl bg-[#f8fbff] p-4 text-[13px] font-semibold text-[#4e5968] sm:grid-cols-2">
      {steps.map((step) => (
        <div key={step.label} className="flex gap-3">
          <dt className="w-[60px] shrink-0 text-[#8b95a1]">{step.label}</dt>
          <dd className="min-w-0 flex-1 text-[#191f28]">{step.value}</dd>
        </div>
      ))}
      {notice.quota && (
        <div className="flex gap-3">
          <dt className="w-[60px] shrink-0 text-[#8b95a1]">모집인원</dt>
          <dd className="min-w-0 flex-1 text-[#191f28]">{notice.quota}</dd>
        </div>
      )}
      {notice.fee && (
        <div className="flex gap-3">
          <dt className="w-[60px] shrink-0 text-[#8b95a1]">전형료</dt>
          <dd className="min-w-0 flex-1 text-[#191f28]">{notice.fee}</dd>
        </div>
      )}
    </dl>
  );
}

const BAR_COLOR: Record<string, string> = {
  practical: "bg-[#3182f6]",
  transcript: "bg-[#8b95a1]",
  csat: "bg-[#b0b8c1]",
  interview: "bg-[#00c7ae]",
  portfolio: "bg-[#f5a623]",
  other: "bg-[#e5e8eb]",
};

function WeightBar({
  bars,
  note,
}: {
  bars: { key: string; label: string; value: number }[];
  note?: string | null;
}) {
  const total = bars.reduce((sum, bar) => sum + bar.value, 0);

  return (
    <div className="mt-4">
      <p className="text-[12px] font-black text-[#191f28]">전형요소 반영비율</p>
      <div className="mt-2 flex h-3 overflow-hidden rounded-full">
        {bars.map((bar) => (
          <div
            key={bar.key}
            className={BAR_COLOR[bar.key] ?? "bg-[#e5e8eb]"}
            style={{ width: `${(bar.value / total) * 100}%` }}
          />
        ))}
      </div>
      <div className="mt-2 flex flex-wrap gap-x-3 gap-y-1">
        {bars.map((bar) => (
          <span
            key={bar.key}
            className="flex items-center gap-1.5 text-[12px] font-bold text-[#4e5968]"
          >
            <i
              className={`inline-block h-2 w-2 rounded-full ${BAR_COLOR[bar.key] ?? "bg-[#e5e8eb]"}`}
            />
            {bar.label} {bar.value}%
          </span>
        ))}
      </div>
      {note && (
        <p className="mt-1.5 text-[12px] font-semibold leading-5 text-[#8b95a1]">
          {note}
        </p>
      )}
    </div>
  );
}

/** 몇 배수를 뽑는지가 지원 판단을 가른다. 단계를 접지 않고 그대로 편다. */
function Stages({ notice }: { notice: AdmissionNotice }) {
  const stages = [...notice.stages].sort((a, b) => a.order - b.order);

  return (
    <div className="mt-4">
      <p className="text-[12px] font-black text-[#191f28]">단계별 전형</p>
      <ol className="mt-2 space-y-2">
        {stages.map((stage) => (
          <li
            key={stage.order}
            className="rounded-xl border border-[#e5e8eb] px-4 py-3"
          >
            <div className="flex flex-wrap items-center gap-2">
              <span className="rounded-full bg-[#191f28] px-2 py-0.5 text-[11px] font-black text-white">
                {stage.order}단계
              </span>
              <span className="text-[14px] font-black text-[#191f28]">
                {stage.name}
              </span>
              {stage.multiple && (
                <span className="rounded-full bg-[#e8f3ff] px-2 py-0.5 text-[11px] font-black text-[#3182f6]">
                  {stage.multiple}
                </span>
              )}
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
            {stage.note && (
              <p className="mt-1 text-[12px] font-semibold leading-5 text-[#8b95a1]">
                {stage.note}
              </p>
            )}
          </li>
        ))}
      </ol>
    </div>
  );
}

function PracticalItems({ notice }: { notice: AdmissionNotice }) {
  return (
    <div className="mt-4">
      <p className="text-[12px] font-black text-[#191f28]">실기 종목</p>
      <ul className="mt-2 space-y-1.5">
        {notice.practical_items.map((item, index) => (
          <li
            key={`${item.category}-${index}`}
            className="flex flex-wrap items-baseline gap-x-2 gap-y-1 rounded-xl bg-[#f8fbff] px-4 py-2.5"
          >
            <span className="text-[13px] font-black text-[#191f28]">
              {PRACTICAL_LABEL[item.category] ?? item.category}
            </span>
            {item.label && (
              <span className="text-[12px] font-semibold text-[#4e5968]">
                {item.label}
              </span>
            )}
            {item.required === false && (
              <span className="rounded-full bg-[#f2f4f6] px-2 py-0.5 text-[10px] font-black text-[#8b95a1]">
                선택
              </span>
            )}
            <span className="ml-auto flex flex-wrap gap-x-2 text-[12px] font-bold text-[#4e5968]">
              {typeof item.count === "number" && <span>{item.count}편</span>}
              {typeof item.time_limit_sec === "number" && (
                <span>{formatSeconds(item.time_limit_sec)}</span>
              )}
              {typeof item.weight === "number" && <span>{item.weight}%</span>}
              {typeof item.stage === "number" && (
                <span className="text-[#8b95a1]">{item.stage}단계</span>
              )}
            </span>
            {item.note && (
              <p className="w-full text-[12px] font-semibold leading-5 text-[#8b95a1]">
                {item.note}
              </p>
            )}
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
      <h2 className="text-[17px] font-black tracking-[-0.02em] text-[#191f28]">
        지난 입시결과
      </h2>
      <p className="mt-1 text-[12px] font-semibold leading-5 text-[#8b95a1]">
        대학 입학처가 공개한 원문에서 옮겼어요. 학생부 숫자는 최종등록자의 교과
        성적이고, 실기 성적은 공개한 대학만 적었어요.
      </p>
      <div className="mt-3 space-y-3">
        {history.map(({ notice, rows }) => (
          <div key={notice.id} className="rounded-2xl border border-[#e5e8eb] bg-white p-4">
            <p className="text-[14px] font-black text-[#191f28]">
              {notice.department ?? "학과 미확인"}
            </p>
            <p className="mt-0.5 text-[12px] font-bold text-[#8b95a1]">
              {/* 전형명이 "정시 ⓒ군 실기우수자"처럼 이미 수시·정시로 시작하면 겹쳐 쓰지 않는다. */}
              {(notice.track && !notice.screening?.startsWith(notice.track)
                ? [notice.track, notice.screening]
                : [notice.screening ?? notice.track]
              )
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
  ].filter((fact): fact is string => Boolean(fact));
  const practical = [
    result.practical_avg && `실기 평균 ${result.practical_avg}`,
    result.practical_cut50 && `50%컷 ${result.practical_cut50}`,
    result.practical_cut70 && `70%컷 ${result.practical_cut70}`,
  ].filter((fact): fact is string => Boolean(fact));
  const empty = !result.competition_rate && facts.length === 0 && practical.length === 0;

  return (
    <div className="py-2.5 first:pt-0 last:pb-0">
      <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
        <span className="w-[72px] shrink-0 text-[12px] font-black text-[#4e5968]">
          {result.year}학년도
        </span>
        <span className="text-[16px] font-black text-[#191f28]">
          {result.competition_rate ?? (empty ? "공개 안 함" : "경쟁률 미공개")}
        </span>
        {result.segment && (
          <span className="rounded-full bg-[#f2f4f6] px-2 py-0.5 text-[11px] font-black text-[#4e5968]">
            {result.segment}
          </span>
        )}
      </div>
      {facts.length > 0 && (
        <p className="mt-1 text-[12px] font-bold leading-5 text-[#4e5968]">
          {facts.join(" · ")}
        </p>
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
          {result.note && (
            <p className="mt-1 text-[11px] font-semibold leading-4 text-[#8b95a1]">
              {result.note}
            </p>
          )}
          {result.source_url && (
            <a
              href={result.source_url}
              target="_blank"
              rel="noreferrer noopener"
              className="mt-1 block text-[11px] font-black text-[#3182f6] hover:underline"
            >
              입학처 원문 ↗
            </a>
          )}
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
  const years = tipsByYear(tips);

  return (
    <section className="mt-10">
      <h2 className="text-[17px] font-black tracking-[-0.02em] text-[#191f28]">
        먼저 다녀온 사람들 이야기
      </h2>
      <p className="mt-1 text-[12px] font-semibold leading-5 text-[#8b95a1]">
        요강에 없는 것만 응시한 학년도별로 모았어요. 후기에서 확인한 사실을 저희 말로 다시
        쓴 것이라 원문과 표현이 다르고, 저희가 검증한 건 아니에요. 해마다 달라질 수 있어요.
      </p>

      <div className="mt-4 space-y-6">
        {years.map((section) => (
          <div key={section.year ?? "unknown"}>
            <h3 className="text-[14px] font-black text-[#191f28]">{section.label}</h3>
            <div className="mt-2 space-y-4">
              {section.groups.map((group) => (
                <TipGroup key={group.category} group={group} />
              ))}
            </div>
          </div>
        ))}
      </div>
    </section>
  );
}

function TipGroup({ group }: { group: ReturnType<typeof groupTips>[number] }) {
  return (
    <div>
      <p className="text-[12px] font-black text-[#4e5968]">{group.label}</p>
      <ul className="mt-1.5 space-y-1.5">
        {group.items.map((tip, index) => (
          <li
            key={`${group.category}-${index}`}
            className="rounded-xl bg-[#f8fbff] px-4 py-3"
          >
            <p className="text-[13px] font-semibold leading-6 text-[#191f28]">
              {tip.text}
            </p>
            <div className="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1">
              {typeof tip.corroborations === "number" && tip.corroborations > 1 && (
                <span className="rounded-full bg-[#e8f3ff] px-2 py-0.5 text-[10px] font-black text-[#3182f6]">
                  후기 {tip.corroborations}건에서 확인
                </span>
              )}
              {/* 배지는 '누가 썼나'다. 학원 사이트에 올라온 수험생 글을
                  학원 글로 찍으면 실제보다 신뢰도가 낮아 보인다.
                  올라와 있는 곳은 host로 따로 밝힌다. */}
              <span
                className={`rounded-full px-2 py-0.5 text-[10px] font-black ${
                  tip.source_type === "official"
                    ? "bg-[#e8f3ff] text-[#3182f6]"
                    : tip.source_type === "academy"
                      ? "bg-[#fff0f0] text-[#e5484d]"
                      : "bg-[#f2f4f6] text-[#8b95a1]"
                }`}
              >
                {SOURCE_LABEL[tip.source_type] ?? tip.source_type}
              </span>
              {tip.host && (
                <span className="text-[10px] font-bold text-[#b0b8c1]">{tip.host}</span>
              )}
              {tip.source_url && (
                <a
                  href={tip.source_url}
                  target="_blank"
                  rel="noreferrer noopener"
                  className="text-[11px] font-black text-[#3182f6] hover:underline"
                >
                  출처 ↗
                </a>
              )}
            </div>
            {tip.note && (
              <p className="mt-1 text-[11px] font-semibold leading-4 text-[#8b95a1]">
                {tip.note}
              </p>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}

function ResourceList({ resources }: { resources: AdmissionResource[] }) {
  return (
    <div className="mt-8 border-t border-[#f2f4f6] pt-6">
      <p className="text-[15px] font-black text-[#191f28]">참고 영상</p>
      <p className="mt-1 text-[12px] font-semibold leading-5 text-[#8b95a1]">
        합격했다고 밝힌 영상이 섞여 있어요. 본인 주장이라 저희가 확인한 건 아니고,
        입시학원 홍보 영상도 따로 표시해 뒀어요.
      </p>
      <ul className="mt-3 space-y-2.5">
        {resources.map((resource) => (
          <li key={resource.url}>
            <a
              href={resource.url}
              target="_blank"
              rel="noreferrer noopener"
              className="block rounded-xl bg-[#f8fbff] p-3 hover:bg-[#eef5ff]"
            >
              <div className="flex items-center gap-2">
                <span
                  className={`shrink-0 rounded-full px-2 py-0.5 text-[10px] font-black ${
                    resource.source_type === "official"
                      ? "bg-[#e8f3ff] text-[#3182f6]"
                      : resource.source_type === "academy"
                        ? "bg-[#fff0f0] text-[#e5484d]"
                        : "bg-[#f2f4f6] text-[#4e5968]"
                  }`}
                >
                  {SOURCE_LABEL[resource.source_type] ?? resource.source_type}
                </span>
                <span className="truncate text-[12px] font-bold text-[#8b95a1]">
                  {resource.publisher}
                </span>
              </div>
              <p className="mt-1.5 text-[13px] font-bold leading-5 text-[#191f28]">
                {resource.title}
              </p>
              {resource.note && (
                <p className="mt-1 text-[12px] font-semibold leading-5 text-[#8b95a1]">
                  {resource.note}
                </p>
              )}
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

function Block({ label, value }: { label: string; value: string | null | undefined }) {
  if (!value) return null;
  return (
    <div>
      <p className="text-[12px] font-black text-[#191f28]">{label}</p>
      <p className="mt-1 text-[13px] font-semibold leading-6 text-[#4e5968]">{value}</p>
    </div>
  );
}

/** 120 → "2분", 90 → "1분 30초". 원문이 "2분 이내"인데 "120초"로 보이면 어색하다. */
function formatSeconds(seconds: number): string {
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  if (minutes === 0) return `${rest}초`;
  if (rest === 0) return `${minutes}분`;
  return `${minutes}분 ${rest}초`;
}

function period(start?: string | null, end?: string | null): string | null {
  if (!start && !end) return null;
  if (start && end && start !== end) return `${start} ~ ${end}`;
  return start ?? end ?? null;
}
