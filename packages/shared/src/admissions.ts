/**
 * 연기 입시 공고의 정렬·D-day·필터 규칙. 웹과 앱이 함께 쓴다.
 *
 * 서버가 사람이 확인해 채운 파일을 그대로 내려준다. 두 화면이 다른 순서나 다른 개수를 보여 주면 같은 서비스로
 * 보이지 않아 한 벌만 둔다.
 */
import type { components } from '@/lib/api/v2-schema';

import { daysUntil } from './kst.ts';

/**
 * 응답의 모양은 서버 계약에서 온다. 웹과 앱이 저마다 같은 자리(`@/lib/api/v2-schema`)에 만들어 두므로, 이 파일의
 * 타입은 부르는 앱의 계약을 따라간다. 이름만으로 알기 어려운 칸은 이런 뜻이다.
 *
 * - `source_type`: official(대학 공식) | school(고교) | academy(입시학원) | personal(개인). 후기에서는 **글을 쓴 사람**이라
 *   학원 사이트에 올라온 수험생 글은 personal 이고, 올라와 있는 곳은 `host` 가 따로 밝힌다.
 * - `corroborations`: 같은 말을 한 후기가 몇 건인지. 한 사람 말과 여러 사람 말은 무게가 다르다.
 * - 후기의 `year`: 응시 학년도(2026학년도 수시 = 2025년 가을 실기). 모르면 비어 있다.
 * - 공고의 `admission_year`: 몇 학년도 요강인지. 최신보다 이르면 올해 요강이 없어 대신 둔 지난 요강이다.
 */
type Schemas = components['schemas'];
export type AdmissionResource = Schemas['AdmissionResource'];
export type AdmissionTip = Schemas['AdmissionTip'];
export type AdmissionNotice = Schemas['AdmissionNotice'];
export type AdmissionUniversity = Schemas['AdmissionUniversity'];
export type AdmissionsResponse = Schemas['AdmissionsResponse'];

/** 자료 출처. 학원 홍보를 대학 공식 영상과 같은 무게로 보여주면 안 된다. */
export const SOURCE_LABEL: Record<string, string> = {
  official: '대학 공식',
  school: '고등학교',
  academy: '입시학원',
  personal: '개인',
};

/** 꿀팁 분류. 시험 당일에 급한 것부터 위에 오도록 순서를 정해 둔다. */
const TIP_CATEGORY_LABEL: Record<string, string> = {
  day_of: '시험 당일',
  place: '고사장·이동',
  practice: '실기 준비',
  dress: '복장·외모',
  document: '서류·접수',
  strategy: '지원 전략',
  etc: '그 밖에',
};

/**
 * 꿀팁을 분류별로 묶는다. 여러 후기에서 겹쳐 나온 것을 각 묶음 위로 올린다 —
 * 한 사람 말과 열 사람 말은 무게가 다르다.
 */
export function groupTips(tips: AdmissionTip[]) {
  return Object.entries(TIP_CATEGORY_LABEL)
    .map(([category, label]) => ({
      category,
      label,
      items: (tips ?? [])
        .filter((tip) => (tip.category in TIP_CATEGORY_LABEL ? tip.category : 'etc') === category)
        .sort((a, b) => (b.corroborations ?? 1) - (a.corroborations ?? 1)),
    }))
    .filter(({ items }) => items.length > 0);
}

/** 실기 종목. 필터 칩과 상세 화면이 같은 이름을 써야 헷갈리지 않는다. */
export const PRACTICAL_LABEL: Record<string, string> = {
  free_acting: '자유연기',
  assigned_acting: '지정연기',
  improv: '즉흥연기',
  song: '노래',
  dance: '무용',
  movement: '신체표현',
  special: '특기',
  interview: '면접',
  essay: '작문',
  audition_etc: '기타',
};

/** 반영비율 막대에 쓰는 순서·이름. 실기가 먼저 와야 연기 지망생이 바로 읽는다. */
const WEIGHT_FIELDS = [
  { key: 'practical', label: '실기' },
  { key: 'transcript', label: '학생부' },
  { key: 'csat', label: '수능' },
  { key: 'interview', label: '면접' },
  { key: 'portfolio', label: '서류' },
  { key: 'other', label: '기타' },
] as const;

export const TYPE_LABEL: Record<string, string> = {
  univ: '4년제',
  college: '전문대',
};

export const DISCIPLINE_LABEL: Record<string, string> = {
  acting: '연기',
  musical: '뮤지컬',
};

