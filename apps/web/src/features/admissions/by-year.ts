import {
  groupTips,
  latestAdmissionYear,
  type AdmissionGroup,
  type AdmissionNotice,
  type AdmissionTip,
} from "@acttub/shared/admissions";

import { practicalNames } from "@/lib/api/v2/admissions";

/**
 * 입시 정보를 학년도 단위로 다시 세우는 순수 함수들.
 *
 * 공고·입시결과·후기가 서로 다른 해의 것이 섞여 있다. 2027학년도 수시 요강 옆에 2026학년도
 * 정시 요강(올해 것이 아직 안 나와서 대신 넣은 것), 2025·2026학년도 입시결과, 해를 알 수
 * 없는 후기가 한 화면에 있으면 읽는 사람은 어느 숫자가 올해 것인지 모른다. 그래서 화면은
 * 항상 "몇 학년도의 무엇"인지 붙여서 보여준다.
 */

export type AdmissionResultRow = AdmissionNotice["results"][number];

/** 해마다 묶어 최근 해부터 세운다. 해를 모르는 것은 맨 뒤다. */
function groupByYear<T>(items: T[], yearOf: (item: T) => number | null | undefined) {
  const years = [...new Set(items.map((item) => yearOf(item) ?? null))].sort(
    (a, b) => (b ?? 0) - (a ?? 0),
  );
  return years.map((year) => ({
    year,
    items: items.filter((item) => (yearOf(item) ?? null) === year),
  }));
}

/**
 * 공고를 학년도 내림차순으로 묶는다. 학년도를 모르는 공고는 맨 뒤.
 *
 * `latest`는 전체 데이터 기준 최신 학년도다. 한 대학만 보면 그 대학의 최신이 2026일 수
 * 있는데, 그건 "올해 요강이 아직 없다"는 뜻이라 대신 보여주는 공고로 표시해야 한다.
 */
export function splitByYear(
  notices: AdmissionNotice[],
  latest: number | null = latestAdmissionYear(notices),
) {
  const trackOrder = ({ track }: AdmissionNotice) =>
    track === "수시" ? 0 : track === "정시" ? 1 : 2;
  return groupByYear(notices, (notice) => notice.admission_year).map(({ year, items }) => ({
    year,
    /** 최신 학년도 요강이 아직 없어 지난 학년도 요강을 대신 보여주는 묶음 */
    standIn: year !== null && latest !== null && year < latest,
    notices: items.sort((a, b) => trackOrder(a) - trackOrder(b)),
  }));
}

/** 올해(최신 학년도) 요강 묶음. 지난 학년도 요강을 옮겨 둔 묶음은 올해 것이 아니다. */
const currentSection = (sections: ReturnType<typeof splitByYear>) =>
  sections.find(({ year, standIn }) => year !== null && !standIn);

/**
 * 오늘 기준으로 전형이 어디쯤인지. 접수 → 실기 → 발표 순서로 아는 날짜만 본다.
 *
 * 접수가 끝난 뒤의 상태를 모르면 "접수 마감"까지만 말한다 — 실기 날짜를 모르면서
 * "실기 진행 중"이라고 하면 거짓말이 된다. 오늘을 모르면(프리렌더) 아무 말도 안 한다.
 */
export function noticeStage(notice: AdmissionNotice, today: string | null) {
  const live = (label: string) => ({ label, tone: "live" as const });
  const over = (label: string) => ({ label, tone: "muted" as const });
  if (!today) return null;
  const { apply_start, apply_end, practical_date, announce_date } = notice;
  if (apply_start && today < apply_start) return live("접수 예정");
  if (apply_end && today <= apply_end) return live("접수 중");
  if (practical_date && today < practical_date) return live("실기 예정");
  if (practical_date && today <= (notice.practical_date_end ?? practical_date))
    return live("실기 진행 중");
  if (announce_date) return today <= announce_date ? live("발표 예정") : over("전형 종료");
  return apply_end || practical_date ? over("접수 마감") : null;
}

/** 결과가 있는 공고만, 각 공고의 결과를 학년도 내림차순으로. */
export function resultHistory(notices: AdmissionNotice[]) {
  return notices
    .filter(({ results }) => results.length > 0)
    .map((notice) => ({ notice, rows: [...notice.results].sort((a, b) => b.year - a.year) }));
}

/** "82.91:1" → 82.91. "N:1" 꼴이 아니면 null — 지원자·모집 수를 나눠 만들지 않는다. */
export function competitionRatio(value?: string | null): number | null {
  const [, ratio] = value?.match(/^\s*([\d.,]+)\s*:\s*1\s*$/) ?? [];
  const number = Number(ratio?.replace(/,/g, ""));
  return Number.isFinite(number) ? number : null;
}

