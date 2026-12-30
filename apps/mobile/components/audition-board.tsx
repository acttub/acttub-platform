import Feather from '@expo/vector-icons/Feather';
import Ionicons from '@expo/vector-icons/Ionicons';
import { useEffect, useMemo, useState } from 'react';
import {
  Pressable,
  RefreshControl,
  ScrollView,
  SectionList,
  StyleSheet,
  Text,
  View,
} from 'react-native';

import { useKeptChange } from '@/hooks/use-focus-load';
import { dropKept } from '@/lib/kept-reads';
import { openExternal } from '@/lib/open-external';
import { BoardSearch } from '@/components/announcement-search';
import { BADGE_TONE, boardStyles, ddayTone } from '@/components/announcement-styles';
import { useLoad } from '@/hooks/use-load';
import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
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
import { readAuditionMarks, writeAuditionMarks, type AuditionMark } from '@/lib/audition-marks';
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
} from '@/lib/auditions';
import { translate as t } from '@/lib/i18n';
import { kstDayKey } from '@/lib/kst';

function useAuditionMarks(mark: AuditionMark) {
  const [ids, setIds] = useState(() => new Set<string>());
  useEffect(() => {
    void readAuditionMarks(mark).then(setIds);
  }, [mark]);

  const press = (id: string) =>
    setIds((was) => {
      // 본 공고는 처음 한 번만 남기고, 별은 다시 누르면 해제한다.
      if (mark === 'seen' && was.has(id)) return was;
      const next = new Set(was);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      void writeAuditionMarks(mark, next);
      return next;
    });
  return [ids, press] as const;
}

/**
 * 오디션 공고 모아보기(app.audition) — 커뮤니티 탭 「오디션」 분류(SOMA-1268). 로그인 없이 열린다.
 * 분야 칩 아래 한 줄(옆으로 밀린다)에 검색과 「7일 안에 마감」·「출연료 명시」·「찜한 공고」를 두고, 그 아래 마감 구역별 공고 목록이다.
 * `bottomSpace`는 목록 끝이 떠 있는 탭바에 가리지 않게 더 띄울 높이다.
 */
export function AuditionBoard({ bottomSpace }: { bottomSpace: number }) {
  const { data: payload, error, reload } = useLoad('auditions', () => screenApi.auditions());
  useKeptChange(reload);
  const [refreshing, setRefreshing] = useState(false);
  const [filters, setFilters] = useState<AuditionFilters>(EMPTY_AUDITION_FILTERS);
  const [starred, toggleStar] = useAuditionMarks('starred');
  const [seen, markSeen] = useAuditionMarks('seen');

  const refresh = async () => {
    setRefreshing(true);
    dropKept();
    await reload();
    setRefreshing(false);
  };

  const today = useRenderSnapshot(kstDayKey);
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

  const toggle = (key: 'week' | 'paid' | 'starred', label: string) => (
    <Chip
      label={label}
      role="checkbox"
      selected={filters[key]}
      onPress={() => setFilters((was) => ({ ...was, [key]: !was[key] }))}
    />
  );

  const open = (posting: AuditionPosting) => {
    markSeen(posting.id);
    void openExternal(posting.source_url);
  };

  const filtered = !filters.starred && items.length > 0;
  const emptyText = filters.starred ? t('auditions.emptyStarred') : t('auditions.empty');

  // 처음 받다 실패했으면 다시 받을 때도 안내와 재시도 버튼을 남긴다.
  if (!payload && (error || refreshing)) {
    return (
      <StatusScreen
        title={t('auditions.loadError')}
        body={t('auditions.loadErrorBody')}
        primary={{ label: t('auditions.retry'), onPress: refresh }}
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
          <BoardSearch
            inline
            value={filters.query}
            onChange={(query) => setFilters((was) => ({ ...was, query }))}
            placeholder={t('auditions.searchPh')}
          />
          {toggle('week', t('auditions.filterWeek'))}
          {toggle('paid', t('auditions.filterPaid'))}
          {toggle('starred', t('auditions.filterStarred'))}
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
      <View style={[styles.dday, BADGE_TONE.muted.box]}>
        <Text style={[styles.ddayText, styles.ddayTextNone]}>{t('auditions.noDeadline')}</Text>
        <Text style={styles.ddaySub}>{t('auditions.checkSource')}</Text>
      </View>
    );
  }
  const tone = ddayTone(days);
  return (
    <View style={[styles.dday, tone.box]}>
      <Text style={[styles.ddayText, tone.text]}>
        {days === 0 ? t('auditions.ddayToday') : t('auditions.dday', { n: days })}
      </Text>
      <Text style={styles.ddaySub}>{t('auditions.deadlineOn', { date: shortDate(posting.apply_end) })}</Text>
    </View>
  );
}

function AuditionCard({ posting, today, starred, seen, onOpen, onStar }: {
  posting: AuditionPosting;
  today: string;
  starred: boolean;
  seen: boolean;
  onOpen: () => void;
  onStar: () => void;
}) {
  const posted = shortDate(posting.posted_on);
  const pay = payText(posting);
  const meta = [
    pay ? t('auditions.pay', { pay }) : null,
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
          {isNewPosting(posting, today) && <Text style={[boardStyles.tag, styles.tagNew]}>{t('auditions.isNew')}</Text>}
          <Text style={boardStyles.tag}>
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

const styles = StyleSheet.create({
  wrap: { flex: 1 },
  link: { ...type.body2Bold, color: palette.blueDeep },
  ad: { marginVertical: space[2] },

  controls: { gap: space[3], paddingTop: space[3], paddingBottom: space[1.5] },
  // 분야 칩 줄과 검색·토글 줄은 화면 끝까지 옆으로 밀리고, 처음과 끝만 좌우 여백을 둔다.
  row: { flexDirection: 'row', alignItems: 'center', gap: space[2], paddingHorizontal: space.gutter },
  reset: { paddingHorizontal: space[1.5], height: 32, justifyContent: 'center' },

  list: { paddingHorizontal: space.gutter, paddingTop: space[1] },
  sectionTitle: { marginTop: space[3], marginBottom: space[3], ...type.body2Bold, color: palette.textSub },
  footer: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[1.5], marginTop: space[6] },
  footerText: { ...type.caption, color: palette.textMeta },

  card: {
    ...boardStyles.card,
    marginBottom: space[3],
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[4],
    paddingLeft: space[4],
    paddingRight: space[3],
  },
  cardSeen: { opacity: 0.5 },
  cardPressed: { opacity: 0.7 },
  body: { flex: 1, gap: space[1] },
  tags: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  tagNew: { backgroundColor: palette.blueSoft, color: palette.blueDeep },
  source: { flexShrink: 1, ...type.micro, color: palette.textMeta },
  title: { ...type.body2Bold, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  star: { padding: space[1] },

  dday: { width: 60, paddingVertical: space[2], borderRadius: radius.md, alignItems: 'center', gap: 2 },
  ddayText: { ...type.body2Bold },
  ddayTextNone: { ...type.captionBold, color: palette.textSub },
  ddaySub: { ...type.micro, fontWeight: '400', color: palette.textMeta },
});