/** 검색 상자에 친 말로 대학·학과를 거른다. 비어 있으면 전부 남긴다. */
export function matchesQuery(
  university: AdmissionUniversity,
  notices: AdmissionNotice[],
  query: string,
): boolean {
  const texts = [
    university.name,
    university.region,
    university.campus,
    ...notices.flatMap((n) => [n.department, n.screening]),
  ];
  return texts.join(' ').toLowerCase().includes(query.trim().toLowerCase());
}

/**
 * 목록 필터. 값이 비어 있는 축은 거르지 않는다 — 아직 확인하지 못한 대학이
 * 필터를 켰다는 이유만으로 사라지면, 없는 것과 모르는 것을 구분할 수 없다.
 */
export const EMPTY_FILTERS = {
  query: '',
  openOnly: false,
  /** "서울" | "경기" | "인천" 같은 광역 단위. 빈 배열이면 전체. */
  regions: [] as string[],
  /** "수시" | "정시" */
  tracks: [] as string[],
  /** "acting" | "musical" */
  disciplines: [] as string[],
  /** PRACTICAL_LABEL의 키. 고른 종목을 하나라도 보는 전형만. */
  practicals: [] as string[],
  /** "univ" | "college" */
  types: [] as string[],
  /** 수능 최저학력기준이 없는 전형만 */
  noCsatOnly: false,
};
export type AdmissionFilters = typeof EMPTY_FILTERS;

/**
 * 수능 최저학력기준이 **없다고 확인된** 전형인지.
 *
 * `csat_minimum`이 비어 있는 건 "없다"가 아니라 "아직 확인하지 못했다"는 뜻이다.
 * 빈 값을 없음으로 세면, 확인도 안 한 전형을 "수능 안 봐도 돼요"라고 단정해
 * 보여주게 된다 — 수능을 놓친 학생이 지원했다가 최저를 못 맞추는 쪽이,
 * 후보에서 빠지는 쪽보다 훨씬 큰 피해다.
 */
export function hasNoCsatMinimum(notice: AdmissionNotice): boolean {
  return /^(없음|미적용|해당\s*없음|없습니다)/.test(notice.csat_minimum?.trim() ?? '');
}

/** "경기 용인" → "경기". 필터는 광역 단위로 묶어야 선택지가 열 개 안쪽이 된다. */
export function broadRegion(region?: string | null): string | null {
  // 공백만 든 값을 그대로 두면 빈 문자열이 필터 칩으로 올라온다.
  return region?.trim().split(/\s+/)[0] || null;
}

/** 고른 것이 없는 축은 거르지 않는다. 고른 것이 있으면 값을 모르는 쪽은 빠진다. */
const allows = (picked: string[], value?: string | null) =>
  picked.length === 0 || picked.includes(value ?? '');

/** 공고 하나가 필터를 통과하는지. 대학 단위 조건(지역·설립형태)은 여기서 안 본다. */
function noticeMatches(
  notice: AdmissionNotice,
  filters: AdmissionFilters,
  today?: string | null,
): boolean {
  if (filters.openOnly && today && !isOpen(notice, today)) return false;
  if (filters.noCsatOnly && !hasNoCsatMinimum(notice)) return false;
  return (
    allows(filters.tracks, notice.track) &&
    allows(filters.disciplines, notice.discipline) &&
    (filters.practicals.length === 0 ||
      (notice.practical_items ?? []).some(({ category }) => filters.practicals.includes(category)))
  );
}

/** 켜져 있는 필터 개수. 버튼에 숫자를 띄워 "왜 목록이 짧지"를 없앤다. 검색어는 세지 않는다. */
export function activeFilterCount(filters: AdmissionFilters): number {
  return Object.values({ ...filters, query: '' })
    .flat()
    .filter(Boolean).length;
}

/** 데이터에 실제로 있는 값만 필터 선택지로 낸다. 빈 결과만 내는 칩을 없앤다. */
export function availableFacets({ universities, notices }: AdmissionsResponse) {
  const facet = (values: (string | null | undefined)[]) =>
    [...new Set(values)].filter((value): value is string => Boolean(value));
  const sorted = (values: (string | null | undefined)[]) =>
    facet(values).sort((a, b) => a.localeCompare(b, 'ko'));
  // 실기 종목은 PRACTICAL_LABEL 순서를 따른다. Set 순서는 데이터 입력 순이라
  // 대학을 하나 추가할 때마다 칩 순서가 바뀌어 버린다.
  const order = Object.keys(PRACTICAL_LABEL);
  return {
    regions: sorted(universities.map(({ region }) => broadRegion(region))),
    types: sorted(universities.map(({ type }) => type)),
    tracks: sorted(notices.map(({ track }) => track)),
    disciplines: sorted(notices.map(({ discipline }) => discipline)),
    practicals: facet(
      notices.flatMap(({ practical_items }) =>
        (practical_items ?? []).map(({ category }) => category),
      ),
    ).sort((a, b) => order.indexOf(a) - order.indexOf(b)),
  };
}