/** 그 학년도 결과가 있는 공고를 경쟁률 높은 순으로. 경쟁률이 없는 줄은 뒤로. */
export function yearResultRows(groups: AdmissionGroup[], year: number) {
  const ratio = (result: AdmissionResultRow) => competitionRatio(result.competition_rate) ?? -1;
  return groups
    .flatMap(({ university, notices }) =>
      notices.flatMap((notice) =>
        notice.results
          .filter((result) => result.year === year)
          .map((result) => ({ university, notice, result })),
      ),
    )
    .sort((a, b) => ratio(b.result) - ratio(a.result));
}

/** 결과가 있는 학년도 목록(내림차순). 목록 화면 탭이 이걸로 선다. */
export function resultYears(notices: AdmissionNotice[]): number[] {
  return [...new Set(notices.flatMap(({ results }) => results.map(({ year }) => year)))].sort(
    (a, b) => b - a,
  );
}

/** 후기를 응시 학년도별로 묶는다. 연도를 모르는 후기는 맨 뒤. */
export function tipsByYear(tips: AdmissionTip[]) {
  return groupByYear(tips, (tip) => tip.year).map(({ year, items }) => ({
    year,
    label: year === null ? "응시 연도를 밝히지 않은 후기" : `${year}학년도 응시 후기`,
    groups: groupTips(items),
  }));
}

const DIGEST_RESULT_LIMIT = 2;

/**
 * 상세 화면 맨 위 "한눈에 보기". 데이터 필드로만 문장을 만든다 — 지어낸 말이 섞이면
 * 안 되는 화면이라 템플릿에 값을 끼우는 것 말고는 하지 않는다. 모르는 조각은 뺀다.
 */
export function universityDigest(
  notices: AdmissionNotice[],
  tips: AdmissionTip[],
  latest: number | null,
): string[] {
  if (notices.length === 0) return [];
  const lines: string[] = [];
  const sections = splitByYear(notices, latest);
  const current = currentSection(sections);

  const counts = ["수시", "정시"].flatMap((track) => {
    const count = current?.notices.filter((notice) => notice.track === track).length;
    return count ? [`${track} ${count}개`] : [];
  });
  if (counts.length > 0)
    lines.push(`${current?.year}학년도에는 ${counts.join(", ")} 전형으로 뽑아요.`);

  for (const section of sections.filter(({ standIn }) => standIn)) {
    const tracks = [...new Set(section.notices.map(({ track }) => track).filter(Boolean))].join(
      "·",
    );
    lines.push(
      `${tracks ? `${tracks}는` : "일부 전형은"} ${latest}학년도 요강이 아직 나오지 않아 ${section.year}학년도 기준으로 적었어요.`,
    );
  }

  const practicals = practicalNames(current?.notices ?? notices);
  if (practicals.length > 0) lines.push(`실기는 ${practicals.join("·")}를 봐요.`);

  // 한 공고에 같은 해 결과가 여럿(연기·뮤지컬, 정원 내·외)이면 이름이 같은 문장이 겹친다.
  // 공고마다 한 줄로 모으고, 경쟁률이 여럿이면 낮은 값~높은 값으로 적는다.
  const [latestResultYear] = resultYears(notices);
  const measured = notices.flatMap((notice) => {
    const ratios = notice.results
      .filter(({ year }) => year === latestResultYear)
      .flatMap(({ competition_rate }) => competition_rate || [])
      .sort((a, b) => (competitionRatio(a) ?? 0) - (competitionRatio(b) ?? 0));
    const name = [notice.department, notice.track].filter(Boolean).join(" ");
    const range = ratios.length > 1 ? `${ratios[0]}~${ratios[ratios.length - 1]}` : ratios[0];
    return range ? [`${latestResultYear}학년도 ${name} 경쟁률은 ${range}이었어요.`] : [];
  });
  lines.push(...measured.slice(0, DIGEST_RESULT_LIMIT));

  if (tips.length > 0)
    lines.push(`먼저 응시한 사람들의 후기 ${tips.length}건을 학년도별로 묶었어요.`);
  return lines;
}

/**
 * 상세 화면 앱 안내 칸의 제목. 올해(최신 학년도) 요강의 실기 종목만 본다 — 지난 학년도
 * 요강을 옮겨 둔 전형의 종목으로 "지정연기"라고 말하면 올해는 틀릴 수 있다.
 */
export function practiceCalloutTitle(notices: AdmissionNotice[], latest: number | null): string {
  const names = practicalNames(currentSection(splitByYear(notices, latest))?.notices ?? []);
  const known = ["지정연기", "자유연기"].find((name) => names.includes(name));
  return `${known ?? "실기"} 연습, 앱에서 바로 해 볼 수 있어요`;
}
