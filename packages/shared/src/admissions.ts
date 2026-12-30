/**
 * 연기 입시 공고의 정렬·D-day·필터 규칙. 웹과 앱이 함께 쓴다.
 *
 * 서버가 사람이 확인해 채운 파일을 그대로 내려준다. 두 화면이 다른 순서나 다른 개수를 보여 주면 같은 서비스로
 * 보이지 않아 한 벌만 둔다. 타입이 서버 계약과 맞는지는 웹 타입 검사가 본다(apps/web/src/lib/api/v2/admissions.ts).
 */
import { DAY_MS } from './kst.ts';

export type AdmissionResource = {
  kind: string;
  title: string;
  url: string;
  publisher: string;
  /** official(대학 공식) | school(고교) | academy(입시학원) | personal(개인) */
  source_type: string;
  note?: string | null;
  verified_at?: string | null;
};

export type AdmissionTip = {
  text: string;
  /** practice | day_of | place | dress | document | strategy | etc */
  category: string;
  source_url?: string | null;
  /** **글을 쓴 사람**. 학원 사이트의 수험생 글이면 personal 이다. */
  source_type: string;
  /** 글이 올라와 있는 곳. source_type 과 다를 수 있어 함께 밝힌다. */
  host?: string | null;
  /** 같은 말을 한 후기가 몇 건인지. 한 사람 말과 여러 사람 말은 무게가 다르다. */
  corroborations?: number | null;
  verified_at?: string | null;
  note?: string | null;
  /** 후기가 다룬 응시 학년도(2026학년도 수시 = 2025년 가을 실기). 모르면 비어 있다. */
  year?: number | null;
};

export type AdmissionResult = {
  year: number;
  segment?: string | null;
  quota?: number | null;
  applicants?: number | null;
  competition_rate?: string | null;
  transcript_avg?: string | null;
  transcript_cut50?: string | null;
  transcript_cut70?: string | null;
  transcript_low?: string | null;
  practical_avg?: string | null;
  practical_cut50?: string | null;
  practical_cut70?: string | null;
  fill_rate?: string | null;
  waitlist_last?: number | null;
  waitlist_count?: number | null;
  source_url?: string | null;
  verified_at?: string | null;
  note?: string | null;
};

export type AdmissionWeights = {
  practical?: number | null;
  transcript?: number | null;
  csat?: number | null;
  interview?: number | null;
  portfolio?: number | null;
  other?: number | null;
};

export type AdmissionStage = {
  order: number;
  name: string;
  date?: string | null;
  evaluates: string[];
  multiple?: string | null;
  weight?: number | null;
  note?: string | null;
};

export type AdmissionPracticalItem = {
  category: string;
  label?: string | null;
  required?: boolean | null;
  time_limit_sec?: number | null;
  count?: number | null;
  weight?: number | null;
  stage?: number | null;
  note?: string | null;
};

export type AdmissionNotice = {
  id: string;
  university_id: string;
  department?: string | null;
  /** acting(연기·연극) | musical(뮤지컬) */
  discipline?: string | null;
  /** 몇 학년도 요강인지. 최신보다 이르면 올해 요강이 없어 대신 둔 지난 요강이다. */
  admission_year?: number | null;
  track?: string | null;
  screening?: string | null;
  apply_start?: string | null;
  apply_end?: string | null;
  practical_date?: string | null;
  practical_date_end?: string | null;
  announce_date?: string | null;
  practical_task?: string | null;
  quota?: string | null;
  fee?: string | null;
  csat_minimum?: string | null;
  documents?: string | null;
  dress_code?: string | null;
  preparation?: string | null;
  designated_works: string[];
  essay_questions: string[];
  weights?: AdmissionWeights | null;
  weights_note?: string | null;
  stages: AdmissionStage[];
  practical_items: AdmissionPracticalItem[];
  results: AdmissionResult[];
  source_url?: string | null;
  verified_at?: string | null;
  note?: string | null;
};

