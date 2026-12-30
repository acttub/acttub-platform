import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ChallengeLineCard } from '@/components/challenge-line-card';
import { PostList, usePostList } from '@/components/community/community-board';
import { FloatingAdd } from '@/components/ui/floating-add';
import { Screen } from '@/components/ui/screen';
import { SkeletonBlock, SkeletonGroup, SkeletonLine } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import type { Page } from '@/hooks/use-paged-list';
import { logEvent } from '@/lib/analytics';
import type { ChallengeDetail } from '@/lib/challenge/types';
import type { CommunityPost } from '@/lib/community';
import { translate as t } from '@/lib/i18n';
import { screenApi } from '@/lib/screen-api';

/**
 * 대사 이야기(SOMA-1308) — 한 공개 챌린지(대사)에 묶인 게시판 글만 모아 본다. 위에 그 대사 카드(원래 대사)를 두고 아래에 글 목록이 이어진다.
 * 글은 문구가 아니라 챌린지 id 로 묶이므로 같은 문구의 다른 챌린지 글은 섞이지 않는다. 글이 없으면 「첫 질문 쓰기」, 있으면 오른쪽 아래
 * 「이 대사 글쓰기」로 같은 챌린지에 묶인 글쓰기를 연다. 참여작 댓글과는 별개이고, 영상을 올리지 않아도 쓸 수 있다.
 */
export default function CommunityLineScreen() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { id } = useLocalSearchParams<{ id?: string }>();
  const [detail, setDetail] = useState<ChallengeDetail | null>(null);
  const loaded = useRef(false);

  const fetchPosts = useCallback(
    async (cursor?: string): Promise<Page<CommunityPost>> => {
      const [line, { posts, next_cursor: next }] = await Promise.all([
        cursor ? null : screenApi.getChallenge(id!),
        screenApi.communityPosts({ challengeId: id, cursor }),
      ]);
      return {
        items: posts,
        next,
        onUsed: () => {
          if (line) setDetail(line);
          if (loaded.current) return;
          loaded.current = true;
          logEvent('community_line_open', { id: id!, posts: posts.length });
        },
      };
    },
    [id],
  );
  const list = usePostList(id ? fetchPosts : null);
  const { error, posts } = list;
  // 내려간 대사는 앞서 받아 둔 카드도 치운다.
  const challenge = error === 'line_gone' ? null : detail;

  const write = (source: 'empty' | 'list') => {
    if (!id) return;
    logEvent('community_line_write_tap', { id, source });
    router.push({ pathname: '/community-new', params: { category: 'question', challengeId: id, line: challenge?.line ?? '' } });
  };

  return (
    <Screen title={t('communityLine.title')}>
      <PostList
        testID="community-line-list"
        list={list}
        top={
          challenge ? (
            <>
              <ChallengeLineCard
                pill={t('communityLine.title')}
                line={challenge.line}
                meta={[[challenge.work, challenge.character].filter(Boolean).join(' · '), challenge.scene_note]}
              />
              <Text style={styles.intro}>{t('communityLine.intro')}</Text>
            </>
          ) : !error ? (
            <SkeletonGroup>
              <SkeletonBlock width="100%" height={120} />
            </SkeletonGroup>
          ) : null
        }
        skeleton={
          <SkeletonGroup style={styles.skeleton}>
            {[0, 1, 2].map((i) => (
              <View key={i} style={styles.skeletonRow}>
                <SkeletonLine size={type.body1Bold} width="72%" />
                <SkeletonLine size={type.body2} width="88%" />
              </View>
            ))}
          </SkeletonGroup>
        }
        loadFail={t('communityLine.loadFail')}
        empty={{
          title: t('communityLine.empty'),
          action: t('communityLine.firstQuestion'),
          phLabel: 'community_line_first_question',
          onPress: () => write('empty'),
        }}
        emptyStyle={styles.empty}
        moreStyle={styles.more}
      />
      {posts?.length ? (
        <FloatingAdd label={t('communityLine.write')} bottom={insets.bottom + space[3]} phLabel="community_line_write" onPress={() => write('list')} />
      ) : null}
    </Screen>
  );
}

const styles = StyleSheet.create({
  intro: { ...type.body2, color: palette.textSub },
  skeleton: { gap: space[3] },
  skeletonRow: { gap: space[2] },
  empty: { paddingVertical: space[6] },
  more: { paddingVertical: space[4] },
});
