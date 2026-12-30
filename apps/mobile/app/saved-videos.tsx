import Feather from '@expo/vector-icons/Feather';
import Ionicons from '@expo/vector-icons/Ionicons';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { AdSlot } from '@/components/ad-slot';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { LoadingText } from '@/components/ui/loading-text';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { SkeletonCards } from '@/components/ui/skeleton';
import { UnderlineTabs } from '@/components/ui/underline-tabs';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { type Page, usePagedList } from '@/hooks/use-paged-list';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { screenApi } from '@/lib/screen-api';
import { browseFailure, browseFailureMessage } from '@/lib/challenge/browse';
import { openEntry } from '@/lib/challenge/opening';
import { reactFailure, reactFailureMessage } from '@/lib/challenge/react';
import type { EntryCard } from '@/lib/challenge/types';
import { translate as t } from '@/lib/i18n';

/**
 * A15.5 저장한 영상 — 내 영상 / 저장한 영상 두 탭, 2열 그리드.
 *
 * 저장은 다시 찾아볼 개인 북마크다(challenge.react). 저장한 참여작이 비공개·운영 숨김이 되면
 * 목록에서 빠지고 행은 남으며(다시 공개되면 돌아온다) 참여작이 삭제되면 행도 사라진다.
 * 저장은 랭킹·작성자 알림에 반영하지 않는다. 내 참여작의 분류는 P03(challenge-entries)에 있다.
 */
/** 저장한 참여작과 내 참여작이 함께 쓰는 칸 — NEW 는 최신순 목록에서만 뜻이 있다. */
type SavedItem = Omit<EntryCard, 'is_new'>;
const entryIdOf = (entry: SavedItem) => entry.id;
const fetchMine = async (cursor?: string): Promise<Page<SavedItem>> => {
  const page = await screenApi.listMyChallengeEntries(undefined, cursor);
  return { items: page.entries, next: page.next_cursor };
};

