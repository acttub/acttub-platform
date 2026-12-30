import { PRACTICAL_LABEL, type AdmissionNotice } from "@acttub/shared/admissions";

/** 공고들이 보는 실기 종목 이름. 겹치면 한 번만 적는다. */
export const practicalNames = (notices: AdmissionNotice[]) => [
  ...new Set(
    notices.flatMap(({ practical_items }) =>
      (practical_items ?? []).map(({ category }) => PRACTICAL_LABEL[category] ?? category),
    ),
  ),
];

const SUMMARY_PRACTICAL_LIMIT = 4;
const SUMMARY_MONTH_LIMIT = 2;

/**
 * 목록 카드의 요약 한 줄 — "수시·정시 · 자유연기·지정연기·특기 · 접수 9·12월".
 *
 * 카드만 보고도 그 대학 실기가 어떤 모양인지 훑을 수 있게 한다. 목록 페이지가 대학
 * 이름만 늘어선 얇은 페이지로 읽히지 않게 하는 몫도 있다(검색엔진이 서버 HTML에서 읽는다).
 * 오늘 날짜를 읽지 않는다 — 프리렌더된 HTML과 첫 렌더가 같아야 한다.
 * 모르는 조각은 빼고, 셋 다 모르면 빈 문자열을 준다.
 */
export function summaryLine(notices: AdmissionNotice[]): string {
  const tracks = new Set(notices.map(({ track }) => track?.trim()).filter(Boolean));
  const practicals = practicalNames(notices);
  const more = practicals.length - SUMMARY_PRACTICAL_LIMIT;
  // 연도가 아니라 달 순서로 놓는다. 공고에 지난해 정시(12월)와 올해 수시(9월)가 섞여
  // 있으면 날짜순은 "12·9월"이 되는데, 읽는 사람에겐 입시 한 해의 모양("9·12월")이 맞다.
  const months = new Set(
    notices
      .map(({ apply_start, apply_end }) =>
        Number((apply_start ?? apply_end)?.match(/^\d{4}-(\d{2})/)?.[1]),
      )
      .filter(Boolean)
      .sort((a, b) => a - b),
  );

  return [
    [...tracks].join("·"),
    practicals.slice(0, SUMMARY_PRACTICAL_LIMIT).join("·") + (more > 0 ? ` 외 ${more}` : ""),
    months.size > 0 && `접수 ${[...months].slice(0, SUMMARY_MONTH_LIMIT).join("·")}월`,
  ]
    .filter(Boolean)
    .join(" · ");
}