/** 반영비율을 막대로 그릴 수 있게 편다. 값이 하나도 없으면 빈 배열. */
export function weightBars(weights: AdmissionNotice['weights']) {
  // 0%인 항목(1단계 성적 미반영 등)은 막대로 그려도 보이지 않는다.
  return WEIGHT_FIELDS.map(({ key, label }) => ({ key, label, value: weights?.[key] ?? 0 })).filter(
    ({ value }) => value > 0,
  );
}

/**
 * 리스트 필드를 빈 배열로 채운다.
 *
 * 화면 곳곳이 `notice.stages.length`처럼 바로 읽는다. 자료에서 그 키가 빠지면
 * 페이지 전체가 흰 화면이 된다 — 공고 하나가 덜 보이는 것과는 무게가 다르다.
 * 소비자마다 `?? []`를 흩뿌리는 대신 들어오는 자리에서 한 번 메운다.
 */
export function normalizeAdmissions(payload: AdmissionsResponse): AdmissionsResponse {
  return {
    ...payload,
    universities: (payload.universities ?? []).map((university) => ({
      ...university,
      resources: university.resources ?? [],
      tips: university.tips ?? [],
    })),
    notices: (payload.notices ?? []).map((notice) => ({
      ...notice,
      designated_works: notice.designated_works ?? [],
      essay_questions: notice.essay_questions ?? [],
      stages: notice.stages ?? [],
      practical_items: notice.practical_items ?? [],
      results: notice.results ?? [],
    })),
  };
}

/** 데이터에 있는 가장 최근 학년도. 공고가 없으면 null. */
export function latestAdmissionYear(notices: AdmissionNotice[]): number | null {
  return Math.max(0, ...notices.map(({ admission_year }) => admission_year ?? 0)) || null;
}

/**
 * 공고를 대학별로 묶는다. 공고가 없는 대학도 링크는 보여준다.
 *
 * 접수가 빠른 대학부터 세운다 — 입시생에게 가장 급한 정보가 마감일이라서다.
 * 이미 끝난 전형과 날짜를 확인하지 못한 대학은 뒤로 보낸다. `today`를 주지 않으면
 * 마감 여부를 판단하지 않고 날짜순으로만 세운다.
 */
export function groupByUniversity(
  payload: AdmissionsResponse,
  today?: string | null,
): AdmissionGroup[] {
  const latest = latestAdmissionYear(payload.notices);
  const byUrgency = (a?: AdmissionNotice, b?: AdmissionNotice) =>
    sortKey(a, today, latest).localeCompare(sortKey(b, today, latest));
  const groups = payload.universities.map((university) => ({
    university,
    notices: payload.notices
      .filter((notice) => notice.university_id === university.id)
      .sort(byUrgency),
  }));
  // 공고를 이미 급한 순으로 세웠으니 맨 앞 하나가 그 대학의 자리를 정한다.
  return groups.sort((a, b) => byUrgency(a.notices[0], b.notices[0]));
}

export type AdmissionGroup = {
  university: AdmissionUniversity;
  notices: AdmissionNotice[];
};

/**
 * 목록에 실제로 그릴 대학을 고른다.
 *
 * 공고 단위 필터를 켜면 통과한 공고만 남기고, 하나도 안 남은 대학은 목록에서 뺀다.
 * 다만 필터를 아무것도 안 켰을 때는 공고가 없는 대학도 남긴다 — 입학처 링크만이라도
 * 보여주는 편이 "그 대학은 연기를 안 뽑는다"고 오해하게 두는 것보다 낫다.
 */
export function filterGroups(
  groups: AdmissionGroup[],
  filters: AdmissionFilters,
  today?: string | null,
): AdmissionGroup[] {
  const noticeFilterOn = activeFilterCount({ ...filters, regions: [], types: [] }) > 0;

  return groups.flatMap(({ university, notices: all }) => {
    const notices = noticeFilterOn
      ? all.filter((notice) => noticeMatches(notice, filters, today))
      : all;
    const shown =
      allows(filters.regions, broadRegion(university.region)) &&
      allows(filters.types, university.type) &&
      matchesQuery(university, notices, filters.query) &&
      (!noticeFilterOn || notices.length > 0);
    return shown ? [{ university, notices }] : [];
  });
}

