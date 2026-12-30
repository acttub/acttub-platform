import { Stack, useRouter } from 'expo-router';

import { MASCOT } from '@/components/ui/mascot';
import { Screen } from '@/components/ui/screen';
import { StatusScreen } from '@/components/ui/status-screen';
import { translate as t } from '@/lib/i18n';
import { openNotificationPermissionSettings } from '@/lib/notifications';

/**
 * 알림이 꺼져 있어요(pen QsOcR, SOMA-748) — 알림 토글을 켰는데 휴대폰 알림 권한이 꺼져 있을 때. 예전엔 확인창이었다.
 * 「설정에서 켜기」는 휴대폰 설정을 열고, 「알림 없이 할게요」는 알림 설정으로 돌아간다.
 */
export default function NotificationOffScreen() {
  const router = useRouter();
  const back = () => (router.canGoBack() ? router.back() : router.replace('/settings'));
  return (
    <Screen title={t('settings.notifications')} back={{ onPress: back }}>
      <Stack.Screen options={{ headerShown: false }} />
      <StatusScreen
        mascot={MASCOT.nervous}
        title={t('settings.notifPermissionTitle')}
        body={t('settings.notifOffHint')}
        primary={{
          label: t('settings.notifOffOpen'),
          onPress: () => void openNotificationPermissionSettings().catch(() => undefined),
        }}
        secondary={{ label: t('settings.notifOffSkip'), onPress: back }}
      />
    </Screen>
  );
}
