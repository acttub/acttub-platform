import { useRouter } from 'expo-router';
import { useState } from 'react';

import { NavDotButton } from '@/components/ui/nav-header';
import { useFocusLoad } from '@/hooks/use-focus-load';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';

/**
 * 커뮤니티 탭 머리의 메시지함(에브리타임 쪽지함처럼, 12/2 사용자 피드백). 프로필 맨 아래 「메시지」 줄만으로는 1:1 메시지가 있는지 몰랐다.
 * 안 읽은 메시지가 있으면 빨간 점을 단다. 못 받으면 점 없이 둔다.
 */
export function MessageInboxButton({ phLabel }: { phLabel: string }) {
  const router = useRouter();
  const [unread, setUnread] = useState(0);
  useFocusLoad((alive) => {
    void api
      .unreadMessageCount()
      .then((r) => alive() && setUnread(r.unread_count))
      .catch(() => undefined);
  }, []);
  return (
    <NavDotButton
      icon="send"
      label={t(unread > 0 ? 'messages.inboxUnreadA11y' : 'messages.inboxA11y')}
      phLabel={phLabel}
      onPress={() => router.push('/messages')}
      dot={unread > 0}
      testID="inbox-unread-dot"
    />
  );
}