export type AdmissionUniversity = {
  id: string;
  name: string;
  admission_url: string;
  region?: string | null;
  campus?: string | null;
  /** univ(4년제) | college(전문대) */
  type?: string | null;
  verified_at?: string | null;
  note?: string | null;
  resources: AdmissionResource[];
  tips: AdmissionTip[];
};

export type AdmissionsResponse = {
  updated_at: string;
  disclaimer: string;
  universities: AdmissionUniversity[];
  notices: AdmissionNotice[];
};

/** 자료 출처. 학원 홍보를 대학 공식 영상과 같은 무게로 보여주면 안 된다. */
export const SOURCE_LABEL: Record<string, string> = {
  official: '대학 공식',
  school: '고등학교',
  academy: '입시학원',
  personal: '개인',
};

/** 꿀팁 분류. 시험 당일에 급한 것부터 위에 오도록 순서를 정해 둔다. */
export const TIP_CATEGORY_LABEL: Record<string, string> = {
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
  const order = Object.keys(TIP_CATEGORY_LABEL);
  const buckets = new Map<string, AdmissionTip[]>();
  for (const tip of tips ?? []) {
    const key = tip.category in TIP_CATEGORY_LABEL ? tip.category : 'etc';
    const bucket = buckets.get(key);
    if (bucket) bucket.push(tip);
    else buckets.set(key, [tip]);
  }
  return [...buckets.entries()]
    .sort((a, b) => order.indexOf(a[0]) - order.indexOf(b[0]))
    .map(([category, items]) => ({
      category,
      label: TIP_CATEGORY_LABEL[category] ?? category,
      items: [...items].sort(
        (a, b) => (b.corroborations ?? 1) - (a.corroborations ?? 1),
      ),
    }));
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
export const WEIGHT_FIELDS = [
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
  const needle = query.trim().toLowerCase();
  if (!needle) return true;
  const haystack = [
    university.name,
    university.region ?? '',
    university.campus ?? '',
    ...notices.map((n) => `${n.department ?? ''} ${n.screening ?? ''}`),
  ]
    .join(' ')
    .toLowerCase();
  return haystack.includes(needle);
}

/**
 * 목록 필터. 값이 비어 있는 축은 거르지 않는다 — 아직 확인하지 못한 대학이
 * 필터를 켰다는 이유만으로 사라지면, 없는 것과 모르는 것을 구분할 수 없다.
 */
export type AdmissionFilters = {
  query: string;
  openOnly: boolean;
  /** "서울" | "경기" | "인천" 같은 광역 단위. 빈 배열이면 전체. */
  regions: string[];
  /** "수시" | "정시" */
  tracks: string[];
  /** "acting" | "musical" */
  disciplines: string[];
  /** PRACTICAL_LABEL의 키. 고른 종목을 하나라도 보는 전형만. */
  practicals: string[];
  /** "univ" | "college" */
  types: string[];
  /** 수능 최저학력기준이 없는 전형만 */
  noCsatOnly: boolean;
};

export const EMPTY_FILTERS: AdmissionFilters = {
  query: '',
  openOnly: false,
  regions: [],
  tracks: [],
  disciplines: [],
  practicals: [],
  types: [],
  noCsatOnly: false,
};

/**
 * 수능 최저학력기준이 **없다고 확인된** 전형인지.
 *
 * `csat_minimum`이 비어 있는 건 "없다"가 아니라 "아직 확인하지 못했다"는 뜻이다.
 * 빈 값을 없음으로 세면, 확인도 안 한 전형을 "수능 안 봐도 돼요"라고 단정해
 * 보여주게 된다 — 수능을 놓친 학생이 지원했다가 최저를 못 맞추는 쪽이,
 * 후보에서 빠지는 쪽보다 훨씬 큰 피해다.
 */
export function hasNoCsatMinimum(notice: AdmissionNotice): boolean {
  const value = notice.csat_minimum?.trim();
  if (!value) return false;
  return /^(없음|미적용|해당\s*없음|없습니다)/.test(value);
}

/** "경기 용인" → "경기". 필터는 광역 단위로 묶어야 선택지가 열 개 안쪽이 된다. */
export function broadRegion(region?: string | null): string | null {
  // 공백만 든 값을 그대로 두면 빈 문자열이 필터 칩으로 올라온다.
  return region?.trim().split(/\s+/)[0] || null;
}

/** 공고 하나가 필터를 통과하는지. 대학 단위 조건(지역·설립형태)은 여기서 안 본다. */
export function noticeMatches(
  notice: AdmissionNotice,
  filters: AdmissionFilters,
  today?: string | null,
): boolean {
  if (filters.openOnly && today && !isOpen(notice, today)) return false;
  if (filters.tracks.length > 0 && !filters.tracks.includes(notice.track ?? ''))
    return false;
  if (
    filters.disciplines.length > 0 &&
    !filters.disciplines.includes(notice.discipline ?? '')
  )
    return false;
  if (filters.noCsatOnly && !hasNoCsatMinimum(notice)) return false;
  if (filters.practicals.length > 0) {
    const categories = new Set(
      (notice.practical_items ?? []).map((item) => item.category),
    );
    if (!filters.practicals.some((wanted) => categories.has(wanted)))
      return false;
  }
  return true;
}

/** 대학 자체에 걸리는 조건. 공고가 하나도 없는 대학도 여기까지는 통과한다. */
export function universityMatches(
  university: AdmissionUniversity,
  filters: AdmissionFilters,
): boolean {
  if (filters.regions.length > 0) {
    const broad = broadRegion(university.region);
    if (!broad || !filters.regions.includes(broad)) return false;
  }
  if (filters.types.length > 0 && !filters.types.includes(university.type ?? ''))
    return false;
  return true;
}

/** 켜져 있는 필터 개수. 버튼에 숫자를 띄워 "왜 목록이 짧지"를 없앤다. */
export function activeFilterCount(filters: AdmissionFilters): number {
  return (
    filters.regions.length +
    filters.tracks.length +
    filters.disciplines.length +
    filters.practicals.length +
    filters.types.length +
    (filters.openOnly ? 1 : 0) +
    (filters.noCsatOnly ? 1 : 0)
  );
}

/** 데이터에 실제로 있는 값만 필터 선택지로 낸다. 빈 결과만 내는 칩을 없앤다. */
export function availableFacets(payload: AdmissionsResponse) {
  const regions = new Set<string>();
  const types = new Set<string>();
  const tracks = new Set<string>();
  const disciplines = new Set<string>();
  const practicals = new Set<string>();

  for (const university of payload.universities) {
    const broad = broadRegion(university.region);
    if (broad) regions.add(broad);
    if (university.type) types.add(university.type);
  }
  for (const notice of payload.notices) {
    if (notice.track) tracks.add(notice.track);
    if (notice.discipline) disciplines.add(notice.discipline);
    for (const item of notice.practical_items ?? []) practicals.add(item.category);
  }

  // 실기 종목은 PRACTICAL_LABEL 순서를 따른다. Set 순서는 데이터 입력 순이라
  // 대학을 하나 추가할 때마다 칩 순서가 바뀌어 버린다.
  const order = Object.keys(PRACTICAL_LABEL);
  return {
    regions: [...regions].sort(),
    types: [...types].sort(),
    tracks: [...tracks].sort(),
    disciplines: [...disciplines].sort(),
    practicals: [...practicals].sort(
      (a, b) => order.indexOf(a) - order.indexOf(b),
    ),
  };
}

/** 반영비율을 막대로 그릴 수 있게 편다. 값이 하나도 없으면 빈 배열. */
export function weightBars(
  weights?: AdmissionWeights | null,
): { key: string; label: string; value: number }[] {
  if (!weights) return [];
  const bars: { key: string; label: string; value: number }[] = [];
  for (const { key, label } of WEIGHT_FIELDS) {
    const value = weights[key];
    // 0%인 항목(1단계 성적 미반영 등)은 막대로 그려도 보이지 않는다.
    if (typeof value === 'number' && value > 0) bars.push({ key, label, value });
  }
  return bars;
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
  const years = notices
    .map(({ admission_year }) => admission_year)
    .filter((year): year is number => typeof year === 'number');
  return years.length > 0 ? Math.max(...years) : null;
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
) {
  const latest = latestAdmissionYear(payload.notices);
  return payload.universities
    .map((university) => ({
      university,
      notices: payload.notices
        .filter((notice) => notice.university_id === university.id)
        .sort((a, b) =>
          sortKey(a, today, latest).localeCompare(sortKey(b, today, latest)),
        ),
    }))
    .sort((a, b) =>
      groupKey(a.notices, today, latest).localeCompare(
        groupKey(b.notices, today, latest),
      ),
    );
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
  const noticeFilterOn =
    filters.openOnly ||
    filters.noCsatOnly ||
    filters.tracks.length > 0 ||
    filters.disciplines.length > 0 ||
    filters.practicals.length > 0;

  const result: AdmissionGroup[] = [];
  for (const group of groups) {
    if (!universityMatches(group.university, filters)) continue;

    const notices = noticeFilterOn
      ? group.notices.filter((notice) => noticeMatches(notice, filters, today))
      : group.notices;

    if (!matchesQuery(group.university, notices, filters.query)) continue;
    if (noticeFilterOn && notices.length === 0) continue;
    result.push({ university: group.university, notices });
  }
  return result;
}

const NO_DATE = '8:9999-99-99';

/**
 * 접수 중·예정 → 날짜 미확인 → 이미 끝난 전형 순. 앞자리 숫자가 그 세 뭉치를 가른다.
 * 올해 요강이 없어 지난 학년도 요강을 옮겨 둔 공고는 날짜가 지난해라 끝난 뭉치로 보낸다 —
 * 오늘을 모르는 프리렌더에서 그 공고들이 가장 이른 날짜로 목록 맨 위를 차지하던 자리다.
 */
function sortKey(
  notice: AdmissionNotice,
  today?: string | null,
  latest?: number | null,
): string {
  const start = notice.apply_start ?? notice.apply_end;
  if (!start) return NO_DATE;
  const standIn =
    typeof latest === 'number' &&
    typeof notice.admission_year === 'number' &&
    notice.admission_year < latest;
  if (standIn || (today && !isOpen(notice, today))) return `9:${start}`;
  return `1:${start}`;
}

function groupKey(
  notices: AdmissionNotice[],
  today?: string | null,
  latest?: number | null,
): string {
  // 초기값을 NO_DATE로 두면 안 된다. 마감된 전형 키("9:")가 NO_DATE("8:")보다 커서
  // 절대 채택되지 않고, 공고가 전부 마감된 대학이 '날짜 미확인'과 같은 자리로 묶인다.
  if (notices.length === 0) return NO_DATE;
  return notices.reduce(
    (earliest, notice) =>
      sortKey(notice, today, latest) < earliest
        ? sortKey(notice, today, latest)
        : earliest,
    sortKey(notices[0], today, latest),
  );
}

export type Countdown = { label: string; days: number };

/**
 * 접수 시작까지 남은 날. 이미 시작했으면 마감까지 남은 날을 음수 아닌 값으로 준다.
 * 날짜가 없거나 이미 끝났으면 null — 화면에서 배지를 숨긴다.
 */
export function countdown(
  notice: AdmissionNotice,
  today: string,
): Countdown | null {
  const days = (target: string) =>
    Math.round(
      (Date.parse(`${target}T00:00:00Z`) - Date.parse(`${today}T00:00:00Z`)) /
        DAY_MS,
    );

  if (notice.apply_start && notice.apply_start > today) {
    return { label: '접수 시작', days: days(notice.apply_start) };
  }
  if (notice.apply_end && notice.apply_end >= today) {
    return { label: '접수 마감', days: days(notice.apply_end) };
  }
  return null;
}

/**
 * 가장 임박한 대학 몇 곳. 남은 날 순서이고, 한 대학이 자리를 다 차지하지 않게 대학마다
 * 가장 급한 공고 하나만 고른다. 목록은 접수 시작일 순이라 앞에서 자르면 마감이 급한 곳을 놓친다.
 */
export function upcomingNotices(
  groups: AdmissionGroup[],
  today: string,
  limit: number,
): { university: AdmissionUniversity; notice: AdmissionNotice; remaining: Countdown }[] {
  return groups
    .flatMap(({ university, notices }) =>
      notices
        .flatMap((notice) => {
          const remaining = countdown(notice, today);
          return remaining ? [{ university, notice, remaining }] : [];
        })
        .sort((a, b) => a.remaining.days - b.remaining.days)
        .slice(0, 1),
    )
    .sort((a, b) => a.remaining.days - b.remaining.days)
    .slice(0, limit);
}

/** today 는 오늘 마감, live 는 다가오는 일정, muted 는 날짜 없음·마감이다. 색은 각 앱이 정한다. */
export type CardBadge = { label: string; tone: 'today' | 'live' | 'muted' };

/**
 * 목록 카드 오른쪽 배지. 대학마다 하나씩, 빈 자리가 없게 만든다.
 *
 * 날짜가 없는데 D-day를 붙이면 거짓말이 되고, 아무것도 안 붙이면 카드가 비어
 * "왜 이 대학만 정보가 없지"로 읽힌다. 그래서 **모르면 모른다고 적는다.**
 * 앞선 것부터 우선한다: 다가오는 일정 → 일정 미정 → 마감 → 정보 준비 중.
 */
export function cardBadge(
  notices: AdmissionNotice[],
  today: string | null,
): CardBadge | null {
  if (notices.length === 0) return { label: '정보 준비 중', tone: 'muted' };
  if (!today) return null;

  const soonest = notices
    .map((notice) => countdown(notice, today))
    .filter((value): value is Countdown => value !== null)
    .sort((a, b) => a.days - b.days)[0];
  if (soonest) {
    return soonest.days === 0
      ? { label: 'D-DAY', tone: 'today' }
      : { label: `D-${soonest.days}`, tone: 'live' };
  }

  // 수시가 끝났어도 날짜를 모르는 정시가 남아 있으면 끝난 대학이 아니다. 전부 끝났을 때만 '마감'이다.
  return notices.some((notice) => isOpen(notice, today))
    ? { label: '일정 미정', tone: 'muted' }
    : { label: '접수 마감', tone: 'muted' };
}

/** 원서접수가 끝나지 않은 것만. 날짜가 비어 있으면 판단하지 않고 남긴다. */
export function isOpen(notice: AdmissionNotice, today: string): boolean {
  if (!notice.apply_end) return true;
  return notice.apply_end >= today;
}

export function periodText(start?: string | null, end?: string | null): string | null {
  if (!start && !end) return null;
  if (start && end && start !== end) return `${start} ~ ${end}`;
  return start ?? end ?? null;
}

/** 120 → "2분", 90 → "1분 30초". 원문이 "2분 이내"인데 "120초"로 보이면 어색하다. */
export function formatSeconds(seconds: number): string {
  const minutes = Math.floor(seconds / 60);
  const rest = seconds % 60;
  if (minutes === 0) return `${rest}초`;
  if (rest === 0) return `${minutes}분`;
  return `${minutes}분 ${rest}초`;
}
