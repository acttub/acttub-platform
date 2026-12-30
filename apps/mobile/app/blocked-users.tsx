import { Stack } from 'expo-router';
import { ScrollView, StyleSheet, Text, View } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { Button } from '@/components/ui/buttons';
import { DEFAULT_AVATAR_GONE, DefaultAvatar } from '@/components/ui/default-avatar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineError } from '@/components/ui/inline-error';
import { Screen } from '@/components/ui/screen';
import { SkeletonRows } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { api } from '@/lib/api';
import { blockFailureMessage, blockedLabel } from '@/lib/challenge/moderation';
import type { BlockedUser } from '@/lib/challenge/types';
import { translate as t } from '@/lib/i18n';
import { runTask } from '@/lib/run-task';

/**
 * A4 설정의 차단 목록(challenge.block).
 *
 * 차단한 사람을 이름(첫 글자 아바타)으로 보고 풀 수 있다. 상대에게는 차단 사실을 알리지 않는다.
 */
export default function BlockedUsersScreen() {
  const { alert, dialog } = useAppDialog();
  const { data: users, error, reload, setData: setUsers } = useLoad('blocks', async () => (await api.listBlocks()).users);

  const unblock = ({ user_id: id }: BlockedUser) =>
    runTask(
      async () => {
        await api.blockUser(id, false);
        setUsers((prev) => prev && prev.filter((u) => u.user_id !== id));
        void alert({ title: t('block.unblockDone') });
      },
      (e) => void alert({ title: t('block.unblockFail'), message: blockFailureMessage(e) }),
    );

  return (
    <Screen title={t('block.title')} back={{ phLabel: 'blocked_users_back' }} edges={['top']}>
      <Stack.Screen options={{ headerShown: false }} />
      <ScrollView contentContainerStyle={styles.body}>
        {error ? <InlineError message={t('block.loadFail')} onRetry={() => void reload()} /> : null}
        {!users && !error && <SkeletonRows count={5} avatar card={false} style={styles.flush} />}
        {users?.length === 0 && <InlineEmpty title={t('block.empty')} />}
        {users?.map((user, i) => (
          <View key={user.user_id} style={[styles.row, i > 0 && styles.divider]}>
            <DefaultAvatar size={40} radius={20} seed={user.user_id} color={user.name.trim() ? undefined : DEFAULT_AVATAR_GONE} />
            <Text style={styles.name}>{blockedLabel(user)}</Text>
            <Button size="sm" variant="secondary" label={t('block.unblock')} onPress={() => void unblock(user)} />
          </View>
        ))}
      </ScrollView>
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  body: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[10] },
  flush: { paddingHorizontal: 0 },
  row: { minHeight: 64, flexDirection: 'row', alignItems: 'center', gap: space[3] },
  divider: { borderTopWidth: 1, borderTopColor: palette.border },
  name: { flex: 1, ...type.body1Bold, color: palette.text },
});
