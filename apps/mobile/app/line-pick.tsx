import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { Screen } from '@/components/ui/screen';
import { ExampleVideo } from '@/components/example-video';
import { PrimaryButton } from '@/components/ui/buttons';
import { Chip } from '@/components/ui/chip';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError } from '@/components/ui/inline-error';
import { FLOATING_ADD_HEIGHT, FloatingAdd } from '@/components/ui/floating-add';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { browseFailure, browseFailureMessage, canPerform, dDayLabel } from '@/lib/challenge/browse';
import { useExampleUrl, useLastWeek } from '@/lib/challenge/use-example-url';
import type { ChallengeCard, ChallengeTab } from '@/lib/challenge/types';
import { translate as t } from '@/lib/i18n';
import { SkeletonRows } from '@/components/ui/skeleton';

/**
 * C9.16 대사 고르기 — 올릴 대사가 정해지지 않은 영상(대사 없이 찍었거나 갤러리에서 고른 영상)을 어느 챌린지에 올릴지 정한다.
 * 찍은 영상은 recorded-video 저장소에 그대로 두고(챌린지 올리기 화면이 꺼낸다), 고른 대사 id 만 넘긴다.
 */
const TABS: { key: ChallengeTab; label: string }[] = [
  { key: 'popular', label: 'challenges.tabPopular' },
  { key: 'latest', label: 'challenges.tabLatest' },
  { key: 'ended', label: 'challenges.tabEnded' },
  { key: 'mine', label: 'challenges.tabMineShort' },
];

export default function LinePickScreen() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const params = useLocalSearchParams<{ videoId?: string }>();
  const [tab, setTab] = useState<ChallengeTab>('popular');
  const { data, error: failure, reload } = useLoad(tab, (tab) => api.listChallenges({ tab }));
  const list = data?.challenges.filter((c) => c.id !== data.featured?.id) ?? null;
  const error = failure == null ? null : browseFailureMessage(browseFailure(failure));

  // 인기·최신의 대사는 다른 탭을 읽거나 다음 탭이 실패해도 남긴다.
  const [previous, setPrevious] = useState<ChallengeCard | null>(null);
  const withFeatured = tab === 'popular' || tab === 'latest';
  const featured = withFeatured && data ? data.featured : previous;
  useEffect(() => {
    if (withFeatured && data) setPrevious(data.featured);
  }, [withFeatured, data]);

  const exampleUrl = useExampleUrl(featured?.id ?? null, useLastWeek(), featured?.entry_count);

  const choose = useCallback(
    (challenge: ChallengeCard) => {
      if (!canPerform(challenge)) return;
      logEvent('challenge_line_pick', { id: challenge.id });
      router.replace({
        pathname: '/challenge-upload',
        params: {
          challengeId: challenge.id,
          line: challenge.line,
          work: challenge.work,
          ...(params.videoId ? { videoId: params.videoId } : {}),
        },
      });
    },
    [params.videoId, router],
  );

  const showFeatured = featured && canPerform(featured) && withFeatured;

  return (
    <Screen header={null} edges={['bottom']}>
      <Stack.Screen options={{ headerShown: true, title: t('linePick.title') }} />
      <ScrollView contentContainerStyle={styles.content}>
        {showFeatured && featured && (
          <>
            <Hero challenge={featured} videoUrl={exampleUrl} />
            <PrimaryButton label={t('challenges.performCta')} onPress={() => choose(featured)} />
            <View style={styles.sameHead}>
              <Text style={styles.sameTitle}>{t('challenges.sameLineTitle')}</Text>
              <Text style={styles.meta}>
                {t('challenges.sameLineMeta', { dday: dDayLabel(featured), count: featured.entry_count })}
              </Text>
            </View>
          </>
        )}
        <Text style={styles.ask}>{t('linePick.ask')}</Text>
        <View style={styles.tabs}>
          {TABS.map(({ key, label }) => (
            <Chip key={key} size="sm" role="radio" label={t(label)} selected={tab === key} onPress={() => setTab(key)} phLabel="line_pick_tab" />
          ))}
        </View>
        {list === null && !error && <SkeletonRows count={4} avatar={false} card={false} style={styles.skeleton} />}
        {error && <InlineError message={error} onRetry={() => void reload()} />}
        {list?.length === 0 && !error && <InlineEmpty title={t('linePick.empty')} />}
        {list?.map((challenge) => {
          const open = canPerform(challenge);
          return (
            <Pressable
              ph-label="line_pick_row"
              key={challenge.id}
              style={({ pressed }) => [styles.row, !open && styles.rowOff, pressed && open && styles.pressed]}
              onPress={() => choose(challenge)}
              disabled={!open}
              accessibilityRole="button"
              accessibilityLabel={challenge.line}>
              <Text style={styles.rowLine} numberOfLines={2}>
                “{challenge.line}”
              </Text>
              <Text style={styles.meta} numberOfLines={1}>
                {[challenge.work, t('challenges.entryCount', { count: challenge.entry_count }), dDayLabel(challenge)].join(' · ')}
              </Text>
            </Pressable>
          );
        })}
      </ScrollView>
      <FloatingAdd label={t('challenges.registerCta')} bottom={insets.bottom + space[3]} onPress={() => router.push('/line-new')} phLabel="line_pick_register" />
    </Screen>
  );
}

function Hero({ challenge, videoUrl }: { challenge: ChallengeCard; videoUrl: string | null }) {
  return (
    <View style={styles.hero}>
      {!!videoUrl && <ExampleVideo uri={videoUrl} />}
      <View style={styles.scrim} pointerEvents="none" />
      {!!videoUrl && (
        <View style={styles.chip}>
          <Text style={styles.chipText}>{t('challenges.exampleChip')}</Text>
        </View>
      )}
      <Text style={styles.heroLine} numberOfLines={4}>
        “{challenge.line}”
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  // 맨 아래 줄이 떠 있는 추가 버튼에 가리지 않게 버튼 높이만큼 더 띄운다.
  content: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[8] + FLOATING_ADD_HEIGHT, gap: space[2] },
  // 대사가 길면(최대 4줄) 위쪽 영역이 늘어난다 — 높이를 못 박으면 글자가 밖으로 나간다.
  hero: { minHeight: 220, borderRadius: radius.lg, overflow: 'hidden', backgroundColor: palette.blue, justifyContent: 'flex-end', padding: space[4], marginBottom: space[1] },
  scrim: { ...StyleSheet.absoluteFill, backgroundColor: palette.scrim },
  chip: { position: 'absolute', top: space[3], left: space[3], backgroundColor: palette.scrim, borderRadius: radius.full, paddingHorizontal: space[2], paddingVertical: space[1] },
  chipText: { ...type.micro, color: palette.onAccent },
  heroLine: { ...type.title2, color: palette.onAccent },
  sameHead: { marginTop: space[2], gap: space[1] },
  sameTitle: { ...type.headline, color: palette.text },
  meta: { ...type.caption, color: palette.textMeta },
  ask: { ...type.headline, color: palette.text, marginTop: space[2] },
  tabs: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2], marginBottom: space[1] },
  skeleton: { paddingHorizontal: 0 },
  row: { paddingVertical: space[3], gap: space[1] },
  rowOff: { opacity: 0.5 },
  rowLine: { ...type.body1Bold, color: palette.text },
  pressed: { opacity: 0.85 },
});
