import { ReportPage } from '@/components/report-page';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import {
  buildReportBody,
  reportDoneMessage,
  reportFailure,
  reportFailureMessage,
  REPORT_REASONS,
} from '@/lib/challenge/moderation';
import { newRequestId } from '@/lib/request-id';
import { REPORT_NOTE_MAX, type ReportReason, type ReportTarget } from '@/lib/challenge/types';
import { translate as t } from '@/lib/i18n';

export type ReportSubject = { type: ReportTarget; id: string };

/** 신고 창을 닫고 접수한다. 접수를 알린 다음에만 신고한 참여작을 피드에서 뺀다. */
export async function submitChallengeReport(
  subject: ReportSubject,
  reason: ReportReason,
  note: string,
  alert: (options: { title: string; message: string }) => void,
  hideEntry?: (id: string) => void,
) {
  const { type: target, id: targetId } = subject;
  try {
    await api.createReport(buildReportBody({ requestId: newRequestId(), target, targetId, reason, note }));
    logEvent('challenge_report', { reason, target });
    alert({ title: t('videoReport.doneTitle'), message: reportDoneMessage(target) });
    if (target === 'entry') hideEntry?.(targetId);
  } catch (e) {
    alert({ title: t('videoReport.failTitle'), message: reportFailureMessage(reportFailure(e)) });
  }
}

/**
 * A15.4 신고(challenge.report) — 참여작·댓글·챌린지를 사유와 함께 신고한다. 틀은 ReportPage(전체 화면 페이지)다.
 * 사유 다섯 개를 각각 선택지로 두고(댓글은 「중복 업로드」를 빼고 넷), 기타를 고르면 메모(200자, 선택)를 받는다. 참여작·댓글은
 * 접수 즉시 숨겨지고 챌린지는 신고가 쌓이면 운영이 본다 — 안내 문구가 다르다.
 */
export function ChallengeReportSheet({
  visible,
  target,
  onClose,
  onSubmit,
}: {
  visible: boolean;
  target: ReportTarget;
  onClose: () => void;
  onSubmit: (reason: ReportReason, note: string) => void;
}) {
  const title =
    target === 'comment'
      ? t('videoReport.titleComment')
      : target === 'challenge'
        ? t('videoReport.titleChallenge')
        : t('videoReport.title');
  return (
    <ReportPage
      visible={visible}
      // 댓글에는 「중복 업로드」가 맞지 않아 뺀다.
      reasons={target === 'comment' ? REPORT_REASONS.filter((r) => r !== 'duplicate') : REPORT_REASONS}
      copy={{
        pageTitle: t('videoReport.pageTitle'),
        title,
        subtitle: t('videoReport.subtitle'),
        close: t('videoReport.close'),
        reason: (value) => t(`videoReport.${value}`),
        noteLabel: t('videoReport.noteLabel'),
        counter: (count, max) => t('videoReport.noteCounter', { count, max }),
        submit: t('videoReport.submit'),
      }}
      noteMax={REPORT_NOTE_MAX}
      phLabels={{ close: 'report_close', submit: 'report_submit' }}
      onClose={onClose}
      onSubmit={onSubmit}
    />
  );
}
