import { Stack, useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useState } from 'react';
import { FlatList, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { AdSlot } from '@/components/ad-slot';
import { useAppDialog } from '@/components/app-dialog';
import { TextButton } from '@/components/ui/buttons';
import { DefaultAvatar } from '@/components/ui/default-avatar';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { usePagedList } from '@/hooks/use-paged-list';
import { refreshUnreadNotifications } from '@/hooks/use-unread-notifications';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { screenApi } from '@/lib/screen-api';
import {
  groupLabel,
  markAllRead,
  markGroupRead,
  sortGroups,
  targetOf,
  toggleOffNotice,
  unavailableMessage,
} from '@/lib/challenge/notification-center';
import type { NotificationGroup } from '@/lib/challenge/types';
import { relativeDayLabel } from '@/lib/archive-format';
import { translate as t } from '@/lib/i18n';
import { loadNotificationSettings } from '@/lib/notifications';
import { SkeletonRows } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { NoticeBand } from '@/components/ui/notice-band';

const fetchGroups = async (cursor?: string) => {
  const page = await screenApi.listNotifications(cursor);
  return { items: page.groups, next: page.next_cursor };
};

/**
 * 알림함(challenge.notification) — 묶음 20개씩, 묶음의 최신 사건 순.
 *
 * 묶음을 누르면 포함된 사건 전부가 읽음이 되고 대상으로 간다. 대상이 보이지 않으면 "볼 수 없는
 * 영상"(게시판 알림은 "볼 수 없는 글")만 알린다. "모두 읽음"은 그 시각까지의
 * 것만 읽음으로 바꾼다. 챌린지·게시판 알림 토글을 꺼도 여기에는 쌓인다. 90일이 지나면 사라진다.
 */
export default function NotificationsScreen() {
  const router = useRouter();
  const { alert, dialog } = useAppDialog();
  const { items, error, refresh, loadMore, setItems } = usePagedList(fetchGroups, { idOf: (group) => group.group_key });
  const groups = items && sortGroups(items);
  const [pushEnabled, setPushEnabled] = useState(true);

  const load = useCallback(() => {
    void refresh();
    // 토글이 꺼져 있으면 머리에 알린다(알림함에는 계속 쌓인다).
    void loadNotificationSettings()
      .then((settings) => setPushEnabled(settings.challenge))
      .catch(() => undefined);
  }, [refresh]);

  useFocusEffect(load);

  const open = async (group: NotificationGroup) => {
    setItems((prev) => markGroupRead(prev, group.group_key));
    void api.readNotifications({ group_keys: [group.group_key] }).then(refreshUnreadNotifications, () => undefined);
    const target = targetOf(group);
    logEvent('notification_open', { kind: group.kind, target: target.kind });
    if (target.kind === 'unavailable') {
      void alert({ title: unavailableMessage(target) });
      return;
    }
    if (target.kind === 'post') {
      router.push({ pathname: '/community-post', params: target.commentId ? { id: target.postId, commentId: target.commentId } : { id: target.postId } });
      return;
    }
    if (target.kind === 'challenge') {
      router.push({ pathname: '/challenge-detail', params: { id: target.challengeId } });
      return;
    }
    router.push({ pathname: '/challenge-play', params: { id: target.challengeId, entryId: target.entryId } });
  };

  const readAll = async () => {
    const newest = groups?.[0];
    if (!newest) return;
    setItems((prev) => markAllRead(prev, { at: newest.latest_at, groupKey: newest.group_key }));
    await api
      .readNotifications({ all_before: { created_at: newest.latest_at, id: newest.group_key } })
      .then(refreshUnreadNotifications, () => undefined);
  };

  const pushOffNotice = toggleOffNotice(pushEnabled);
  const pushOff = pushOffNotice ? <NoticeBand compact icon="bell-off" message={pushOffNotice} /> : null;

  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <NavHeader
        title={t('notifications.title')}
        left={<NavBackButton onPress={() => router.back()} phLabel="notifications_back" />}
        right={groups?.some((group) => !group.read) ? <TextButton tone="accent" label={t('notifications.markAll')} onPress={() => void readAll()} /> : undefined}
      />

      {error && !groups ? (
        <StatusScreen title={t('notifications.loadFail')} body={t('common.checkConnection')} primary={{ label: t('common.retry'), onPress: load }} />
      ) : groups?.length === 0 ? (
        <StatusScreen kind="empty" title={t('notifications.empty')} body={t('notifications.emptyBody')}>
          {pushOff}
        </StatusScreen>
      ) : (
        <FlatList
          testID="notifications-list"
          data={groups ?? []}
          keyExtractor={(group) => group.group_key}
          contentContainerStyle={styles.body}
          onEndReached={() => void loadMore()}
          onEndReachedThreshold={0.4}
          ListHeaderComponent={
            <View style={styles.head}>
              {pushOff}
              {groups === null && <SkeletonRows count={6} card={false} style={styles.skeletonFlush} />}
              <AdSlot slot="notifications_top" />
            </View>
          }
          ListFooterComponent={groups !== null ? <Text style={styles.keep}>{t('notifications.keep')}</Text> : undefined}
          renderItem={({ item: group, index }) => (
            <Pressable
              ph-label="notifications_row"
              style={[styles.row, index > 0 && styles.divider]}
              onPress={() => void open(group)}
              accessibilityRole="button">
              {/* 알림함은 모든 알림에 민트 기본 얼굴(디자인 시스템 pen 「의도된 차이」). */}
              <DefaultAvatar size={40} radius={20} />
              <View style={styles.rowBody}>
                <Text style={[styles.rowText, !group.read && styles.rowTextUnread]} numberOfLines={2}>
                  {groupLabel(group)}
                </Text>
                <Text style={styles.rowMeta}>{relativeDayLabel(group.latest_at)}</Text>
              </View>
              {!group.read && <View style={styles.dot} />}
            </Pressable>
          )}
        />
      )}
      {dialog}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  skeletonFlush: { paddingHorizontal: 0 },
  safe: { flex: 1, backgroundColor: palette.bg },
  body: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[10] },
  head: { gap: space[2], paddingBottom: space[2] },
  row: { minHeight: 80, flexDirection: 'row', alignItems: 'center', gap: space[3] },
  divider: { borderTopWidth: 1, borderTopColor: palette.border },
  rowBody: { flex: 1, gap: 2 },
  rowText: { ...type.body1, color: palette.text },
  rowTextUnread: type.body1Bold,
  rowMeta: { ...type.caption, color: palette.textMeta },
  dot: { width: 8, height: 8, borderRadius: radius.full, backgroundColor: palette.blue },
  keep: { ...type.caption, color: palette.textMeta, textAlign: 'center', paddingVertical: space[2] },
});
