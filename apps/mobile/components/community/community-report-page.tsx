import { useState } from 'react';

import type { useAppDialog } from '@/components/app-dialog';
import { ReportPage } from '@/components/report-page';
import { errorStatus } from '@/lib/api-request';
import { COMMUNITY_REPORT_REASONS, REPORT_DETAIL_MAX, type CommunityReportReason } from '@/lib/community';
import { translate as t } from '@/lib/i18n';
import { runTask } from '@/lib/run-task';

/** `conversation` 은 1:1 메시지 대화방의 신고다(SOMA-1039). 사유·틀은 같다. */
const TITLE = {
  post: 'communityReport.titlePost',
  comment: 'communityReport.titleComment',
  conversation: 'communityReport.titleConversation',
};

/**
 * 게시판 글·댓글 신고 — 챌린지 신고와 같은 ReportPage 틀이다(아래 시트 금지).
 * 사유는 게시판 서버 계약(spam·abuse·sexual·privacy·other)이고, 기타를 고르면 설명(500자, 선택)을 받는다.
 * 보내는 동안은 「신고하는 중…」으로 막고, 끝나면 닫은 뒤 받았는지 못 보냈는지 알린다. 설명은 앞뒤 공백을 빼고 보낸다.
 */
export function CommunityReportPage({
  target,
  visible,
  send,
  alert,
  onClose,
}: {
  target: keyof typeof TITLE;
  visible: boolean;
  send: (report: { reason: CommunityReportReason; detail?: string }) => Promise<void>;
  alert: ReturnType<typeof useAppDialog>['alert'];
  onClose: () => void;
}) {
  const [busy, setBusy] = useState(false);
  const submit = async (reason: CommunityReportReason, note: string) => {
    if (busy) return;
    setBusy(true);
    const detail = note.trim();
    let result = { title: t('communityPost.reportedTitle'), message: t('communityPost.reportedBody') };
    await runTask(
      () => send({ reason, ...(detail ? { detail } : {}) }),
      (e) => {
        const message = t(errorStatus(e) === 409 ? 'communityPost.reportDuplicate' : 'common.tryLater');
        result = { title: t('communityPost.reportFailTitle'), message };
      },
    );
    onClose();
    await alert(result);
    setBusy(false);
  };
  return (
    <ReportPage
      visible={visible}
      reasons={COMMUNITY_REPORT_REASONS}
      copy={{
        pageTitle: t('communityReport.pageTitle'),
        title: t(TITLE[target]),
        subtitle: t('communityReport.subtitle'),
        close: t('common.close'),
        reason: (value) => t(`communityReport.${value}`),
        noteLabel: t('communityReport.detailLabel'),
        counter: (count, max) => t('communityReport.counter', { count, max }),
        submit: t('communityReport.submit'),
        submitting: t('communityReport.submitting'),
      }}
      noteMax={REPORT_DETAIL_MAX}
      busy={busy}
      phLabels={{ close: 'community_report_close', submit: 'community_report_submit' }}
      onClose={onClose}
      onSubmit={(reason, note) => void submit(reason, note)}
    />
  );
}
