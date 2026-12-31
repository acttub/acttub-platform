import { StyleSheet, View } from 'react-native';

import { PrimaryButton, TextButton } from '@/components/ui/buttons';
import { CtaBar } from '@/components/ui/cta-bar';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { translate as t } from '@/lib/i18n';
import { canRetryUpload } from '@/lib/library/upload-queue';
import { videoErrorMessage } from '@/lib/library/video-checks';

/**
 * 올리기 — 이 영상으로는 안 된다(줄이기 실패·너무 큼·너무 김). 「다시 시도」는 다시 하면 될 수 있을 때만 두고 올리기 큐를 다시 민다.
 * 「다른 영상 고르기」는 이 영상을 버리고 고르기로 돌아간다.
 * StatusScreen 오류 틀 + 아래 바(보조 글자 버튼 위 · 주 버튼 아래).
 */
export function UploadPrepareFailed(props: { error: string; onRetry: () => void } & ({ onLater: () => void } | { onOther: () => void })) {
  // 이미 기다리는 중이면 영상을 버리지 않고 홈으로 나가거나 올리기를 다시 민다.
  const waiting = 'onLater' in props;
  const retry = waiting || canRetryUpload(props.error);
  const leave = waiting
    ? { label: t('upload.waitLater'), phLabel: 'upload_wait_later', onPress: props.onLater }
    : { label: t('uploadFlow.other'), phLabel: 'upload_prepare_other', onPress: props.onOther };
  return (
    <View style={styles.root}>
      <StatusScreen title={t(waiting ? 'upload.waitFailedTitle' : 'uploadFlow.failTitle')} body={videoErrorMessage(props.error)} />
      <CtaBar safeBottom={false}>
        {retry && <TextButton {...leave} />}
        {retry ? (
          <PrimaryButton label={t(waiting ? 'upload.waitRetry' : 'uploadFlow.retry')} phLabel={waiting ? 'upload_wait_retry' : 'upload_prepare_retry'} onPress={props.onRetry} />
        ) : <PrimaryButton {...leave} />}
      </CtaBar>
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: palette.bg },
});
