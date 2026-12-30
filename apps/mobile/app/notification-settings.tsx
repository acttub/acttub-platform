import { Stack, useRouter } from 'expo-router';
import { useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';

import { Screen } from '@/components/ui/screen';
import { useAppDialog } from '@/components/app-dialog';
import { InlineError } from '@/components/ui/inline-error';
import { BlueSwitch } from '@/components/ui/list-rows';
import { SettingsCard, SettingsSection } from '@/components/ui/settings-card';
import { SkeletonRows } from '@/components/ui/skeleton';
import { useLoad } from '@/hooks/use-load';
import { space } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';
import { loadNotificationSettings, setNotificationToggle, type NotificationSettings } from '@/lib/notifications';

const NOTIFICATION_TOGGLES = [
  { key: 'analysis_done', icon: 'star', title: 'settings.notifAnalysisTitle', sub: 'settings.notifAnalysisSub' },
  { key: 'challenge', icon: 'award', title: 'settings.notifChallengeShort', sub: 'settings.notifChallengeSub' },
  { key: 'evening_reminder', icon: 'moon', title: 'settings.notifReminderShort', sub: 'settings.notifReminderSub' },
] as const;

/**
 * 알림 설정(pen 「알림 설정」, SOMA-748) — 예전 설정 화면의 알림 묶음을 따로 뺐다. 토글 셋(분석 완료·챌린지와 게시판·저녁
 * 리마인드)은 서버의 프로필에 저장돼 폰을 바꿔도 유지된다. 휴대폰 알림 권한이 꺼져 있으면 「알림이 꺼져 있어요」로 보낸다.
 */
export default function NotificationSettingsScreen() {
  const router = useRouter();
  const { alert, dialog } = useAppDialog();
  const { data: notif, error, reload, setData } = useLoad('settings', () => loadNotificationSettings());
  const [updating, setUpdating] = useState(false);

  const toggleNotification = async (key: keyof NotificationSettings, next: boolean) => {
    if (!notif || updating) return;
    setUpdating(true);
    setData(() => ({ ...notif, [key]: next })); // 먼저 보이고 실패하면 원래 값으로 돌린다.
    try {
      const result = await setNotificationToggle(notif, key, next);
      setData(() => result.settings);
      // OS 알림 권한이 꺼져 있으면 토글을 켜도 알림이 오지 않는다. 권한 안내 화면으로 보낸다.
      if (result.kind === 'permission_blocked') router.push('/notification-off');
    } catch (err) {
      setData(() => notif);
      void alert({
        title: t('settings.changeFailTitle'),
        message: err instanceof Error ? err.message : t('common.tryLater'),
      });
    }
    setUpdating(false);
  };

  return (
    <Screen title={t('settings.notifications')}>
      <Stack.Screen options={{ headerShown: false }} />
      {error ? (
        <View style={styles.list}>
          <InlineError message={t('settings.notifLoadFail')} onRetry={() => void reload()} />
        </View>
      ) : !notif ? (
        <SkeletonRows count={5} avatar={false} />
      ) : (
        <ScrollView contentContainerStyle={styles.list}>
          <SettingsSection title={t('settings.pushSection')}>
            {NOTIFICATION_TOGGLES.map(({ key, icon, title, sub }) => (
              <SettingsCard
                key={key}
                icon={icon}
                title={t(title)}
                sub={t(sub)}
                right={
                  <BlueSwitch
                    value={notif[key]}
                    onValueChange={(v) => void toggleNotification(key, v)}
                    disabled={updating}
                    accessibilityLabel={t(title)}
                  />
                }
              />
            ))}
          </SettingsSection>
        </ScrollView>
      )}
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  list: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[6], gap: space[2] },
});
