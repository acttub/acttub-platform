import Feather from '@expo/vector-icons/Feather';
import { Stack, useRouter } from 'expo-router';
import { useCallback } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { loadNotices, NoticeLoadError, NoticeMeta } from '@/components/announcement-content';
import { Screen } from '@/components/ui/screen';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { useKeptChange } from '@/hooks/use-focus-load';
import { useLoad } from '@/hooks/use-load';
import { translate as t } from '@/lib/i18n';

/**
 * 공지사항 목록(SOMA-919). 팝업으로 한 번 닫은 공지를 다시 볼 수 있다 — 지금 떠 있는 공지와 끝난 공지가 공지한 날 늦은 순이다.
 * 전체 화면이고, 받는 동안은 행 뼈대를 보인다. 한 줄을 누르면 상세 화면으로 간다.
 */
export default function NoticesScreen() {
  const router = useRouter();
  const { data: notices, error, reload, setData } = useLoad('notices', loadNotices);
  useKeptChange(useCallback(() => {
    // 지난 답이 바뀌면 처음 받을 때와 같은 뼈대를 보인다.
    setData(() => null);
    void reload();
  }, [reload, setData]));

  return (
    <Screen title={t('notices.title')} back={{ phLabel: 'notices_back' }}>
      <Stack.Screen options={{ headerShown: false }} />
      {error ? (
        <NoticeLoadError retry={reload} />
      ) : !notices ? (
        <SkeletonRows count={6} avatar={false} card={false} />
      ) : notices.length === 0 ? (
        <StatusScreen kind="empty" title={t('notices.empty')} />
      ) : (
        <ScrollView contentContainerStyle={styles.list}>
          {notices.map((notice, i) => (
            <Pressable
              ph-label="notices_row"
              key={notice.slug}
              onPress={() => router.push({ pathname: '/notice-detail', params: { slug: notice.slug } })}
              style={({ pressed }) => [styles.row, i > 0 && styles.divider, pressed && styles.pressed]}
              accessibilityRole="button"
              accessibilityLabel={notice.title}>
              <View style={styles.rowText}>
                <Text style={styles.rowTitle} numberOfLines={2}>{notice.title}</Text>
                <NoticeMeta notice={notice} />
              </View>
              <Feather name="chevron-right" size={18} color={palette.iconFaint} />
            </Pressable>
          ))}
        </ScrollView>
      )}
    </Screen>
  );
}

const styles = StyleSheet.create({
  list: { paddingHorizontal: space.gutter, paddingBottom: space[6] },
  divider: { borderTopWidth: 1, borderTopColor: palette.border },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingVertical: space[3] },
  pressed: { opacity: 0.6 },
  rowText: { flex: 1, minWidth: 0, gap: space[1] },
  rowTitle: { ...type.body1Bold, color: palette.text },
});
