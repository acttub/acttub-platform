import Feather from '@expo/vector-icons/Feather';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';

import { runTask } from '@/lib/run-task';
import { Button } from '@/components/ui/buttons';
import { Checkbox } from '@/components/ui/checkbox';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { useAuth } from '@/lib/auth';
import { translate as t } from '@/lib/i18n';
import {
  openNotificationPermissionSettings,
  readReminderStatus,
  setNotificationToggle,
  syncNotificationsAfterGate,
  type NotificationSettings,
} from '@/lib/notifications';
import { notifyStateOf, type NextStep, type NotifyState } from '@/lib/reading/next-step';


/**
 * 리딩을 센 회차로 마친 화면의 요약 상자 안 「내일 할 것」 한 줄과 알림 행(SOMA-1234 B안). 구분선 아래에 그린다.
 * 알림 행은 회원이고 이 기기가 푸시 토큰을 올릴 수 있을 때만 — 권한·저녁 리마인드 토글 상태에 따라 체크 상자, 켜짐 표시,
 * 설정 안내 중 하나다. 켜기는 알림 설정 화면과 같은 길(setNotificationToggle)로 한다.
 */
export function ReadingNextStep({ step }: { step: NextStep }) {
  const { profile } = useAuth();
  const member = profile?.me?.account_type === 'member';
  /** null 이면 아직 읽는 중이다. 그동안 알림 행을 그리지 않는다. */
  const [notify, setNotify] = useState<NotifyState | null>(null);
  const [busy, setBusy] = useState(false);
  const settingsRef = useRef<NotificationSettings | null>(null);
  const alive = useRef(true);
  const shownLogged = useRef(false);

  const load = useCallback(async (): Promise<NotifyState> => {
    const status = member ? await readReminderStatus() : null;
    settingsRef.current = status?.settings ?? null;
    const next = notifyStateOf({
      member,
      status: status && { granted: status.granted, canAskAgain: status.canAskAgain, eveningReminder: status.settings.evening_reminder },
    });
    if (alive.current) setNotify(next);
    return next;
  }, [member]);

  useEffect(() => {
    alive.current = true;
    void load();
    return () => {
      alive.current = false;
    };
  }, [load]);

  useEffect(() => {
    if (notify === null || shownLogged.current) return;
    shownLogged.current = true;
    logEvent('reading_next_step_shown', { kind: step.kind, notify_state: notify });
  }, [notify, step.kind]);

  // 설정 앱에서 권한을 켜고 돌아오면 다시 읽는다. 켜졌으면 이 폰의 토큰을 앱을 열 때와 같은 길로 올린다.
  useEffect(() => {
    if (notify !== 'denied') return;
    const sub = AppState.addEventListener('change', (next) => {
      if (next !== 'active') return;
      void load().then((state) => {
        if (state !== 'denied') void syncNotificationsAfterGate().catch(() => undefined);
      });
    });
    return () => sub.remove();
  }, [notify, load]);

  const turnOn = async () => {
    const previous = settingsRef.current;
    if (!previous || busy) return;
    const from = notify;
    setBusy(true);
    await runTask(
      async () => {
        const result = await setNotificationToggle(previous, 'evening_reminder', true);
        settingsRef.current = result.settings;
        const denied = result.kind === 'permission_blocked';
        if (alive.current) setNotify(denied ? 'denied' : 'on');
        logEvent('reading_next_step_notify', { result: denied ? 'denied' : from === 'ask' ? 'granted' : 'enabled_setting' });
      },
      () => {
        // 저장 실패 — 상자를 그대로 두어 다시 누를 수 있게 한다.
      },
      () => {
        if (alive.current) setBusy(false);
      },
    );
  };

  const openSettings = () => {
    logEvent('reading_next_step_notify', { result: 'open_settings' });
    void openNotificationPermissionSettings().catch(() => undefined);
  };

  const askLabel = t('reading.nextStepNotifyAsk');

  return (
    <View style={styles.wrap}>
      <View style={styles.divider} />
      <View style={styles.row}>
        <View style={styles.icon}>
          <Feather name="arrow-right" size={14} color={palette.blueDeep} />
        </View>
        <View style={styles.texts}>
          <Text style={styles.title}>{t(step.titleKey)}</Text>
          <Text style={styles.body}>{t(step.bodyKey, step.scene ? { scene: step.scene } : undefined)}</Text>
        </View>
      </View>
      {(notify === 'ask' || notify === 'off_setting') && (
        <Pressable
          onPress={() => void turnOn()}
          disabled={busy}
          accessibilityRole="checkbox"
          accessibilityState={{ checked: busy, disabled: busy }}
          accessibilityLabel={askLabel}
          ph-label="reading_next_step_notify_check"
          style={({ pressed }) => [styles.row, pressed && styles.pressed]}>
          <View style={styles.lead}>
            <Checkbox checked={busy} />
          </View>
          <Text style={styles.notifyText}>{askLabel}</Text>
        </Pressable>
      )}
      {notify === 'on' && (
        <View style={styles.row}>
          <View style={styles.lead}>
            <Feather name="check" size={16} color={palette.green} />
          </View>
          <Text style={styles.notifyText}>{t('reading.nextStepNotifyOn')}</Text>
        </View>
      )}
      {notify === 'denied' && (
        <View style={styles.row}>
          <Text style={[styles.notifyText, styles.texts]}>{t('reading.nextStepNotifyOff')}</Text>
          <Button
            size="sm"
            variant="secondary"
            label={t('reading.nextStepOpenSettings')}
            onPress={openSettings}
            phLabel="reading_next_step_open_settings"
          />
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  wrap: { alignSelf: 'stretch', gap: space[3], marginTop: space[2] },
  divider: { height: 1, backgroundColor: palette.border },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[3] },
  icon: { width: 28, height: 28, borderRadius: radius.full, backgroundColor: palette.blueSoft, alignItems: 'center', justifyContent: 'center' },
  /** 체크 상자·체크 표시를 위 원형 아이콘과 같은 폭에 가운데 맞춘다. */
  lead: { width: 28, alignItems: 'center' },
  texts: { flex: 1 },
  title: { ...type.body2Bold, color: palette.text },
  body: { ...type.caption, color: palette.textMeta },
  notifyText: { ...type.captionBold, color: palette.textSub, flexShrink: 1 },
  pressed: { opacity: 0.8 },
});
