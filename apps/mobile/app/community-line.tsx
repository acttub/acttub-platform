import { Image } from 'expo-image';
import Feather from '@expo/vector-icons/Feather';
import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { FlatList, RefreshControl, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView, useSafeAreaInsets } from 'react-native-safe-area-context';

import { ChallengeLineCard } from '@/components/challenge-line-card';
import { PostRow } from '@/components/community/community-board';
import { Button } from '@/components/ui/buttons';
import { FLOATING_ADD_HEIGHT, FloatingAdd } from '@/components/ui/floating-add';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError } from '@/components/ui/inline-error';
import { LoadingText } from '@/components/ui/loading-text';
import { MASCOT } from '@/components/ui/mascot';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { SkeletonBlock, SkeletonGroup, SkeletonLine } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import type { ChallengeDetail } from '@/lib/challenge/types';
import { boardFailure, boardFailureMessage, type BoardFailure, type CommunityPost } from '@/lib/community';
import { seedCommunityPost } from '@/lib/community-post-seed';
import { translate as t } from '@/lib/i18n';

/**
 * 대사 이야기(SOMA-1308) — 한 공개 챌린지(대사)에 묶인 게시판 글만 모아 본다. 위에 그 대사 카드(원래 대사)를 두고 아래에 글 목록이 이어진다.
 * 글은 문구가 아니라 챌린지 id 로 묶이므로 같은 문구의 다른 챌린지 글은 섞이지 않는다. 글이 없으면 「첫 질문 쓰기」, 있으면 오른쪽 아래
 * 「이 대사 글쓰기」로 같은 챌린지에 묶인 글쓰기를 연다. 참여작 댓글과는 별개이고, 영상을 올리지 않아도 쓸 수 있다.
 */
export default function CommunityLineScreen() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { id } = useLocalSearchParams<{ id?: string }>();
  const [challenge, setChallenge] = useState<ChallengeDetail | null>(null);
  const [posts, setPosts] = useState<CommunityPost[] | null>(null);
  const [cursor, setCursor] = useState<string | null>(null);
  const [error, setError] = useState<BoardFailure | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  const loaded = useRef(false);

  const load = useCallback(async () => {
    if (!id) return;
    setError(null);
    try {
      const [detail, list] = await Promise.all([api.getChallenge(id), api.communityPosts({ challengeId: id })]);
      setChallenge(detail);
      setPosts(list.posts);
      setCursor(list.next_cursor ?? null);
      if (!loaded.current) {
        loaded.current = true;
        logEvent('community_line_open', { id, posts: list.posts.length });
      }
    } catch (e) {
      const failure = boardFailure(e);
      setPosts(null);
      setCursor(null);
      // 내려간 대사는 앞서 받아 둔 카드도 치운다.
      if (failure === 'line_gone') setChallenge(null);
      setError(failure);
    }
  }, [id]);

  useFocusEffect(
    useCallback(() => {
      void load();
    }, [load]),
  );

  const refresh = async () => {
    setRefreshing(true);
    await load();
    setRefreshing(false);
  };

  const loadMore = async () => {
    if (!id || !cursor || loadingMore || error !== null) return;
    setLoadingMore(true);
    try {
      const result = await api.communityPosts({ challengeId: id, cursor });
      setPosts((prev) => {
        const have = new Set((prev ?? []).map((p) => p.id));
        return [...(prev ?? []), ...result.posts.filter((p) => !have.has(p.id))];
      });
      setCursor(result.next_cursor ?? null);
    } catch {
      // 이어 받기 실패는 조용히 둔다 — 목록은 그대로고 다시 끝까지 내리면 한 번 더 받는다.
    } finally {
      setLoadingMore(false);
    }
  };

  const write = (source: 'empty' | 'list') => {
    if (!id) return;
    logEvent('community_line_write_tap', { id, source });
    router.push({ pathname: '/community-new', params: { category: 'question', challengeId: id, line: challenge?.line ?? '' } });
  };

  const openPost = (post: CommunityPost) => {
    seedCommunityPost(post);
    router.push({ pathname: '/community-post', params: { id: post.id } });
  };

  const header = (
    <View style={styles.head}>
      {challenge ? (
        <ChallengeLineCard
          pill={t('communityLine.title')}
          line={challenge.line}
          meta={[[challenge.work, challenge.character].filter(Boolean).join(' · '), challenge.scene_note]}
        />
      ) : null}
      {challenge ? <Text style={styles.intro}>{t('communityLine.intro')}</Text> : null}
      {!challenge && !error ? (
        <SkeletonGroup>
          <SkeletonBlock width="100%" height={120} />
        </SkeletonGroup>
      ) : null}
      {error === 'other' ? (
        <InlineError message={t('communityLine.loadFail')} onRetry={() => void load()} />
      ) : null}
      {error && error !== 'other' ? <InlineEmpty title={boardFailureMessage(error)} /> : null}
      {posts === null && !error ? (
        <SkeletonGroup style={styles.skeleton}>
          {[0, 1, 2].map((i) => (
            <View key={i} style={styles.skeletonRow}>
              <SkeletonLine size={type.body1Bold} width="72%" />
              <SkeletonLine size={type.body2} width="88%" />
            </View>
          ))}
        </SkeletonGroup>
      ) : null}
      {posts !== null && posts.length === 0 ? (
        <View style={styles.empty}>
          <Image source={MASCOT.shy} style={styles.emptyMascot} contentFit="contain" cachePolicy="memory-disk" />
          <Text style={styles.emptyTitle}>{t('communityLine.empty')}</Text>
          <Button
            size="md"
            label={t('communityLine.firstQuestion')}
            icon={<Feather name="plus" size={16} color={palette.onAccent} />}
            phLabel="community_line_first_question"
            onPress={() => write('empty')}
          />
        </View>
      ) : null}
    </View>
  );

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <NavHeader title={t('communityLine.title')} left={<NavBackButton onPress={() => router.back()} />} />
      <FlatList
        testID="community-line-list"
        style={styles.list}
        data={posts ?? []}
        keyExtractor={(p) => p.id}
        ListHeaderComponent={header}
        renderItem={({ item, index }) => <PostRow post={item} first={index === 0} onPress={() => openPost(item)} />}
        ListFooterComponent={
          loadingMore ? (
            <View style={styles.more}>
              <LoadingText label={t('loadingText.loading')} />
            </View>
          ) : undefined
        }
        onEndReached={() => void loadMore()}
        onEndReachedThreshold={0.4}
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={palette.iconFaint} />}
        contentContainerStyle={styles.content}
      />
      {posts !== null && posts.length > 0 ? (
        <FloatingAdd label={t('communityLine.write')} bottom={insets.bottom + space[3]} phLabel="community_line_write" onPress={() => write('list')} />
      ) : null}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  list: { flex: 1 },
  // 좌우 여백은 게시판처럼 목록 전체에 둔다 — 머리에만 두면 글 줄이 화면 끝에 붙는다.
  content: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: FLOATING_ADD_HEIGHT + space[6] },
  head: { gap: space[3] },
  intro: { ...type.body2, color: palette.textSub },
  skeleton: { gap: space[3] },
  skeletonRow: { gap: space[2] },
  empty: { alignItems: 'center', gap: space[3], paddingVertical: space[6] },
  emptyMascot: { width: 96, height: 96 },
  emptyTitle: { ...type.title2, color: palette.text, textAlign: 'center' },
  more: { paddingVertical: space[4], alignItems: 'center' },
});