/**
 * 접수 중·예정 → 날짜 미확인 → 이미 끝난 전형 순. 앞자리 숫자가 그 세 뭉치를 가른다.
 * 올해 요강이 없어 지난 학년도 요강을 옮겨 둔 공고는 날짜가 지난해라 끝난 뭉치로 보낸다 —
 * 오늘을 모르는 프리렌더에서 그 공고들이 가장 이른 날짜로 목록 맨 위를 차지하던 자리다.
 */
function sortKey(notice?: AdmissionNotice, today?: string | null, latest?: number | null): string {
  const start = notice?.apply_start ?? notice?.apply_end;
  if (!notice || !start) return '8:9999-99-99';
  const standIn = latest && notice.admission_year && notice.admission_year < latest;
  return `${standIn || (today && !isOpen(notice, today)) ? 9 : 1}:${start}`;
}

type Countdown = { label: string; days: number };

/**
 * 접수 시작까지 남은 날. 이미 시작했으면 마감까지 남은 날을 음수 아닌 값으로 준다.
 * 날짜가 없거나 이미 끝났으면 null — 화면에서 배지를 숨긴다.
 */
export function countdown(
  { apply_start, apply_end }: AdmissionNotice,
  today: string,
): Countdown | null {
  const waiting = apply_start && apply_start > today;
  const days = daysUntil(waiting ? apply_start : apply_end, today);
  return days === null || days < 0 ? null : { label: waiting ? '접수 시작' : '접수 마감', days };
}

/**
 * 가장 임박한 대학 몇 곳. 남은 날 순서이고, 한 대학이 자리를 다 차지하지 않게 대학마다
 * 가장 급한 공고 하나만 고른다. 목록은 접수 시작일 순이라 앞에서 자르면 마감이 급한 곳을 놓친다.
 */
export function upcomingNotices(groups: AdmissionGroup[], today: string, limit: number) {
  const bySoonest = (a: { remaining: Countdown }, b: { remaining: Countdown }) =>
    a.remaining.days - b.remaining.days;
  return groups
    .flatMap(({ university, notices }) =>
      notices
        .flatMap((notice) => {
          const remaining = countdown(notice, today);
          return remaining ? [{ university, notice, remaining }] : [];
        })
        .sort(bySoonest)
        .slice(0, 1),
    )
    .sort(bySoonest)
    .slice(0, limit);
}

/** today 는 오늘 마감, live 는 다가오는 일정, muted 는 날짜 없음·마감이다. 색은 각 앱이 정한다. */
type CardBadge = { label: string; tone: 'today' | 'live' | 'muted' };

/**
 * 목록 카드 오른쪽 배지. 대학마다 하나씩, 빈 자리가 없게 만든다.
 *
 * 날짜가 없는데 D-day를 붙이면 거짓말이 되고, 아무것도 안 붙이면 카드가 비어
 * "왜 이 대학만 정보가 없지"로 읽힌다. 그래서 **모르면 모른다고 적는다.**
 * 앞선 것부터 우선한다: 다가오는 일정 → 일정 미정 → 마감 → 정보 준비 중.
 */
export function cardBadge(notices: AdmissionNotice[], today: string | null): CardBadge | null {
  if (notices.length === 0) return { label: '정보 준비 중', tone: 'muted' };
  if (!today) return null;

  const days = notices.flatMap((notice) => countdown(notice, today)?.days ?? []);
  if (days.length > 0) {
    const soonest = Math.min(...days);
    return soonest === 0
      ? { label: 'D-DAY', tone: 'today' }
      : { label: `D-${soonest}`, tone: 'live' };
  }
  // 수시가 끝났어도 날짜를 모르는 정시가 남아 있으면 끝난 대학이 아니다. 전부 끝났을 때만 '마감'이다.
  return {
    label: notices.some((notice) => isOpen(notice, today)) ? '일정 미정' : '접수 마감',
    tone: 'muted',
  };
}

/** 원서접수가 끝나지 않은 것만. 날짜가 비어 있으면 판단하지 않고 남긴다. */
export function isOpen(notice: AdmissionNotice, today: string): boolean {
  return !notice.apply_end || notice.apply_end >= today;
}

export function periodText(start?: string | null, end?: string | null): string | null {
  return start && end && start !== end ? `${start} ~ ${end}` : start || end || null;
}

/** 120 → "2분", 90 → "1분 30초". 원문이 "2분 이내"인데 "120초"로 보이면 어색하다. */
export function formatSeconds(seconds: number): string {
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  if (minutes === 0) return `${rest}초`;
  return rest === 0 ? `${minutes}분` : `${minutes}분 ${rest}초`;
}
