import { useEffect, useState } from 'react';
import { AppState } from 'react-native';

import { api } from '@/lib/api';
import { createFreshGate, lastRead, readGeneration, rememberRead } from '@/lib/last-reads';
import { afterHomeReady } from '@/lib/launch-splash';
import { badgeText, challengePushTarget, communityPushPath } from '@/lib/challenge/notification-center';
import { onPushReceived } from '@/lib/notifications';

/**
 * 탭 배지(challenge.notification) — 읽지 않은 **묶음** 수다(사건 수가 아니다).
 *
 * 앱을 열 때, 배경에서 돌아올 때, 알림함에서 읽은 뒤, 챌린지·게시판 푸시가 왔을 때 읽는다. 실패하면 배지를 달지 않는다 — 배지 때문에 화면이
 * 멈추지 않는다.
 *
 * 탭 레이아웃·홈·챌린지가 같은 수를 쓰므로 **한 벌**만 둔다(SOMA-829). 화면마다 따로 읽으면 앱을 열거나
 * 돌아올 때마다 같은 요청이 세 번씩 나가 계정 1분 요청 한도(SOMA-825)를 빨리 채운다. 이미 읽는 중이면
 * 그 응답을 같이 기다리고, 배경 복귀 구독도 쓰는 화면이 하나라도 있을 때 하나만 둔다.
 * 수는 lib/last-reads 에 둬서 계정이 바뀌면 함께 비워지고, 앞 계정으로 물은 답은 버린다.
 */
let inflight: { askedAt: number; done: Promise<void> } | null = null;
/** 화면이 새로 붙을 때 방금 받은 수를 또 묻지 않는다. 돌아올 때·읽은 뒤·푸시가 올 때는 그대로 묻는다. */
const fresh = createFreshGate();
let users = 0;
let subscription: { remove: () => void } | null = null;
const listeners = new Set<(count: number) => void>();

function publish(count: number, askedAt: number) {
  if (askedAt !== readGeneration()) return;
  rememberRead('unreadNotifications', count);
  listeners.forEach((listener) => listener(count));
}

function refreshShared(): Promise<void> {
  const askedAt = readGeneration();
  if (inflight?.askedAt === askedAt) return inflight.done;
  const got = fresh.begin();
  const done = api
    .unreadNotificationCount()
    .then((result) => {
      publish(Math.max(0, result.count), askedAt);
      got();
    })
    .catch(() => publish(0, askedAt))
    .finally(() => {
      if (inflight?.done === done) inflight = null;
    });
  inflight = { askedAt, done };
  return done;
}

/**
 * 수가 방금 바뀌었을 때 다시 읽는다(알림함에서 읽음, 새 알림 도착). 이미 받는 중인 응답은 바뀌기 전 수일 수 있어 끝난 뒤 한 번 더 받는다.
 */
export function refreshUnreadNotifications(): Promise<void> {
  return inflight ? inflight.done.then(refreshShared) : refreshShared();
}

export function useUnreadNotifications(): { count: number; badge: string | null } {
  const [count, setCount] = useState(() => lastRead<number>('unreadNotifications') ?? 0);

  useEffect(() => {
    listeners.add(setCount);
    users += 1;
    if (!subscription) {
      const appState = AppState.addEventListener('change', (state) => {
        if (state === 'active') void refreshShared();
      });
      const stopPush = onPushReceived((data) => {
        if (challengePushTarget(data) || communityPushPath(data)) void refreshUnreadNotifications();
      });
      subscription = {
        remove: () => {
          appState.remove();
          stopPush();
        },
      };
    }
    // 앱을 켤 때는 홈 첫 화면에 필요한 기록을 다 받은 뒤에 묻는다(lib/launch-splash afterHomeReady).
    void afterHomeReady().then(() => (fresh.isFresh() ? undefined : refreshShared()));
    return () => {
      listeners.delete(setCount);
      users -= 1;
      if (users === 0 && subscription) {
        subscription.remove();
        subscription = null;
      }
    };
  }, []);

  return { count, badge: badgeText(count) };
}
