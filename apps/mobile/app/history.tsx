import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useMemo, useRef, useState } from 'react';
import { Pressable, SectionList, StyleSheet, Text, View } from 'react-native';

import { useLoad } from '@/hooks/use-load';
import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { useKeptChange } from '@/hooks/use-focus-load';
import { AdSlot } from '@/components/ad-slot';
import { useAppDialog } from '@/components/app-dialog';
import { PrivateVideoNote } from '@/components/private-video-note';
import { pt } from '@/components/ui/anchored-menu';
import { Chip } from '@/components/ui/chip';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError } from '@/components/ui/inline-error';
import { Screen } from '@/components/ui/screen';
import { NavIconButton } from '@/components/ui/nav-header';
import { SkeletonLine, SkeletonRows } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { screenApi } from '@/lib/screen-api';
import { formatKoreanDate } from '@/lib/format';
import { translate as t } from '@/lib/i18n';
import { practiceGroupMenu } from '@/lib/practice-group-menu';
import { filterGroups, groupPoster, groupRowTarget, groupTitle } from '@/lib/practice/groups';
import type { PracticeGroupFilter } from '@/lib/practice/types';
import type { GestureResponderEvent } from 'react-native';

/**
 * A1.1 연습 기록 — AI 코치와 한 연습 묶음의 목록.
 *
 * 기록은 묶음 단위다(practice.library). 묶음의 제목은 마지막 회차 노트의 제목이고, 없으면 상황
 * 문장, 그것도 없으면 "제목 없는 연습"이다. 필터는 전체·즐겨찾기·최근 30일이고 월별로 묶는다.
 * 숨김은 묶음 전체이며 노트·대화·기억은 지우지 않고 영상은 보관함에 남는다. 대본 리딩은 여기
 * 섞지 않는다 — 리딩 기록은 대본 탭의 대본 상세에서 본다(SOMA-494).
 */
export default function HistoryScreen() {
  const router = useRouter();
  const [filter, setFilter] = useState<PracticeGroupFilter>('all');
  const { alert, confirm, sheet, dialog } = useAppDialog();
  const { data, error: failure, reload, setData: setGroups } = useLoad('all', async () =>
    (await screenApi.listPracticeGroups('all')).groups,
  );
  // 처음 열 때만 뼈대를 보인다. 실패하고 다시 받을 때도 이전의 빈 목록을 둔다.
  const [firstLoad, setFirstLoad] = useState(true);
  if (firstLoad && (data || failure)) setFirstLoad(false);
  const error = failure ? (failure instanceof Error ? failure.message : t('history.loadFail')) : null;
  const groups = data ?? [];

  // 첫 조회는 useLoad가 한다. 다른 화면에 다녀온 뒤에도 매번 새로 받는다.
  const entered = useRef(false);
  useFocusEffect(useCallback(() => {
    if (entered.current) void reload();
    entered.current = true;
  }, [reload]));
  useKeptChange(reload);

  // 월별 그룹 — 라벨은 "8월"처럼 짧게. 해가 바뀌면 연도를 붙인다.
  // eslint-disable-next-line acttub/device-date -- 아래 달 이름이 기기 날짜라 올해도 같은 기준으로 센다.
  const thisYear = useRenderSnapshot(() => new Date().getFullYear());
  const monthGroups = useMemo(() => {
    // 목록에는 보일 값만 넘긴다. 묶음에 딸린 회차와 대화 정보는 줄마다 복사하지 않는다.
    const rows = filterGroups(groups, filter)
      .map((group) => ({
        id: `g:${group.root_id}`,
        at: group.last_practiced_at ?? '',
        title: groupTitle(group),
        poster: groupPoster(group),
        meta: formatKoreanDate(group.last_practiced_at ?? '', { month: 'long', day: 'numeric' }),
        count: t('history.countTimes', { count: group.ordinal_count }),
        chips: group.tags ?? [],
        talking: Boolean(group.in_progress_practice_id),
        onPress: () => router.push(groupRowTarget(group)),
        onMenu: (e?: GestureResponderEvent) =>
          practiceGroupMenu({ alert, confirm, sheet }, group, pt(e), {
            open: () => router.push({ pathname: '/practice-group', params: { rootId: group.root_id } }),
            favorite: true,
            setGroups,
            reload,
          }),
      }))
      .sort((a, b) => Date.parse(b.at) - Date.parse(a.at));
    const out: { label: string; data: typeof rows }[] = [];
    for (const row of rows) {
      const label = formatKoreanDate(
        row.at,
        // eslint-disable-next-line acttub/device-date -- 달 이름과 같은 기기 날짜다.
        new Date(row.at).getFullYear() === thisYear ? { month: 'long' } : { year: 'numeric', month: 'long' },
      );
      const last = out.at(-1);
      if (last?.label === label) last.data.push(row);
      else out.push({ label, data: [row] });
    }
    return out;
  }, [groups, filter, thisYear, router, alert, confirm, sheet, setGroups, reload]);

  // 돌아갈 곳이 없으면 홈('/')으로 — replace 는 탭 묶음을 하나 더 쌓아 navigate 로 간다(SOMA-1120).
  const goBack = () => (router.canGoBack() ? router.back() : router.navigate('/'));
  // 방금 숨긴 묶음은 줄처럼 숫자에서도 바로 뺀다.
  const counted = filterGroups(groups, 'all');
  const roundTotal = counted.reduce((sum, g) => sum + g.ordinal_count, 0);

  return (
    <Screen title={t('history.title')} edges={['top']} back={{ onPress: goBack, phLabel: 'history_back' }}>
      {/* 기록은 연습할수록 쌓이므로 보이는 줄만 그린다. */}
      <SectionList
        contentContainerStyle={styles.list}
        sections={monthGroups}
        keyExtractor={(row) => row.id}
        stickySectionHeadersEnabled={false}
        ListHeaderComponent={
          <View style={styles.top}>
            {/* 받기 전 숫자는 0 대신 뼈대, 한 번도 못 받았으면 숫자를 두지 않는다. */}
            {(!error || groups.length > 0) && (
              <View style={styles.summary}>
                <Stat value={firstLoad ? null : t('history.countTimes', { count: roundTotal })} label={t('history.statTotal')} />
                <View style={styles.statDivider} />
                <Stat value={firstLoad ? null : t('history.countItems', { count: counted.length })} label={t('history.statLines')} />
              </View>
            )}

            <View style={styles.filters}>
              {(
                [
                  ['all', 'history.filterAll'],
                  ['favorite', 'history.filterFav'],
                  ['recent30', 'history.filterRecent'],
                ] as const
              ).map(([key, label]) => (
                <Chip key={key} label={t(label)} selected={filter === key} role="radio" onPress={() => setFilter(key)} />
              ))}
            </View>

            <PrivateVideoNote />

            <AdSlot slot="archive_top" />

            {firstLoad && <SkeletonRows count={5} avatar card={false} />}
            {error && <InlineError message={error} onRetry={() => void reload()} />}
          </View>
        }
        ListEmptyComponent={
          firstLoad || error ? undefined : (
            <View style={styles.empty}>
              <InlineEmpty
                title={filter === 'favorite' ? t('history.favEmpty') : t('history.empty')}
                description={filter === 'favorite' ? t('history.favEmptyBody') : t('history.emptyBody')}
              />
            </View>
          )
        }
        renderSectionHeader={({ section }) => <Text style={styles.monthHeader}>{section.label}</Text>}
        renderItem={({ item: row }) => (
          <Pressable
            ph-label="history_row"
            style={styles.row}
            onPress={row.onPress}
            onLongPress={row.onMenu}
            accessibilityRole="button"
            accessibilityLabel={row.title}>
            {/* 영상 목록처럼 왼쪽에 큰 첫 장면 사진, 오른쪽 아래에 회차 수(SOMA-671). 사진이 없으면 아이콘. */}
            <View style={styles.thumb}>
              {row.poster ? (
                <Image source={row.poster} style={StyleSheet.absoluteFill} contentFit="cover" transition={150} />
              ) : (
                <Feather name="video" size={22} color={palette.blue} />
              )}
              <View style={styles.thumbBadge}>
                <Text style={styles.thumbBadgeText}>{row.count}</Text>
              </View>
            </View>
            <View style={styles.rowBody}>
              <Text style={styles.rowTitle} numberOfLines={2}>
                {row.title}
              </Text>
              <Text style={styles.rowMeta} numberOfLines={1}>
                {row.meta}
              </Text>
              {row.talking && (
                <View style={[styles.chip, styles.talkingChip]}>
                  <Text style={[styles.chipText, styles.talkingChipText]}>{t('history.inConversation')}</Text>
                </View>
              )}
              {row.chips.length > 0 && (
                <View style={styles.chips}>
                  {row.chips.map((c) => (
                    <View key={c} style={styles.chip}>
                      <Text style={styles.chipText}>{c}</Text>
                    </View>
                  ))}
                </View>
              )}
            </View>
            <View style={styles.more}>
              <NavIconButton icon="more-horizontal" size={20} color={palette.iconFaint} label={t('history.groupMenu')} phLabel="history_group_menu" onPress={row.onMenu} />
            </View>
          </Pressable>
        )}
      />
      {dialog}
    </Screen>
  );
}

