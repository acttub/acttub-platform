import Feather from '@expo/vector-icons/Feather';
import { useRouter } from 'expo-router';
import { useMemo, useState, type ReactNode } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { BoardSearch } from '@/components/announcement-search';
import { BADGE_TONE, boardStyles } from '@/components/announcement-styles';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { Screen } from '@/components/ui/screen';
import { useLoad } from '@/hooks/use-load';
import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { AdSlot } from '@/components/ad-slot';
import { Chip } from '@/components/ui/chip';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { NoticeBand } from '@/components/ui/notice-band';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { screenApi } from '@/lib/screen-api';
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
  type AdmissionFilters,
  type AdmissionGroup,
} from '@/lib/admissions';
import { kstDayKey } from '@/lib/kst';

export function AdmissionsScreen({ title = '연기 입시 정보', children }: { title?: string; children: ReactNode }) {
  const router = useRouter();
  const back = <NavIconButton icon="chevron-left" label="뒤로" phLabel="admissions_back" onPress={() => router.back()} />;
  return (
    <Screen edges={['top']} header={<NavHeader title={title} left={back} />}>
      {children}
    </Screen>
  );
}

export function AdmissionsError({ retry }: { retry: () => void }) {
  return (
    <StatusScreen
      title="입시 정보를 불러오지 못했어요"
      body="인터넷 연결을 확인해 주세요."
      primary={{ label: '다시 시도', onPress: retry }}
    />
  );
}

type FilterAxis = keyof ReturnType<typeof availableFacets>;

/**
 * 연기 입시 정보 — 커뮤니티 탭 「입시」 분류와, 홈의 「연기 입시」 칸이 여는 `/admissions` 화면이 같이 쓴다(SOMA-1268). 로그인 없이 열린다.
 * 맨 위가 세부 칩(접수 가능만·필터)과 필터 패널이고, 그 아래 검색·광고·안내·대학 목록이다. 대학을 누르면 `/admissions/[id]` 상세로 간다.
 * `bottomSpace`는 목록 끝이 떠 있는 탭바에 가리지 않게 더 띄울 높이다.
 */
export function AdmissionsBoard({ bottomSpace }: { bottomSpace: number }) {
  return useAdmissionsBoard(bottomSpace);
}

// 입시 화면을 다시 그릴 때도 한국 날짜를 읽는다. 고정된 자식으로 두면 컴파일러가 어제의 목록을 재사용한다.
export function useAdmissionsBoard(bottomSpace: number) {
  const router = useRouter();
  // 입시는 처음 열거나 직접 재시도할 때만 받는다. 다른 화면의 갱신으로 안내를 바꾸지 않는다.
  const { data: payload, error, reload } = useLoad('admissions', () => screenApi.admissions());
  const [filters, setFilters] = useState<AdmissionFilters>(EMPTY_FILTERS);
  const [filterOpen, setFilterOpen] = useState(false);

  const today = useRenderSnapshot(kstDayKey);
  const groups = useMemo(
    () => (payload ? groupByUniversity(payload, today) : []),
    [payload, today],
  );
  const facets = useMemo(() => (payload ? availableFacets(payload) : null), [payload]);
  const visible = useMemo(() => filterGroups(groups, filters, today), [groups, filters, today]);
  const activeCount = activeFilterCount(filters);

  if (error) return <AdmissionsError retry={reload} />;
  if (!payload || !facets) return <SkeletonRows count={6} />;

  /** 같은 축 안에서는 여러 개를 고를 수 있다(OR). 웹과 같은 규칙이다. */
  const toggle = (axis: FilterAxis, value: string) =>
    setFilters((was) => ({
      ...was,
      [axis]: was[axis].includes(value)
        ? was[axis].filter((v) => v !== value)
        : [...was[axis], value],
    }));

  // 아직 공고를 확인하지 못해 값이 없는 축은 감춘다. 학교는 수능 최저 칩이 항상 있다.
  const row = (axis: FilterAxis, label: string, labels?: Record<string, string>, extra?: ReactNode) => {
    const values = facets[axis];
    if (!values.length && !extra) return null;
    return (
      <View style={styles.filterRow}>
        <Text style={styles.filterLabel}>{label}</Text>
        <View style={styles.chips}>
          {values.map((value) => (
            <Chip
              key={value}
              label={labels?.[value] ?? value}
              role="checkbox"
              selected={filters[axis].includes(value)}
              onPress={() => toggle(axis, value)}
            />
          ))}
          {extra}
        </View>
      </View>
    );
  };

  return (
    <ScrollView contentContainerStyle={[styles.list, { paddingBottom: space[10] + bottomSpace }]}>
      <View style={styles.filterBar}>
        <Chip
          label="접수 가능만"
          role="checkbox"
          selected={filters.openOnly}
          onPress={() => setFilters((was) => ({ ...was, openOnly: !was.openOnly }))}
        />
        <Chip
          label={activeCount > 0 ? `필터 ${activeCount}` : '필터'}
          selected={activeCount > 0}
          onPress={() => setFilterOpen((was) => !was)}
        />
      </View>

      {filterOpen && (
        <View style={styles.filterPanel}>
          {row('regions', '지역')}
          {row('tracks', '전형')}
          {row('disciplines', '계열', DISCIPLINE_LABEL)}
          {row('practicals', '실기 종목', PRACTICAL_LABEL)}
          {row('types', '학교', TYPE_LABEL,
            <Chip
              label="수능 최저 없음"
              role="checkbox"
              selected={filters.noCsatOnly}
              onPress={() => setFilters((was) => ({ ...was, noCsatOnly: !was.noCsatOnly }))}
            />,
          )}
          {activeCount > 0 && (
            <Pressable
              onPress={() => setFilters((was) => ({ ...EMPTY_FILTERS, query: was.query }))}>
              <Text style={styles.link}>필터 초기화</Text>
            </Pressable>
          )}
        </View>
      )}

      <BoardSearch
        value={filters.query}
        onChange={(query) => setFilters((was) => ({ ...was, query }))}
        placeholder="대학·학과·지역 검색"
      />

      <AdSlot slot="admissions_top" />
      <NoticeBand compact message={payload.disclaimer} />

      <Text style={styles.count}>대학 {visible.length}곳</Text>

      {visible.map((group) => (
        <UniversityCard
          key={group.university.id}
          group={group}
          today={today}
          onPress={() => router.push(`/admissions/${group.university.id}`)}
        />
      ))}

      {visible.length === 0 && (
        <InlineEmpty title="조건에 맞는 대학이 없어요" />
      )}

      <Text style={styles.foot}>
        {payload.updated_at} 기준 · 확인한 곳부터 차례로 채우고 있어요{'\n'}
        입시결과에 적힌 학생부 숫자는 최종등록자의 교과 성적이에요.
      </Text>
    </ScrollView>
  );
}

