import Feather from '@expo/vector-icons/Feather';
import Ionicons from '@expo/vector-icons/Ionicons';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Pressable,
  RefreshControl,
  ScrollView,
  SectionList,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';

import { useKeptChange } from '@/hooks/use-focus-load';
import { openExternal } from '@/lib/open-external';
import { sanitizeInput } from '@/lib/practice/readable-text';
import { AdSlot } from '@/components/ad-slot';
import { NativeListAd, useNativeListAds } from '@/components/native-list-ad';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { Chip } from '@/components/ui/chip';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { nativeAdOrdinalAfter } from '@/lib/ads';
import { screenApi } from '@/lib/screen-api';
import { readAuditionMarks, writeAuditionMarks } from '@/lib/audition-marks';
import {
  auditionSections,
  categoryKey,
  daysUntil,
  EMPTY_AUDITION_FILTERS,
  filterAuditions,
  groupCounts,
  isNewPosting,
  payText,
  shortDate,
  type AuditionFilters,
  type AuditionPosting,
  type AuditionPostingList,
} from '@/lib/auditions';
import { translate as t } from '@/lib/i18n';
import { kstDayKey } from '@/lib/kst';

type Toggle = 'week' | 'paid' | 'starred';

/**
 * 오디션 공고 모아보기(app.audition) — 커뮤니티 탭 「오디션」 분류(SOMA-1268). 로그인 없이 열린다.
 * 분야 칩 아래 한 줄(옆으로 밀린다)에 검색과 「7일 안에 마감」·「출연료 명시」·「찜한 공고」를 두고, 그 아래 마감 구역별 공고 목록이다.
 * `bottomSpace`는 목록 끝이 떠 있는 탭바에 가리지 않게 더 띄울 높이다.
 */
