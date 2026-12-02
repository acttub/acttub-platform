import { useCallback, useEffect, useState } from 'react';
import { AppState, BackHandler, StyleSheet, View } from 'react-native';

import { MASCOT } from '@/components/ui/mascot';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { useAuth } from '@/lib/auth';
import { currentLanguage, dateLocale, translate as t } from '@/lib/i18n';
import { MAINTENANCE_RECHECK_MS, maintenanceUntilLabel } from '@/lib/maintenance';

/**
 * 점검 Worker(deploy/maintenance)가 503 maintenance 로 답하는 동안의 전체 화면. app/_layout 게이트가 보낸다.
 * 30초마다, 앱이 앞으로 올 때, 「다시 확인하기」로 풀렸는지 묻는다. 풀리면 게이트가 홈부터 다시 연다.
 */
export default function MaintenanceScreen() {
  const { maintenance, recheckMaintenance } = useAuth();
  const [checking, setChecking] = useState(false);

  const recheck = useCallback(async () => {
    setChecking(true);
    try {
      await recheckMaintenance();
    } finally {
      setChecking(false);
    }
  }, [recheckMaintenance]);

  useEffect(() => {
    const back = BackHandler.addEventListener('hardwareBackPress', () => true);
    const timer = setInterval(() => void recheck(), MAINTENANCE_RECHECK_MS);
    const foreground = AppState.addEventListener('change', (state) => {
      if (state === 'active') void recheck();
    });
    return () => {
      back.remove();
      clearInterval(timer);
      foreground.remove();
    };
  }, [recheck]);

  // 안내 문구는 운영자가 한국어로 쓴다. 다른 말로 보는 사람에게는 앱 문구를 보인다.
  const body = currentLanguage() === 'ko' && maintenance?.message ? maintenance.message : t('maintenance.body');
  const until = maintenanceUntilLabel(maintenance?.until ?? null, dateLocale());

  return (
    <View style={styles.root}>
      <StatusScreen
        safeArea
        mascot={MASCOT.breathe}
        title={t('maintenance.title')}
        body={body}
        note={until ? t('maintenance.until', { time: until }) : null}
        primary={{ label: t('maintenance.retry'), onPress: () => void recheck(), loading: checking }}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
});