/**
 * 목록 카드. 대학이 쉰 곳이라 여기서 펼치지 않고 상세 화면으로 보낸다 —
 * 아코디언 두 겹으로는 훑을 수가 없었다.
 */
function UniversityCard({ group, today, onPress }: {
  group: AdmissionGroup;
  today: string;
  onPress: () => void;
}) {
  const { university, notices } = group;
  const badge = cardBadge(notices, today);

  // 같은 학과가 수시·정시로 두 번 잡히면 한 줄에 같은 이름이 두 번 뜬다.
  const departments = [...new Set(notices.map((notice) => notice.department ?? '학과 미확인'))];

  return (
    <Pressable ph-label="admissions_row" style={boardStyles.card} onPress={onPress} accessibilityRole="button">
      <View style={styles.cardHead}>
        <View style={styles.flex}>
          <View style={boardStyles.row}>
            <Text style={styles.uniName}>{university.name}</Text>
            {university.campus && <Text style={boardStyles.tag}>{university.campus}</Text>}
            {university.region && <Text style={styles.region}>{university.region}</Text>}
          </View>
          <Text style={styles.deptLine} numberOfLines={1}>
            {departments.length > 0 ? departments.join(' · ') : '전형 정보 확인 중'}
          </Text>
        </View>
        {badge && (
          <View style={[styles.dday, BADGE_TONE[badge.tone].box]}>
            <Text style={[styles.ddayText, BADGE_TONE[badge.tone].text]}>
              {badge.label}
            </Text>
          </View>
        )}
        <Feather name="chevron-right" size={18} color={palette.iconFaint} />
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  filterBar: { flexDirection: 'row', gap: space[1.5], flexWrap: 'wrap' },
  filterPanel: { ...boardStyles.card, padding: space[4], gap: space[3] },
  filterRow: { flexDirection: 'row', alignItems: 'flex-start', gap: space[3] },
  filterLabel: { width: 56, paddingTop: space[1.5], ...type.captionBold, color: palette.textSub },
  chips: { flex: 1, flexDirection: 'row', flexWrap: 'wrap', gap: space[1.5] },
  flex: { flex: 1 },
  list: { paddingHorizontal: space.gutter, paddingTop: space[3], gap: space[3] },
  count: { ...type.body2Bold, color: palette.textSub },
  cardHead: { flexDirection: 'row', alignItems: 'center', gap: space[3], padding: space[4] },
  uniName: { ...type.body1Bold, color: palette.text },
  region: { ...type.caption, color: palette.textMeta },
  deptLine: { marginTop: space[1], ...type.caption, color: palette.textMeta },
  dday: { paddingHorizontal: space[2], height: 24, borderRadius: radius.full, justifyContent: 'center' },
  ddayText: { ...type.micro },
  link: { ...type.body2Bold, color: palette.blueDeep },
  foot: { marginTop: space[4], ...type.caption, color: palette.textMeta },
});
