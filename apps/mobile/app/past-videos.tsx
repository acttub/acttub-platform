import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Stack, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { TextButton } from '@/components/ui/buttons';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError } from '@/components/ui/inline-error';
import { SkeletonCards } from '@/components/ui/skeleton';
import { Screen } from '@/components/ui/screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { usePagedList, type Page } from '@/hooks/use-paged-list';
import { api } from '@/lib/api';
import { formatClipDuration, relativeDayLabel } from '@/lib/archive-format';
import { translate as t } from '@/lib/i18n';
import { deleteVideo } from '@/lib/library/delete-video';
import type { Video } from '@/lib/library/types';
import { setPickedVideo } from '@/lib/practice/picked-video';

/** 서버는 이미 지운 영상도 함께 준다. 빼고 나서 보일 것이 없으면 다음 쪽까지 받는다. */
async function nextVideos(cursor?: string): Promise<Page<Video>> {
  const page = await api.listVideos('all', cursor);
  const videos = page.videos.filter((video) => !video.purged_at);
  return videos.length || !page.next_cursor ? { items: videos, next: page.next_cursor } : nextVideos(page.next_cursor);
}

/**
 * 전에 찍은 영상(practice.library) — 새 연습의 영상 단계에서 연다. 누르면 그 영상을 들고 새 연습으로 돌아가고,
 * 「지우기」를 켜면 누른 영상을 지운다. 저장 공간이 가득 찼을 때 비우는 곳이다.
 */
export default function PastVideosScreen() {
  const router = useRouter();
  const { confirm, alert, dialog } = useAppDialog();
  const [deleting, setDeleting] = useState(false);
  const { items: videos, error, hasMore, loadingMore, refresh, loadMore, setItems } = usePagedList(nextVideos, {
    idOf: (video) => video.id,
  });
  useEffect(() => void refresh(), [refresh]);

  const press = async (video: Video) => {
    if (!deleting) {
      setPickedVideo({ videoId: video.id, pendingId: null, uri: null, playbackUrl: null, durationMs: video.duration_ms });
      router.back();
      return;
    }
    const used = video.usage.practice_count + video.usage.entry_count > 0;
    if (await deleteVideo({ confirm, alert }, video.id, used)) setItems((was) => was.filter(({ id }) => id !== video.id));
  };

  const empty = videos?.length === 0;
  // 다음 쪽을 다시 받는 동안에는 오류 줄을 걷는다.
  const failed = !!error && !loadingMore;
  // 보이던 것을 모두 지웠는데 아직 남은 쪽이 있으면 이어서 받는다.
  useEffect(() => {
    if (empty && hasMore && !failed) void loadMore();
  }, [empty, hasMore, failed, loadMore]);

  return (
    <Screen
      title={t('pastVideos.title')}
      edges={['top']}
      back={{ phLabel: 'past_videos_back' }}
      right={
        videos?.length ? (
          <TextButton
            label={deleting ? t('common.cancel') : t('history.purgeConfirm')}
            phLabel="past_videos_delete_mode"
            onPress={() => setDeleting((was) => !was)}
          />
        ) : null
      }>
      <Stack.Screen options={{ headerShown: false }} />
      <FlatList
        testID="past-videos"
        data={videos ?? []}
        keyExtractor={(video) => video.id}
        numColumns={3}
        contentContainerStyle={styles.list}
        columnWrapperStyle={styles.columns}
        onEndReached={() => void loadMore()}
        onEndReachedThreshold={0.4}
        ListHeaderComponent={deleting ? <Text style={styles.guide}>{t('pastVideos.deleteGuide')}</Text> : undefined}
        ListEmptyComponent={
          failed ? undefined : empty && !hasMore ? (
            <InlineEmpty title={t('pastVideos.emptyTitle')} description={t('pastVideos.emptyBody')} />
          ) : (
            <SkeletonCards count={9} columns={3} aspectRatio={3 / 4} />
          )
        }
        ListFooterComponent={
          failed ? <InlineError message={t('pastVideos.loadFail')} onRetry={() => void (hasMore ? loadMore() : refresh())} /> : undefined
        }
        renderItem={({ item }) => {
          const day = relativeDayLabel(item.created_at);
          const length = formatClipDuration(Math.round(item.duration_ms / 1000));
          return (
            <Pressable
              testID={`past-video-${item.id}`}
              style={styles.cell}
              onPress={() => void press(item)}
              accessibilityRole="button"
              accessibilityLabel={`${day} · ${length}`}
              ph-label="past_videos_item">
              <View style={styles.thumb}>
                {/* 첫 장면은 서버가 올린 뒤에 만든다 — 아직 없으면 아이콘을 둔다. */}
                {item.poster_url ? (
                  <Image
                    source={{ uri: item.poster_url, cacheKey: item.poster_url.split('?')[0] }}
                    style={StyleSheet.absoluteFill}
                    contentFit="cover"
                    transition={150}
                  />
                ) : (
                  <Feather name="video" size={20} color={palette.blue} />
                )}
                {deleting && (
                  <View style={styles.trash}>
                    <Feather name="trash-2" size={16} color={palette.onAccent} />
                  </View>
                )}
              </View>
              <Text style={styles.day}>{day}</Text>
              <Text style={styles.length}>{length}</Text>
            </Pressable>
          );
        }}
      />
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  list: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[10], gap: space[4] },
  columns: { gap: space[2] },
  guide: { ...type.body2, color: palette.textSub },
  // 마지막 줄이 한두 칸이어도 칸 너비가 같게 셋으로 나눈다.
  cell: { flex: 1, maxWidth: '32%', gap: space[1] },
  thumb: { aspectRatio: 3 / 4, borderRadius: radius.md, overflow: 'hidden', backgroundColor: palette.bgSoft, alignItems: 'center', justifyContent: 'center' },
  trash: { position: 'absolute', top: space[2], right: space[2], width: 28, height: 28, borderRadius: radius.full, backgroundColor: palette.danger, alignItems: 'center', justifyContent: 'center' },
  day: { ...type.captionBold, color: palette.text },
  length: { ...type.caption, color: palette.textMeta },
});
