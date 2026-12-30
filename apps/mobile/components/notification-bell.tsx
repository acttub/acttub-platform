import { useRouter } from 'expo-router';

import { NavDotButton } from '@/components/ui/nav-header';
import { useUnreadNotifications } from '@/hooks/use-unread-notifications';
import { translate as t } from '@/lib/i18n';

/**
 * 탭 머리 오른쪽 알림 종(커뮤니티 탭, 홈은 히어로 안 자기 종). 안 읽은 알림 묶음이 있으면 빨간 점을 단다
 * (challenge.notification). 누르면 알림함이다.
 */
export function NotificationBell({ phLabel }: { phLabel: string }) {
  const router = useRouter();
  const unread = useUnreadNotifications().count > 0;
  return (
    <NavDotButton
      icon="bell"
      label={t(unread ? 'home.bellUnreadA11y' : 'home.bellA11y')}
      phLabel={phLabel}
      onPress={() => router.push('/notifications')}
      dot={unread}
      testID="bell-unread-dot"
    />
  );
}