export function AuditionBoard({ bottomSpace }: { bottomSpace: number }) {
  const [payload, setPayload] = useState<AuditionPostingList | null>(null);
  const [error, setError] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [filters, setFilters] = useState<AuditionFilters>(EMPTY_AUDITION_FILTERS);
  const [starred, setStarred] = useState<Set<string>>(() => new Set());
  const [seen, setSeen] = useState<Set<string>>(() => new Set());

  const load = useCallback(async () => {
    try {
      setPayload(await screenApi.auditions());
      setError(false);
    } catch {
      setError(true);
    }
  }, []);

  useEffect(() => {
    void load();
    void readAuditionMarks('starred').then(setStarred);
    void readAuditionMarks('seen').then(setSeen);
  }, [load]);
  useKeptChange(load);

  const refresh = useCallback(async () => {
    setRefreshing(true);
    await load();
    setRefreshing(false);
  }, [load]);

  const today = kstDayKey();
  const items = useMemo(() => payload?.items ?? [], [payload]);
  // 칩 건수는 분야만 뺀 나머지 조건(검색·토글)을 반영한다 — 누르면 그 숫자만큼 나온다.
  const chips = useMemo(
    () => groupCounts(filterAuditions(items, { ...filters, group: 'all' }, today, starred)),
    [items, filters, today, starred],
  );
  const visible = useMemo(
    () => filterAuditions(items, filters, today, starred),
    [items, filters, today, starred],
  );
  const sections = useMemo(() => auditionSections(visible, today), [visible, today]);
  // 목록 사이 네이티브 광고(11/29) — 마감 구역을 넘어 카드 전체 순서로 8개마다 하나. 구역마다 앞 구역까지의 카드 수.
  const nativeAds = useNativeListAds('auditions_list_native');
  const sectionStart = useMemo(() => {
    const start = new Map<string, number>();
    let count = 0;
    for (const section of sections) {
      start.set(section.bucket, count);
      count += section.data.length;
    }
    return start;
  }, [sections]);
  const dirty =
    filters.group !== 'all' || filters.week || filters.paid || filters.starred || filters.query !== '';

  const toggle = (key: Toggle) => setFilters((was) => ({ ...was, [key]: !was[key] }));

  const toggleStar = (id: string) =>
    setStarred((was) => {
      const next = new Set(was);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      void writeAuditionMarks('starred', next);
      return next;
    });

  const open = (posting: AuditionPosting) => {
    setSeen((was) => {
      if (was.has(posting.id)) return was;
      const next = new Set(was);
      next.add(posting.id);
      void writeAuditionMarks('seen', next);
      return next;
    });
    void openExternal(posting.source_url);
  };

  const filtered = !filters.starred && items.length > 0;
  const emptyText = filters.starred ? t('auditions.emptyStarred') : t('auditions.empty');

  if (!payload && error) {
    return (
      <StatusScreen
        title={t('auditions.loadError')}
        body={t('auditions.loadErrorBody')}
        primary={{ label: t('auditions.retry'), onPress: () => void load() }}
      />
    );
  }
  if (!payload) return <SkeletonRows count={5} />;

  return (
    <View style={styles.wrap}>
      <View style={styles.controls}>
        <ScrollView
          horizontal
          testID="audition-group-chips"
          showsHorizontalScrollIndicator={false}
          contentContainerStyle={styles.row}
          keyboardShouldPersistTaps="handled">
          {chips.map(({ key, count }) => (
            <Chip
              key={key}
              label={`${t(`auditions.groups.${key}`)} ${count}`}
              role="radio"
              selected={filters.group === key}
              onPress={() => setFilters((was) => ({ ...was, group: key }))}
            />
          ))}
        </ScrollView>

        <ScrollView
          horizontal
          testID="audition-filter-row"
          showsHorizontalScrollIndicator={false}
          contentContainerStyle={styles.row}
          keyboardShouldPersistTaps="handled">
          <View style={styles.searchBox}>
            <Feather name="search" size={15} color={palette.iconFaint} />
            <TextInput
              style={styles.search}
              value={filters.query}
              onChangeText={(query) => setFilters((was) => ({ ...was, query: sanitizeInput(query) }))}
              placeholder={t('auditions.searchPh')}
              placeholderTextColor={palette.textMeta}
              returnKeyType="search"
              clearButtonMode="while-editing"
            />
          </View>
          <Chip label={t('auditions.filterWeek')} role="checkbox" selected={filters.week} onPress={() => toggle('week')} />
          <Chip label={t('auditions.filterPaid')} role="checkbox" selected={filters.paid} onPress={() => toggle('paid')} />
          <Chip
            label={t('auditions.filterStarred')}
            role="checkbox"
            selected={filters.starred}
            onPress={() => toggle('starred')}
          />
          {dirty && (
            <Pressable
              onPress={() => setFilters(EMPTY_AUDITION_FILTERS)}
              accessibilityRole="button"
              style={styles.reset}>
              <Text style={styles.link}>{t('auditions.reset')}</Text>
            </Pressable>
          )}
        </ScrollView>
      </View>

      <SectionList
        sections={sections}
        keyExtractor={(item) => item.id}
        stickySectionHeadersEnabled={false}
        ListHeaderComponent={<AdSlot slot="auditions_top" style={styles.ad} />}
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
        contentContainerStyle={[styles.list, { paddingBottom: space[10] + bottomSpace }]}
        refreshControl={
          <RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={palette.blue} />
        }
        renderSectionHeader={({ section }) => (
          <Text style={styles.sectionTitle}>
            {t('auditions.sectionCount', {
              label: t(`auditions.buckets.${section.bucket}`),
              n: section.data.length,
            })}
          </Text>
        )}
        renderItem={({ item, index, section }) => {
          const adOrdinal = nativeAdOrdinalAfter((sectionStart.get(section.bucket) ?? 0) + index);
          return (
            <>
              <AuditionCard
                posting={item}
                today={today}
                starred={starred.has(item.id)}
                seen={seen.has(item.id)}
                onOpen={() => open(item)}
                onStar={() => toggleStar(item.id)}
              />
              {adOrdinal !== null && <NativeListAd ads={nativeAds} ordinal={adOrdinal} style={styles.card} />}
            </>
          );
        }}
        ListEmptyComponent={
          // 조건으로 걸러 비었으면 마스코트와 함께 「초기화」를 알린다(pen NQ33xk). 그 밖의 빈 목록은 한 줄 안내다.
          filtered ? (
            <StatusScreen kind="empty" title={t('auditions.emptyFiltered')} body={t('auditions.emptyFilteredHint')} />
          ) : (
            <InlineEmpty title={emptyText} />
          )
        }
        ListFooterComponent={
          <View style={styles.footer}>
            <Feather name="info" size={13} color={palette.iconFaint} />
            <Text style={styles.footerText}>{t('auditions.footer')}</Text>
          </View>
        }
      />
    </View>
  );
}

/** D-day 칸. 3일 안은 빨강, 그 뒤는 파랑. 마감일이 없으면 원문을 보라고 한다. */
function DdayBadge({ posting, today }: { posting: AuditionPosting; today: string }) {
  const days = daysUntil(posting.apply_end, today);
  if (days === null) {
    return (
      <View style={[styles.dday, styles.ddayNone]}>
        <Text style={[styles.ddayText, styles.ddayTextNone]}>{t('auditions.noDeadline')}</Text>
        <Text style={styles.ddaySub}>{t('auditions.checkSource')}</Text>
      </View>
    );
  }
  const urgent = days <= 3;
  return (
    <View style={[styles.dday, urgent ? styles.ddayUrgent : styles.ddayOk]}>
      <Text style={[styles.ddayText, urgent ? styles.ddayTextUrgent : styles.ddayTextOk]}>
        {days === 0 ? t('auditions.ddayToday') : t('auditions.dday', { n: days })}
      </Text>
      <Text style={styles.ddaySub}>{t('auditions.deadlineOn', { date: shortDate(posting.apply_end) })}</Text>
    </View>
  );
}