function Stat({ value, label }: { value: string | null; label: string }) {
  return (
    <View style={styles.stat}>
      {value === null ? <SkeletonLine size={type.headline} width={40} /> : <Text style={styles.statValue}>{value}</Text>}
      <Text style={styles.statLabel}>{label}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  list: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[10] },
  top: { gap: space[4] },
  empty: { marginTop: space[4] },
  summary: {
    flexDirection: 'row',
    alignItems: 'center',
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    paddingVertical: space[4],
  },
  stat: { flex: 1, alignItems: 'center', gap: space[1] },
  statValue: { ...type.headline, color: palette.text },
  statLabel: { ...type.caption, color: palette.textMeta },
  statDivider: { width: 1, height: 28, backgroundColor: palette.border },
  filters: { flexDirection: 'row', gap: space[2] },
  monthHeader: { ...type.body2Bold, color: palette.textSub, marginTop: space[4] },
  row: { flexDirection: 'row', alignItems: 'flex-start', gap: space[3], marginTop: space[2], paddingVertical: space[2] },
  thumb: {
    width: '40%',
    aspectRatio: 16 / 9,
    borderRadius: radius.sm,
    backgroundColor: palette.blueSoft,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  thumbBadge: {
    position: 'absolute',
    right: space[1.5],
    bottom: space[1.5],
    borderRadius: radius.full,
    backgroundColor: palette.toast,
    paddingVertical: space[1] / 2,
    paddingHorizontal: space[2],
  },
  thumbBadgeText: { ...type.micro, color: palette.onAccent },
  rowBody: { flex: 1, gap: space[1] },
  rowTitle: { ...type.body1Bold, color: palette.text },
  rowMeta: { ...type.caption, color: palette.textMeta },
  more: { marginTop: -space[3], marginRight: -space[3] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[1.5], marginTop: space[1] },
  chip: { borderRadius: radius.full, backgroundColor: palette.bgSoft, paddingVertical: space[1] / 2, paddingHorizontal: space[2] },
  chipText: { ...type.micro, color: palette.textSub },
  talkingChip: { alignSelf: 'flex-start', backgroundColor: palette.blueSoft },
  talkingChipText: { color: palette.blueDeep },
});