export default function SavedVideosScreen() {
  const router = useRouter();
  const { tab: initialTab } = useLocalSearchParams<{ tab?: string }>();
  const [tab, setTab] = useState<'mine' | 'saved'>(initialTab === 'mine' ? 'mine' : 'saved');
  /** 탭에 적는 수는 서버가 전체로 센 것이다. 목록은 20개씩이다. */
  const [counts, setCounts] = useState({ mine: 0, saved: 0 });
  const [unsaveError, setUnsaveError] = useState<string | null>(null);

  const fetchSaved = useCallback(async (cursor?: string): Promise<Page<SavedItem>> => {
    const page = await screenApi.listSavedEntries(cursor);
    return {
      items: page.entries,
      next: page.next_cursor,
      onUsed: () => setCounts({ mine: page.my_entry_count, saved: page.saved_count }),
    };
  }, []);
  const saved = usePagedList(fetchSaved, { idOf: entryIdOf });
  const mine = usePagedList<SavedItem>(fetchMine, { idOf: entryIdOf });
  const { refresh: refreshSaved } = saved;
  const { refresh: refreshMine } = mine;

  useEffect(() => {
    void refreshSaved();
    void refreshMine();
  }, [refreshSaved, refreshMine]);

  const { items, error: failure, refresh, loadMore, loadingMore } = tab === 'mine' ? mine : saved;
  const failed = failure && !items ? browseFailure(failure) : null;
  const error = failed && (failed.kind === 'other' ? t('savedVideos.loadFail') : browseFailureMessage(failed));

  /** 저장 풀기 — 멱등이라 두 번 눌러도 문제가 없다. */
  const unsave = async (entry: SavedItem) => {
    saved.setItems((prev) => prev.filter((e) => e.id !== entry.id));
    setCounts((c) => ({ ...c, saved: Math.max(0, c.saved - 1) }));
    setUnsaveError(null);
    try {
      await api.saveEntry(entry.id, false);
    } catch (e) {
      setUnsaveError(reactFailureMessage(reactFailure(e)));
      void refreshSaved();
    }
  };

  const open = (entry: SavedItem) => {
    logEvent('saved_video_open', { id: entry.id, tab });
    openEntry(entry);
    router.push({ pathname: '/challenge-play', params: { entryId: entry.id } });
  };

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader title={t('savedVideos.title')} left={<NavBackButton phLabel="saved_videos_back" onPress={() => router.back()} />} />

      <View style={styles.tabs}>
        <UnderlineTabs
          tabs={[
            { key: 'mine', label: t('savedVideos.tabMine', { count: counts.mine }) },
            { key: 'saved', label: t('savedVideos.tabSaved', { count: counts.saved }) },
          ]}
          value={tab}
          onChange={setTab}
        />
      </View>

      <FlatList
        testID="saved-videos-list"
        // 탭마다 다른 목록이다. 앞 탭에서 내린 자리를 이어 쓰지 않는다.
        key={tab}
        data={items ?? []}
        keyExtractor={entryIdOf}
        numColumns={2}
        columnWrapperStyle={styles.columns}
        contentContainerStyle={styles.body}
        onEndReached={() => void loadMore()}
        onEndReachedThreshold={0.4}
        ListHeaderComponent={
          <View style={styles.head}>
            <AdSlot slot="saved_videos_top" />
            <Text style={styles.hint}>{t(tab === 'mine' ? 'savedVideos.hintMine' : 'savedVideos.hintSaved')}</Text>
            {!!error && <InlineError message={error} onRetry={() => void refresh()} />}
            {!!unsaveError && <InlineErrorLine message={unsaveError} />}
            {items === null && !error && <SkeletonCards count={4} columns={2} aspectRatio={0.78} style={styles.skeleton} />}
            {items?.length === 0 && (
              <InlineEmpty
                title={t(tab === 'mine' ? 'savedVideos.emptyMineTitle' : 'savedVideos.emptyTitle')}
                description={t(tab === 'mine' ? 'savedVideos.emptyMineBody' : 'savedVideos.emptyBody')}
              />
            )}
          </View>
        }
        ListFooterComponent={
          loadingMore ? (
            <View style={styles.more}>
              <LoadingText label={t('loadingText.loading')} />
            </View>
          ) : undefined
        }
        renderItem={({ item: entry }) => (
          <Pressable ph-label="saved_videos_entry" style={styles.cell} onPress={() => open(entry)} accessibilityRole="button">
            <View style={styles.thumb}>
              {tab === 'saved' && (
                <Pressable
                  style={styles.bookmark}
                  hitSlop={6}
                  onPress={() => void unsave(entry)}
                  accessibilityRole="button"
                  accessibilityLabel={t('react.menuSave')}>
                  <Feather name="bookmark" size={14} color={palette.onAccent} />
                </Pressable>
              )}
            </View>
            {!!entry.caption && (
              <Text style={styles.caption} numberOfLines={1}>
                {entry.caption}
              </Text>
            )}
            <View style={styles.metaRow}>
              <Ionicons name="heart-outline" size={12} color={palette.iconFaint} />
              <Text style={styles.meta} numberOfLines={1}>
                {entry.like_count} · {entry.author.name}
              </Text>
            </View>
          </Pressable>
        )}
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  tabs: { marginHorizontal: space.gutter },
  body: { paddingHorizontal: space.gutter, paddingTop: space[4], paddingBottom: space[10], gap: space[3] },
  head: { gap: space[3] },
  hint: { ...type.caption, color: palette.textMeta },
  skeleton: { paddingHorizontal: 0 },
  columns: { gap: space[3] },
  cell: { flex: 1, gap: space[1] },
  more: { paddingVertical: space[4], alignItems: 'center' },
  thumb: { aspectRatio: 0.8, borderRadius: radius.md, overflow: 'hidden', backgroundColor: palette.bgSoft },
  bookmark: {
    position: 'absolute',
    top: space[2],
    right: space[2],
    width: 28,
    height: 28,
    borderRadius: radius.full,
    backgroundColor: palette.scrim,
    alignItems: 'center',
    justifyContent: 'center',
  },
  caption: { ...type.captionBold, color: palette.text, marginTop: space[1] },
  metaRow: { flexDirection: 'row', alignItems: 'center', gap: space[1] },
  meta: { flexShrink: 1, ...type.caption, color: palette.textMeta },
});