function AuditionCard({
  posting,
  today,
  starred,
  seen,
  onOpen,
  onStar,
}: {
  posting: AuditionPosting;
  today: string;
  starred: boolean;
  seen: boolean;
  onOpen: () => void;
  onStar: () => void;
}) {
  const posted = shortDate(posting.posted_on);
  const meta = [
    payText(posting) ? t('auditions.pay', { pay: payText(posting) }) : null,
    posted ? t('auditions.postedOn', { date: posted }) : null,
  ]
    .filter(Boolean)
    .join(' · ');

  return (
    <Pressable
      ph-label="auditions_row"
      onPress={onOpen}
      accessibilityRole="link"
      accessibilityLabel={t('auditions.openA11y', { title: posting.title })}
      style={({ pressed }) => [styles.card, seen && styles.cardSeen, pressed && styles.cardPressed]}>
      <DdayBadge posting={posting} today={today} />
      <View style={styles.body}>
        <View style={styles.tags}>
          {isNewPosting(posting, today) && <Text style={[styles.tag, styles.tagNew]}>{t('auditions.isNew')}</Text>}
          <Text style={[styles.tag, styles.tagCategory]}>
            {t(`auditions.categories.${categoryKey(posting.category)}`)}
          </Text>
          <Text style={styles.source} numberOfLines={1}>
            {posting.source_name}
          </Text>
        </View>
        <Text style={styles.title} numberOfLines={2}>
          {posting.title}
        </Text>
        {meta !== '' && (
          <Text style={styles.meta} numberOfLines={1}>
            {meta}
          </Text>
        )}
      </View>
      <Pressable
        onPress={onStar}
        hitSlop={10}
        accessibilityRole="button"
        accessibilityState={{ selected: starred }}
        accessibilityLabel={starred ? t('auditions.unstarA11y') : t('auditions.starA11y')}
        ph-label="auditions_star"
        style={styles.star}>
        <Ionicons name={starred ? 'star' : 'star-outline'} size={20} color={starred ? palette.blue : palette.iconFaint} />
      </Pressable>
    </Pressable>
  );
}

const SEARCH_WIDTH = 216;

const styles = StyleSheet.create({
  wrap: { flex: 1 },
  link: { ...type.body2Bold, color: palette.blueDeep },
  ad: { marginVertical: space[2] },

  controls: { gap: space[3], paddingTop: space[3], paddingBottom: space[1.5] },
  // 분야 칩 줄과 검색·토글 줄은 화면 끝까지 옆으로 밀리고, 처음과 끝만 좌우 여백을 둔다.
  row: { flexDirection: 'row', alignItems: 'center', gap: space[2], paddingHorizontal: space.gutter },
  // 칩과 한 줄이라 높이는 칩(40)과 맞추고, 폭은 자리표시 글자(「제목·출연료·출처 검색」)가 다 보이는 만큼이다.
  searchBox: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
    paddingHorizontal: space[4],
    width: SEARCH_WIDTH,
    height: 40,
    borderRadius: radius.md,
    backgroundColor: palette.bg,
    borderWidth: 1,
    borderColor: palette.border,
  },
  search: { flex: 1, ...type.body1, lineHeight: undefined, color: palette.text },
  reset: { paddingHorizontal: space[1.5], height: 32, justifyContent: 'center' },

  list: { paddingHorizontal: space.gutter, paddingTop: space[1] },
  sectionTitle: { marginTop: space[3], marginBottom: space[3], ...type.body2Bold, color: palette.textSub },
  footer: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[1.5], marginTop: space[6] },
  footerText: { ...type.caption, color: palette.textMeta },

  card: {
    marginBottom: space[3],
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[4],
    paddingLeft: space[4],
    paddingRight: space[3],
    borderRadius: radius.lg,
    backgroundColor: palette.bg,
    borderWidth: 1,
    borderColor: palette.border,
  },
  cardSeen: { opacity: 0.5 },
  cardPressed: { opacity: 0.7 },
  body: { flex: 1, gap: space[1] },
  tags: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  tag: {
    paddingHorizontal: space[1.5],
    ...type.micro,
    height: 20,
    lineHeight: 20,
    borderRadius: radius.full,
    overflow: 'hidden',
  },
  tagNew: { backgroundColor: palette.blueSoft, color: palette.blueDeep },
  tagCategory: { backgroundColor: palette.bgSoft, color: palette.textSub },
  source: { flexShrink: 1, ...type.micro, color: palette.textMeta },
  title: { ...type.body2Bold, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  star: { padding: space[1] },

  dday: { width: 60, paddingVertical: space[2], borderRadius: radius.md, alignItems: 'center', gap: 2 },
  ddayUrgent: { backgroundColor: palette.dangerSoft },
  ddayOk: { backgroundColor: palette.blueSoft },
  ddayNone: { backgroundColor: palette.bgSoft },
  ddayText: { ...type.body2Bold },
  ddayTextUrgent: { color: palette.danger },
  ddayTextOk: { color: palette.blueDeep },
  ddayTextNone: { ...type.captionBold, color: palette.textSub },
  ddaySub: { ...type.micro, fontWeight: '400', color: palette.textMeta },
});
