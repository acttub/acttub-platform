import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useEffect, useState } from 'react';
import { StyleSheet, View } from 'react-native';

import { LoadingText } from '@/components/ui/loading-text';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { errorStatus } from '@/lib/api-request';
import { translate as t } from '@/lib/i18n';
import { localCopyFor } from '@/lib/library/library-runner';
import { clearPickedVideo, setPickedVideo } from '@/lib/practice/picked-video';
import { setContinueOrigin } from '@/lib/practice/session-state';
import { openIntoCurrent } from '@/lib/reading/store';
import { isReminderOpenKind, type ReminderOpenKind } from '@/lib/reminder-target';

type Route = Parameters<ReturnType<typeof useRouter>['replace']>[0];

/**
 * 연습 알림을 눌러 들어오는 중간 화면(SOMA-862). 알림이 말한 대상을 서버에서 확인하고 그 화면으로 바꿔 연다.
 * - homework: 그 회차 묶음의 다음 테이크 준비 화면
 * - pending_video: 그 영상을 얹은 새 연습 준비 화면
 * - unread_script: 그 대본의 리딩 준비 화면
 * - script_ready: 나누기가 끝난 대본의 목소리 정하기(SOMA-960)
 * 대상이 지워졌거나 못 찾으면(404) 홈으로 간다. 연결이 끊긴 것처럼 다시 해 볼 수 있는 오류면 「다시 시도」를 보인다.
 */
export default function ReminderOpenScreen() {
  const router = useRouter();
  const params = useLocalSearchParams<{ kind?: string; id?: string }>();
  const kind = typeof params.kind === 'string' ? params.kind : '';
  const id = typeof params.id === 'string' ? params.id : '';

  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let alive = true;
    const go = (route: string, result: 'opened' | 'home') => {
      if (!alive) return;
      logEvent('reminder_target', { reminder_kind: kind || 'unknown', result });
      router.replace(route as Route);
    };
    if (!isReminderOpenKind(kind) || !id) {
      go('/(tabs)', 'home');
      return;
    }
    resolve(kind, id).then(
      (route) => (route ? go(route, 'opened') : go('/(tabs)', 'home')),
      (error: unknown) => {
        if (errorStatus(error) === 404) {
          go('/(tabs)', 'home');
          return;
        }
        if (!alive) return;
        logEvent('reminder_target', { reminder_kind: kind, result: 'failed' });
        setFailed(true);
      },
    );
    return () => {
      alive = false;
    };
    // 들어올 때와 「다시 시도」 때만 연다 — 같은 알림으로 다시 들어오면 새 화면이 뜬다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [attempt]);

  const retry = () => {
    setFailed(false);
    setAttempt((n) => n + 1);
  };

  return (
    <View style={styles.root}>
      <Stack.Screen options={{ headerShown: false, gestureEnabled: false }} />
      {failed ? (
        <StatusScreen
          safeArea
          title={t('reminderOpen.loadFail')}
          body={t('common.checkConnection')}
          primary={{ label: t('common.retry'), onPress: retry }}
          secondary={{ label: t('common.goHome'), onPress: () => router.dismissTo('/(tabs)') }}
        />
      ) : (
        <View style={styles.wait}>
          <LoadingText />
        </View>
      )}
    </View>
  );
}

async function resolve(kind: ReminderOpenKind, id: string): Promise<string | null> {
  if (kind === 'unread_script') {
    await openIntoCurrent(id);
    return '/reading/detail';
  }
  if (kind === 'script_ready') {
    // 나누기 화면에서 바로 넘어갈 때와 같은 다음 단계(목소리 정하기, 저장하면 대본 상세).
    await openIntoCurrent(id);
    return '/reading/roles?from=new';
  }
  if (kind === 'pending_video') {
    const video = await api.getVideo(id);
    if (video.purged_at) return null;
    setContinueOrigin(null);
    setPickedVideo({
      videoId: video.id,
      pendingId: null,
      uri: await localCopyFor(video.id).catch(() => null),
      playbackUrl: video.playback_url,
      durationMs: video.duration_ms,
    });
    return '/upload';
  }
  const practice = await api.getPractice(id);
  clearPickedVideo();
  setContinueOrigin({ kind: 'group', rootId: practice.root_id, practiceId: practice.id });
  return '/upload';
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
  wait: { flex: 1, alignItems: 'center', justifyContent: 'center' },
});
